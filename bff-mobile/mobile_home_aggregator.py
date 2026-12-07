from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
from typing import Callable, Protocol


_CENT = Decimal("0.01")


class HomeDataSource(Protocol):
    def get_balance(self, customer_id: str) -> object:
        ...

    def get_open_invoice(self, customer_id: str) -> object:
        ...

    def get_pix_limit(self, customer_id: str) -> object:
        ...


class RiskAssessmentSource(Protocol):
    def get_latest_risk_assessment(self, customer_id: str) -> object:
        ...


@dataclass(frozen=True)
class HomeSection:
    status: str
    data: dict[str, object] | None
    error_code: str | None


@dataclass(frozen=True)
class MobileHome:
    customer_id: str
    sections: dict[str, HomeSection]
    generated_at: str

    @property
    def partial(self) -> bool:
        return any(section.status != "available" for section in self.sections.values())

    def as_dict(self) -> dict[str, object]:
        return {
            "customerId": self.customer_id,
            "generatedAt": self.generated_at,
            "partial": self.partial,
            "sections": {
                name: {
                    "status": section.status,
                    "data": section.data,
                    "errorCode": section.error_code,
                }
                for name, section in self.sections.items()
            },
        }


class MobileHomeAggregator:
    def __init__(
        self,
        source: HomeDataSource,
        timeout_seconds: float = 1.5,
        max_workers: int = 3,
        *,
        risk_source: RiskAssessmentSource | None = None,
    ):
        if timeout_seconds <= 0:
            raise ValueError("timeout_seconds must be positive")
        if not isinstance(max_workers, int) or max_workers < 1:
            raise ValueError("max_workers must be positive")
        self._source = source
        self._timeout_seconds = timeout_seconds
        self._max_workers = max_workers
        self._risk_source = risk_source

    def aggregate(self, customer_id: str) -> MobileHome:
        if not isinstance(customer_id, str) or not customer_id.strip():
            raise ValueError("customer_id must be a non-empty string")
        customer_id = customer_id.strip()
        requests: dict[str, Callable[[], object]] = {
            "balance": lambda: self._source.get_balance(customer_id),
            "openInvoice": lambda: self._source.get_open_invoice(customer_id),
            "pixLimit": lambda: self._source.get_pix_limit(customer_id),
        }
        if self._risk_source is not None:
            requests["riskAssessment"] = (
                lambda: self._risk_source.get_latest_risk_assessment(customer_id)
            )
        results: dict[str, HomeSection] = {}
        with ThreadPoolExecutor(max_workers=self._max_workers) as executor:
            futures = {
                executor.submit(request): name
                for name, request in requests.items()
            }
            try:
                for future in as_completed(futures, timeout=self._timeout_seconds):
                    name = futures[future]
                    try:
                        results[name] = self._normalize(name, future.result())
                    except Exception:
                        results[name] = HomeSection("unavailable", None, "UPSTREAM_ERROR")
            except TimeoutError:
                for future, name in futures.items():
                    if name not in results:
                        future.cancel()
                        results[name] = HomeSection("unavailable", None, "UPSTREAM_TIMEOUT")

        return MobileHome(
            customer_id=customer_id,
            sections={name: results[name] for name in requests},
            generated_at=self._now(),
        )

    def _normalize(self, section: str, payload: object) -> HomeSection:
        if payload is None:
            return HomeSection("unavailable", None, "UPSTREAM_EMPTY")
        if not isinstance(payload, dict):
            raise TypeError(f"{section} response must be an object")

        if section == "balance":
            return HomeSection("available", {
                "amount": self._money(payload.get("amount"), "balance amount"),
                "currency": self._currency(payload.get("currency", "BRL")),
                "asOf": self._text(payload.get("asOf"), "balance asOf"),
            }, None)
        if section == "openInvoice":
            invoice_id = self._text(payload.get("invoiceId"), "invoice id")
            due_date = self._text(payload.get("dueDate"), "invoice due date")
            return HomeSection("available", {
                "invoiceId": invoice_id,
                "amount": self._money(payload.get("amount"), "invoice amount"),
                "dueDate": due_date,
                "status": self._text(payload.get("status", "OPEN"), "invoice status"),
            }, None)
        if section == "riskAssessment":
            decision = payload.get("decision")
            if decision not in {"APPROVE", "REVIEW", "DECLINE"}:
                raise ValueError("risk decision is unsupported")
            score = payload.get("score")
            if isinstance(score, bool) or not isinstance(score, int) or not 0 <= score <= 1000:
                raise ValueError("risk score must be an integer between zero and one thousand")
            reason = self._text(payload.get("reason"), "risk reason")
            factors = self._text_list(payload.get("factors"), "risk factors")
            alert_types = self._text_list(payload.get("alertTypes"), "risk alert types")
            requires_review = payload.get("requiresManualReview")
            if not isinstance(requires_review, bool):
                raise ValueError("risk manual review flag must be boolean")
            if requires_review != (decision == "REVIEW"):
                raise ValueError("risk decision and manual review flag do not match")
            return HomeSection("available", {
                "decision": decision,
                "score": score,
                "reason": reason,
                "factors": factors,
                "alertTypes": alert_types,
                "requiresManualReview": requires_review,
            }, None)
        return HomeSection("available", {
            "available": self._money(payload.get("available"), "available pix limit"),
            "dailyRemaining": self._money(payload.get("dailyRemaining"), "daily pix remaining"),
            "currency": self._currency(payload.get("currency", "BRL")),
            "resetsAt": self._text(payload.get("resetsAt"), "pix limit resetsAt"),
        }, None)

    def _money(self, value: object, field: str) -> str:
        try:
            amount = Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"{field} must be a valid decimal") from None
        if not amount.is_finite():
            raise ValueError(f"{field} must be finite")
        return format(amount.quantize(_CENT, rounding=ROUND_HALF_UP), "f")

    def _currency(self, value: object) -> str:
        currency = self._text(value, "currency").upper()
        if len(currency) != 3 or not currency.isalpha():
            raise ValueError("currency must be an ISO 4217 code")
        return currency

    def _text(self, value: object, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        return value.strip()

    def _text_list(self, value: object, field: str) -> list[str]:
        if not isinstance(value, list):
            raise ValueError(f"{field} must be a list")
        return [
            self._text(item, field)
            for item in value
        ]

    def _now(self) -> str:
        from datetime import datetime, timezone

        return datetime.now(timezone.utc).isoformat()
