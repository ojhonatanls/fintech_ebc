# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
import hashlib
import hmac
import math
import re
import threading
import time
from typing import Callable, Protocol


_CENT = Decimal("0.01")
_PIX_REFUND_TRANSITIONS = {
    "ACCEPTED": {"PROCESSING", "REJECTED", "COMPLETED"},
    "PROCESSING": {"REJECTED", "COMPLETED"},
    "REJECTED": set(),
    "COMPLETED": set(),
}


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


class PixRefundSource(Protocol):
    def get_recent_refund_events(self, customer_id: str) -> object:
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


@dataclass(frozen=True)
class SectionMetricsSnapshot:
    request_count: int
    available_count: int
    unavailable_count: int
    timeout_count: int
    empty_count: int
    error_count: int
    total_duration_ns: int

    @property
    def average_duration_ms(self) -> float:
        if self.request_count == 0:
            return 0.0
        return self.total_duration_ns / self.request_count / 1_000_000

    def as_dict(self) -> dict[str, int | float]:
        return {
            "requestCount": self.request_count,
            "availableCount": self.available_count,
            "unavailableCount": self.unavailable_count,
            "timeoutCount": self.timeout_count,
            "emptyCount": self.empty_count,
            "errorCount": self.error_count,
            "totalDurationNs": self.total_duration_ns,
            "averageDurationMs": self.average_duration_ms,
        }


@dataclass(frozen=True)
class HomeMetricsSnapshot:
    total: SectionMetricsSnapshot
    sections: tuple[tuple[str, SectionMetricsSnapshot], ...]
    maximum_section_entries: int

    def section(self, name: str) -> SectionMetricsSnapshot:
        return next(
            (
                metrics
                for section_name, metrics in self.sections
                if section_name == name
            ),
            SectionMetricsSnapshot(0, 0, 0, 0, 0, 0, 0),
        )

    def as_dict(self) -> dict[str, object]:
        return {
            "total": self.total.as_dict(),
            "maximumSectionEntries": self.maximum_section_entries,
            "sections": {
                name: metrics.as_dict()
                for name, metrics in self.sections
            },
        }


class _SectionCounters:
    def __init__(self):
        self.request_count = 0
        self.available_count = 0
        self.unavailable_count = 0
        self.timeout_count = 0
        self.empty_count = 0
        self.error_count = 0
        self.total_duration_ns = 0

    def record(self, section: HomeSection, duration_ns: int) -> None:
        self.request_count += 1
        self.total_duration_ns += duration_ns
        if section.status == "available":
            self.available_count += 1
        else:
            self.unavailable_count += 1
            if section.error_code == "UPSTREAM_TIMEOUT":
                self.timeout_count += 1
            elif section.error_code == "UPSTREAM_EMPTY":
                self.empty_count += 1
            else:
                self.error_count += 1

    def snapshot(self) -> SectionMetricsSnapshot:
        return SectionMetricsSnapshot(
            self.request_count,
            self.available_count,
            self.unavailable_count,
            self.timeout_count,
            self.empty_count,
            self.error_count,
            self.total_duration_ns,
        )


class HomeAggregationMetrics:
    def __init__(self, maximum_section_entries: int = 8):
        if (
            isinstance(maximum_section_entries, bool)
            or not isinstance(maximum_section_entries, int)
            or maximum_section_entries < 1
        ):
            raise ValueError("maximum_section_entries must be positive")
        self._maximum_section_entries = maximum_section_entries
        self._sections: dict[str, _SectionCounters] = {}
        self._overflow = _SectionCounters()
        self._total = _SectionCounters()
        self._lock = threading.Lock()

    def record(
        self,
        section_name: str,
        section: HomeSection,
        duration_ns: int,
    ) -> None:
        if not isinstance(section_name, str) or not section_name.strip():
            raise ValueError("section_name must be non-empty text")
        if len(section_name) > 64:
            raise ValueError("section_name exceeds the maximum length")
        if not isinstance(section, HomeSection):
            raise TypeError("section must be a HomeSection")
        if section.status not in {"available", "unavailable"}:
            raise ValueError("section status is unsupported")
        if (
            isinstance(duration_ns, bool)
            or not isinstance(duration_ns, int)
            or duration_ns < 0
        ):
            raise ValueError("duration_ns must be a non-negative integer")
        name = section_name.strip()
        with self._lock:
            counters = self._sections.get(name)
            if counters is None:
                if len(self._sections) >= self._maximum_section_entries:
                    counters = self._overflow
                else:
                    counters = _SectionCounters()
                    self._sections[name] = counters
            counters.record(section, duration_ns)
            self._total.record(section, duration_ns)

    def snapshot(self) -> HomeMetricsSnapshot:
        with self._lock:
            sections = {
                name: counters.snapshot()
                for name, counters in self._sections.items()
            }
            if self._overflow.request_count:
                sections["_overflow"] = self._overflow.snapshot()
            return HomeMetricsSnapshot(
                self._total.snapshot(),
                tuple(sorted(sections.items())),
                self._maximum_section_entries,
            )


class MobileHomeAggregator:
    def __init__(
        self,
        source: HomeDataSource,
        timeout_seconds: float = 1.5,
        max_workers: int = 5,
        *,
        risk_source: RiskAssessmentSource | None = None,
        pix_refund_source: PixRefundSource | None = None,
        metrics: HomeAggregationMetrics | None = None,
    ):
        if (
            isinstance(timeout_seconds, bool)
            or not isinstance(timeout_seconds, (int, float))
        ):
            raise ValueError("timeout_seconds must be finite and positive")
        try:
            normalized_timeout = float(timeout_seconds)
        except OverflowError:
            raise ValueError("timeout_seconds must be finite and positive") from None
        if not math.isfinite(normalized_timeout) or normalized_timeout <= 0:
            raise ValueError("timeout_seconds must be finite and positive")
        if (
            isinstance(max_workers, bool)
            or not isinstance(max_workers, int)
            or max_workers < 1
        ):
            raise ValueError("max_workers must be positive")
        self._source = source
        self._timeout_seconds = normalized_timeout
        self._max_workers = max_workers
        self._risk_source = risk_source
        self._pix_refund_source = pix_refund_source
        if metrics is not None and not isinstance(metrics, HomeAggregationMetrics):
            raise TypeError("metrics must be HomeAggregationMetrics")
        self._metrics = metrics if metrics is not None else HomeAggregationMetrics()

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
        if self._pix_refund_source is not None:
            requests["pixRefunds"] = (
                lambda: self._pix_refund_source.get_recent_refund_events(
                    customer_id
                )
            )
        results: dict[str, HomeSection] = {}
        executor = ThreadPoolExecutor(max_workers=self._max_workers)
        try:
            futures = {
                executor.submit(request): name
                for name, request in requests.items()
            }
            submitted_at = {
                future: time.monotonic_ns()
                for future in futures
            }
            try:
                for future in as_completed(futures, timeout=self._timeout_seconds):
                    name = futures[future]
                    try:
                        section = self._normalize(
                            name,
                            future.result(),
                            customer_id,
                        )
                    except Exception:
                        section = HomeSection(
                            "unavailable",
                            None,
                            "UPSTREAM_ERROR",
                        )
                    results[name] = section
                    self._metrics.record(
                        name,
                        section,
                        max(0, time.monotonic_ns() - submitted_at[future]),
                    )
            except TimeoutError:
                for future, name in futures.items():
                    if name not in results:
                        future.cancel()
                        section = HomeSection(
                            "unavailable",
                            None,
                            "UPSTREAM_TIMEOUT",
                        )
                        results[name] = section
                        self._metrics.record(
                            name,
                            section,
                            max(0, time.monotonic_ns() - submitted_at[future]),
                        )
        finally:
            executor.shutdown(wait=False, cancel_futures=True)

        return MobileHome(
            customer_id=customer_id,
            sections={name: results[name] for name in requests},
            generated_at=self._now(),
        )

    def metrics_snapshot(self) -> HomeMetricsSnapshot:
        return self._metrics.snapshot()

    def _normalize(
        self,
        section: str,
        payload: object,
        customer_id: str,
    ) -> HomeSection:
        if payload is None:
            return HomeSection("unavailable", None, "UPSTREAM_EMPTY")
        if section == "pixRefunds":
            return self._normalize_pix_refunds(payload, customer_id)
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

    def _normalize_pix_refunds(
        self,
        payload: object,
        customer_id: str,
    ) -> HomeSection:
        if not isinstance(payload, list) or len(payload) > 1000:
            raise ValueError("PIX refund events must be a bounded list")
        histories: dict[str, list[dict[str, object]]] = {}
        for index, event in enumerate(payload, start=1):
            record = self._validate_pix_refund_event(
                event,
                customer_id,
                index,
            )
            history = histories.setdefault(record["refundId"], [])
            if any(
                previous["sourceDigest"] == record["sourceDigest"]
                for previous in history
            ):
                continue
            if history:
                identity = (
                    record["transactionId"],
                    record["amount"],
                    record["reason"],
                    record["protocol"],
                )
                if any(
                    (
                        prior["transactionId"],
                        prior["amount"],
                        prior["reason"],
                        prior["protocol"],
                    ) != identity
                    for prior in history
                ):
                    raise ValueError("PIX refund history changes refund identity")
                if any(
                    prior["statusSequence"] == record["statusSequence"]
                    for prior in history
                ):
                    raise ValueError("PIX refund history conflicts at the same sequence")
            history.append(record)
        records = []
        for history in histories.values():
            history.sort(key=lambda item: item["statusSequence"])
            previous_status = None
            for record in history:
                if (
                    previous_status is not None
                    and record["status"] not in _PIX_REFUND_TRANSITIONS[previous_status]
                ):
                    raise ValueError("PIX refund status history is not monotonic")
                previous_status = record["status"]
            records.append(history[-1])
        records.sort(
            key=lambda item: (
                datetime.fromisoformat(
                    item["processedAt"].replace("Z", "+00:00")
                ),
                item["notificationId"],
            ),
            reverse=True,
        )
        pending_count = sum(
            item["status"] in {"ACCEPTED", "PROCESSING"}
            for item in records
        )
        completed_count = sum(
            item["status"] == "COMPLETED"
            for item in records
        )
        attention_count = sum(
            item["priority"] == "CRITICAL"
            or item["status"] == "REJECTED"
            for item in records
        )
        total_amount = sum(
            (Decimal(item["amount"]) for item in records),
            Decimal("0.00"),
        )
        return HomeSection("available", {
            "totalCount": len(records),
            "pendingCount": pending_count,
            "completedCount": completed_count,
            "attentionRequiredCount": attention_count,
            "totalAmount": format(total_amount, ".2f"),
            "items": [
                {
                    "refundId": item["refundId"],
                    "statusSequence": item["statusSequence"],
                    "status": item["status"],
                    "amount": item["amount"],
                    "reason": item["reason"],
                    "protocol": item["protocol"],
                    "processedAt": item["processedAt"],
                    "priority": item["priority"],
                    "channels": item["channels"],
                }
                for item in records[:100]
            ],
        }, None)

    def _validate_pix_refund_event(
        self,
        event: object,
        customer_id: str,
        event_number: int,
    ) -> dict[str, object]:
        event_fields = {
            "schemaVersion",
            "eventType",
            "notificationId",
            "recipientId",
            "channels",
            "priority",
            "sourceDigest",
            "payload",
        }
        if not isinstance(event, dict) or not event_fields.issubset(event):
            raise ValueError(
                f"PIX refund event {event_number} has an unsupported shape"
            )
        if event.get("schemaVersion") != "1.0":
            raise ValueError(
                f"PIX refund event {event_number} has an unsupported schema"
            )
        if event.get("eventType") != "PIX_MED_REFUND_STATUS_V1":
            raise ValueError(
                f"PIX refund event {event_number} has an unsupported event type"
            )
        recipient = self._bounded_text(
            event.get("recipientId"),
            "refund recipient",
            128,
        )
        if recipient != customer_id:
            raise ValueError(
                f"PIX refund event {event_number} belongs to another customer"
            )
        notification_id = self._bounded_text(
            event.get("notificationId"),
            "refund notification id",
            160,
        )
        priority = event.get("priority")
        if not isinstance(priority, str) or priority not in {"NORMAL", "CRITICAL"}:
            raise ValueError(
                f"PIX refund event {event_number} has an invalid priority"
            )
        channels = self._text_list(
            event.get("channels"),
            "refund channels",
        )
        if len(channels) != len(set(channels)):
            raise ValueError(
                f"PIX refund event {event_number} has duplicate channels"
            )
        payload = event.get("payload")
        payload_fields = {
            "event",
            "transactionId",
            "refundId",
            "amount",
            "status",
            "reason",
            "protocol",
            "processedAt",
        }
        if not isinstance(payload, dict) or not payload_fields.issubset(payload):
            raise ValueError(
                f"PIX refund event {event_number} has an invalid payload"
            )
        if payload.get("event") != "PIX_MED_REFUND_STATUS":
            raise ValueError(
                f"PIX refund event {event_number} has an invalid payload type"
            )
        transaction_id = self._bounded_text(
            payload.get("transactionId"),
            "refund transaction id",
            128,
        )
        refund_id = self._bounded_text(
            payload.get("refundId"),
            "refund id",
            128,
        )
        if notification_id != f"pix-med-refund:{refund_id}":
            raise ValueError(
                f"PIX refund event {event_number} has a mismatched notification id"
            )
        amount = self._refund_amount(payload.get("amount"), event_number)
        status = payload.get("status")
        if not isinstance(status, str) or status not in {
            "ACCEPTED",
            "PROCESSING",
            "REJECTED",
            "COMPLETED",
        }:
            raise ValueError(
                f"PIX refund event {event_number} has an invalid status"
            )
        inferred_sequence = {
            "ACCEPTED": 1,
            "PROCESSING": 2,
            "REJECTED": 3,
            "COMPLETED": 3,
        }[status]
        status_sequence = event.get("statusSequence", inferred_sequence)
        if (
            isinstance(status_sequence, bool)
            or not isinstance(status_sequence, int)
            or status_sequence != inferred_sequence
        ):
            raise ValueError(
                f"PIX refund event {event_number} has an invalid status sequence"
            )
        reason = payload.get("reason")
        if not isinstance(reason, str) or reason not in {
            "FRAUD",
            "OPERATIONAL_FAILURE",
        }:
            raise ValueError(
                f"PIX refund event {event_number} has an invalid reason"
            )
        protocol = payload.get("protocol")
        if protocol is not None:
            if (
                not isinstance(protocol, str)
                or protocol != protocol.strip()
                or len(protocol) > 128
            ):
                raise ValueError(
                    f"PIX refund event {event_number} has an invalid protocol"
                )
        processed_at = self._parse_refund_timestamp(
            payload.get("processedAt"),
            event_number,
        )
        expected_channels, expected_priority = self._refund_policy(
            reason,
            status,
            Decimal(amount),
        )
        if channels != expected_channels or priority != expected_priority:
            raise ValueError(
                f"PIX refund event {event_number} has an inconsistent channel policy"
            )
        source_digest = self._bounded_text(
            event.get("sourceDigest"),
            "refund source digest",
            64,
        )
        if re.fullmatch(r"[a-f0-9]{64}", source_digest) is None:
            raise ValueError(
                f"PIX refund event {event_number} has an invalid source digest"
            )
        expected_digest = self._pix_refund_digest(
            event,
            payload,
            channels,
            priority,
        )
        if not hmac.compare_digest(source_digest, expected_digest):
            raise ValueError(
                f"PIX refund event {event_number} source digest does not match"
            )
        return {
            "notificationId": notification_id,
            "sourceDigest": source_digest,
            "refundId": refund_id,
            "transactionId": transaction_id,
            "amount": amount,
            "statusSequence": status_sequence,
            "status": status,
            "reason": reason,
            "protocol": protocol,
            "processedAt": processed_at,
            "priority": priority,
            "channels": channels,
        }

    def _refund_policy(
        self,
        reason: str,
        status: str,
        amount: Decimal,
    ) -> tuple[list[str], str]:
        channels = ["push"]
        if status != "PROCESSING" or reason == "FRAUD":
            channels.append("email")
        if (
            reason == "FRAUD"
            or status == "REJECTED"
            or amount >= Decimal("5000.00")
        ):
            channels.append("sms")
        if status == "REJECTED":
            channels.append("webhook")
        priority = (
            "CRITICAL"
            if reason == "FRAUD"
            or status == "REJECTED"
            or amount >= Decimal("5000.00")
            else "NORMAL"
        )
        return channels, priority

    def _pix_refund_digest(
        self,
        event: dict[str, object],
        payload: dict[str, object],
        channels: list[str],
        priority: str,
    ) -> str:
        values = (
            event["schemaVersion"],
            event["eventType"],
            event["notificationId"],
            event["recipientId"],
            ",".join(channels),
            priority,
            payload["event"],
            payload["transactionId"],
            payload["refundId"],
            payload["amount"],
            payload["status"],
            payload["reason"],
            "" if payload["protocol"] is None else payload["protocol"],
            payload["processedAt"],
        )
        canonical = "".join(
            f"{len(value.encode('utf-8'))}:{value}\n"
            for value in values
        )
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()

    def _refund_amount(self, value: object, event_number: int) -> str:
        if not isinstance(value, str):
            raise ValueError(
                f"PIX refund event {event_number} amount must be a string"
            )
        try:
            amount = Decimal(value)
            canonical = format(
                amount.quantize(_CENT, rounding=ROUND_HALF_UP),
                ".2f",
            )
        except (InvalidOperation, ValueError):
            raise ValueError(
                f"PIX refund event {event_number} has an invalid amount"
            ) from None
        if (
            not amount.is_finite()
            or amount <= 0
            or amount.as_tuple().exponent < -2
            or canonical != value
        ):
            raise ValueError(
                f"PIX refund event {event_number} has an invalid amount"
            )
        return canonical

    def _parse_refund_timestamp(
        self,
        value: object,
        event_number: int,
    ) -> str:
        if not isinstance(value, str) or len(value) > 64:
            raise ValueError(
                f"PIX refund event {event_number} has an invalid timestamp"
            )
        try:
            timestamp = datetime.fromisoformat(value.replace("Z", "+00:00"))
        except ValueError:
            raise ValueError(
                f"PIX refund event {event_number} has an invalid timestamp"
            ) from None
        if timestamp.tzinfo is None:
            raise ValueError(
                f"PIX refund event {event_number} timestamp has no timezone"
            )
        return timestamp.astimezone(timezone.utc).isoformat()

    def _bounded_text(self, value: object, field: str, maximum: int) -> str:
        text = self._text(value, field)
        if text != value or len(text) > maximum:
            raise ValueError(f"{field} exceeds the contract limit")
        return text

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
        return datetime.now(timezone.utc).isoformat()
