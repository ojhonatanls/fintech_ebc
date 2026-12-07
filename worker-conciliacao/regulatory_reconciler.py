from collections import defaultdict
from dataclasses import dataclass
from datetime import date
from decimal import Decimal, InvalidOperation
import re
from typing import Iterable, Mapping


_CENT = Decimal("0.01")
_ZERO = Decimal("0.00")
_SUPPORTED_RAILS = frozenset({"PIX", "TED", "BOLETO"})
_DIGEST_PATTERN = re.compile(r"[0-9a-f]{64}\Z")


@dataclass(frozen=True)
class RegulatoryFinding:
    rail: str
    code: str
    expected_count: int
    observed_count: int
    expected_volume: Decimal
    observed_volume: Decimal
    variance: Decimal


@dataclass(frozen=True)
class RegulatoryReconciliationReport:
    institution_code: str
    reference_date: date
    source_digest: str
    expected_count: int
    observed_count: int
    expected_volume: Decimal
    observed_volume: Decimal
    findings: tuple[RegulatoryFinding, ...]

    @property
    def is_reconciled(self) -> bool:
        return not self.findings


class BacenReportReconciler:
    def reconcile(
        self,
        regulatory_report: Mapping[str, object],
        settled_transactions: Iterable[Mapping[str, object]],
    ) -> RegulatoryReconciliationReport:
        if not isinstance(regulatory_report, Mapping):
            raise TypeError("regulatory_report must be a mapping")
        if regulatory_report.get("schemaVersion") != "1.0":
            raise ValueError("regulatory report has an unsupported schema version")
        institution_code = regulatory_report.get("institutionCode")
        if (
            not isinstance(institution_code, str)
            or len(institution_code) != 8
            or not institution_code.isdigit()
        ):
            raise ValueError("regulatory report has an invalid institution code")
        reference_value = regulatory_report.get("referenceDate")
        if not isinstance(reference_value, str):
            raise ValueError("regulatory report has an invalid reference date")
        try:
            reference_date = date.fromisoformat(reference_value)
        except ValueError:
            raise ValueError("regulatory report has an invalid reference date") from None
        if reference_date.isoformat() != reference_value:
            raise ValueError("regulatory report has an invalid reference date")
        source_digest = regulatory_report.get("sourceDigest")
        if not isinstance(source_digest, str) or not _DIGEST_PATTERN.fullmatch(source_digest):
            raise ValueError("regulatory report has an invalid source digest")

        expected = self._expected_by_rail(regulatory_report)
        observed = self._observed_by_rail(settled_transactions)
        expected_count = self._integer(regulatory_report.get("settledCount"), "settledCount")
        expected_volume = self._money(regulatory_report.get("settledVolume"), "settledVolume")
        reported_count = self._integer(regulatory_report.get("transactionCount"), "transactionCount")
        reported_volume = self._money(regulatory_report.get("reversedVolume"), "reversedVolume")
        rail_transaction_count = sum(values[0] for values in expected.values())
        rail_settled_count = sum(values[1] for values in expected.values())
        rail_settled_volume = sum((values[2] for values in expected.values()), _ZERO)
        rail_reversed_volume = sum((values[3] for values in expected.values()), _ZERO)
        if reported_count != rail_transaction_count:
            raise ValueError("regulatory report transaction count does not match its rails")
        if expected_count != rail_settled_count or expected_count > reported_count:
            raise ValueError("regulatory report settled count does not match its rails")
        if expected_volume != rail_settled_volume:
            raise ValueError("regulatory report settled volume does not match its rails")
        if reported_volume != rail_reversed_volume:
            raise ValueError("regulatory report reversed volume does not match its rails")

        findings = []
        for rail in sorted(set(expected) | set(observed)):
            expected_values = expected.get(rail, (0, 0, _ZERO, _ZERO))
            observed_count_for_rail, observed_volume_for_rail = observed.get(
                rail, (0, _ZERO)
            )
            expected_count_for_rail = expected_values[1]
            expected_volume_for_rail = expected_values[2]
            if expected_count_for_rail != observed_count_for_rail:
                findings.append(RegulatoryFinding(
                    rail,
                    "SETTLEMENT_COUNT_MISMATCH",
                    expected_count_for_rail,
                    observed_count_for_rail,
                    expected_volume_for_rail,
                    observed_volume_for_rail,
                    (expected_volume_for_rail - observed_volume_for_rail).quantize(_CENT),
                ))
            if expected_volume_for_rail != observed_volume_for_rail:
                findings.append(RegulatoryFinding(
                    rail,
                    "SETTLEMENT_VOLUME_MISMATCH",
                    expected_count_for_rail,
                    observed_count_for_rail,
                    expected_volume_for_rail,
                    observed_volume_for_rail,
                    (expected_volume_for_rail - observed_volume_for_rail).quantize(_CENT),
                ))

        observed_count = sum(values[0] for values in observed.values())
        observed_volume = sum((values[1] for values in observed.values()), _ZERO)
        return RegulatoryReconciliationReport(
            institution_code,
            reference_date,
            source_digest,
            expected_count,
            observed_count,
            expected_volume,
            observed_volume.quantize(_CENT),
            tuple(findings),
        )

    def _expected_by_rail(
        self, report: Mapping[str, object]
    ) -> dict[str, tuple[int, int, Decimal, Decimal]]:
        rails = report.get("rails")
        if not isinstance(rails, list):
            raise ValueError("regulatory report rails must be a list")
        expected = {}
        for row_number, item in enumerate(rails, start=1):
            if not isinstance(item, Mapping):
                raise ValueError(f"regulatory report rail {row_number} must be a mapping")
            rail = item.get("rail")
            if not isinstance(rail, str) or rail not in _SUPPORTED_RAILS:
                raise ValueError(f"regulatory report rail {row_number} is unsupported")
            if rail in expected:
                raise ValueError(f"regulatory report contains duplicate rail {rail}")
            transaction_count = self._integer(
                item.get("transactionCount"), f"rails[{row_number}].transactionCount"
            )
            settled_count = self._integer(
                item.get("settledCount"), f"rails[{row_number}].settledCount"
            )
            settled_volume = self._money(
                item.get("settledVolume"), f"rails[{row_number}].settledVolume"
            )
            reversed_volume = self._money(
                item.get("reversedVolume"), f"rails[{row_number}].reversedVolume"
            )
            if settled_count > transaction_count:
                raise ValueError(f"regulatory report rail {row_number} has invalid counts")
            expected[rail] = (
                transaction_count,
                settled_count,
                settled_volume,
                reversed_volume,
            )
        return expected

    def _observed_by_rail(
        self, transactions: Iterable[Mapping[str, object]]
    ) -> dict[str, tuple[int, Decimal]]:
        if transactions is None:
            raise ValueError("settled_transactions are required")
        totals = defaultdict(lambda: [0, _ZERO])
        seen_ids = set()
        for row_number, transaction in enumerate(transactions, start=1):
            if not isinstance(transaction, Mapping):
                raise ValueError(f"settled transaction {row_number} must be a mapping")
            transaction_id = transaction.get("transaction_id")
            if not isinstance(transaction_id, str) or not transaction_id.strip():
                raise ValueError(f"settled transaction {row_number} has no transaction_id")
            transaction_id = transaction_id.strip()
            if transaction_id in seen_ids:
                raise ValueError(f"duplicate settled transaction_id at row {row_number}")
            seen_ids.add(transaction_id)
            rail = transaction.get("rail")
            if not isinstance(rail, str) or rail.strip().upper() not in _SUPPORTED_RAILS:
                raise ValueError(f"settled transaction {row_number} has an unsupported rail")
            rail = rail.strip().upper()
            amount = self._money(
                transaction.get("amount"), f"settled transaction {row_number}.amount"
            )
            if amount <= 0:
                raise ValueError(f"settled transaction {row_number} has an invalid amount")
            totals[rail][0] += 1
            totals[rail][1] += amount
        return {
            rail: (values[0], values[1].quantize(_CENT))
            for rail, values in totals.items()
        }

    def _integer(self, value: object, field: str) -> int:
        if isinstance(value, bool) or not isinstance(value, int) or value < 0:
            raise ValueError(f"regulatory report {field} must be a non-negative integer")
        return value

    def _money(self, value: object, field: str) -> Decimal:
        try:
            amount = Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"{field} must be a valid amount") from None
        if not amount.is_finite() or amount < 0 or amount.as_tuple().exponent < -2:
            raise ValueError(f"{field} must be a non-negative amount with at most two decimals")
        return amount.quantize(_CENT)
