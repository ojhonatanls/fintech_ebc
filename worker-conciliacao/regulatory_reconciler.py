from collections import defaultdict
from dataclasses import dataclass
from datetime import date, datetime
from decimal import Decimal, InvalidOperation
import hashlib
import hmac
import json
import re
from typing import Iterable, Mapping


_CENT = Decimal("0.01")
_ZERO = Decimal("0.00")
_SUPPORTED_RAILS = frozenset({"PIX", "TED", "BOLETO"})
_MAXIMUM_BATCH_SIZE = 50_000
_DIGEST_PATTERN = re.compile(r"[0-9a-f]{64}\Z")
_EVENT_TRANSACTION_ID_PATTERN = re.compile(r"[1-9][0-9]{0,18}\Z")
_BATCH_ID_PATTERN = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]{0,63}\Z")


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
        if "reportDigest" in regulatory_report:
            report_digest = regulatory_report.get("reportDigest")
            if not isinstance(report_digest, str) or not _DIGEST_PATTERN.fullmatch(
                report_digest
            ):
                raise ValueError("regulatory report has an invalid report digest")
            canonical_report = dict(regulatory_report)
            del canonical_report["reportDigest"]
            try:
                report_payload = json.dumps(
                    canonical_report,
                    ensure_ascii=False,
                    sort_keys=True,
                    separators=(",", ":"),
                    allow_nan=False,
                )
            except (TypeError, ValueError):
                raise ValueError(
                    "regulatory report has an invalid report digest"
                ) from None
            expected_report_digest = hashlib.sha256(
                report_payload.encode("utf-8")
            ).hexdigest()
            if not hmac.compare_digest(report_digest, expected_report_digest):
                raise ValueError(
                    "regulatory report failed report digest validation"
                )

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

    def reconcile_events(
        self,
        regulatory_report: Mapping[str, object],
        settlement_events: Iterable[Mapping[str, object] | str],
    ) -> RegulatoryReconciliationReport:
        if not isinstance(regulatory_report, Mapping):
            raise TypeError("regulatory_report must be a mapping")
        if settlement_events is None:
            raise ValueError("settlement_events are required")
        reference_value = regulatory_report.get("referenceDate")
        if not isinstance(reference_value, str):
            raise ValueError("regulatory report has an invalid reference date")
        try:
            reference_date = date.fromisoformat(reference_value)
        except ValueError:
            raise ValueError("regulatory report has an invalid reference date") from None
        if reference_date.isoformat() != reference_value:
            raise ValueError("regulatory report has an invalid reference date")

        transactions = []
        for row_number, raw_event in enumerate(settlement_events, start=1):
            event = self._event_mapping(raw_event, row_number)
            self._validate_event_envelope(event, reference_value, row_number)
            event_type = event.get("eventType")
            if event_type == "LEDGER_SETTLEMENT_V1":
                transactions.append(self._decode_transaction_event(
                    event, reference_date, row_number
                ))
            elif event_type == "LEDGER_SETTLEMENT_BATCH_V1":
                transactions.extend(self._decode_batch_event(
                    event, reference_date, row_number
                ))
            else:
                raise ValueError(
                    f"settlement event {row_number} has an unsupported event type"
                )
        return self.reconcile(regulatory_report, transactions)

    def _event_mapping(
        self,
        raw_event: Mapping[str, object] | str,
        row_number: int,
    ) -> Mapping[str, object]:
        if isinstance(raw_event, str):
            try:
                raw_event = json.loads(raw_event)
            except json.JSONDecodeError:
                raise ValueError(
                    f"settlement event {row_number} is not valid JSON"
                ) from None
        if not isinstance(raw_event, Mapping):
            raise ValueError(
                f"settlement event {row_number} must be a mapping or JSON string"
            )
        return raw_event

    def _validate_event_envelope(
        self,
        event: Mapping[str, object],
        reference_value: str,
        row_number: int,
    ) -> None:
        if event.get("schemaVersion") != "1.0":
            raise ValueError(
                f"settlement event {row_number} has an unsupported schema version"
            )
        if event.get("eventType") not in {
            "LEDGER_SETTLEMENT_V1",
            "LEDGER_SETTLEMENT_BATCH_V1",
        }:
            raise ValueError(
                f"settlement event {row_number} has an unsupported event type"
            )
        event_reference = event.get("reference_date")
        if event_reference != reference_value:
            raise ValueError(
                f"settlement event {row_number} has a different reference date"
            )

    def _decode_transaction_event(
        self,
        event: Mapping[str, object],
        reference_date: date,
        row_number: int,
    ) -> dict[str, object]:
        transaction, canonical = self._normalize_event_transaction(
            event, reference_date, row_number
        )
        self._verify_event_digest(
            event.get("sourceDigest"),
            canonical,
            f"settlement event {row_number}",
        )
        return transaction

    def _decode_batch_event(
        self,
        event: Mapping[str, object],
        reference_date: date,
        row_number: int,
    ) -> list[dict[str, object]]:
        batch_id = event.get("batch_id")
        if not isinstance(batch_id, str) or not _BATCH_ID_PATTERN.fullmatch(batch_id):
            raise ValueError(f"settlement batch {row_number} has an invalid batch id")
        raw_transactions = event.get("transactions")
        if not isinstance(raw_transactions, list):
            raise ValueError(f"settlement batch {row_number} transactions must be a list")
        if not raw_transactions:
            raise ValueError(f"settlement batch {row_number} cannot be empty")
        if len(raw_transactions) > _MAXIMUM_BATCH_SIZE:
            raise ValueError(
                f"settlement batch {row_number} exceeds the maximum transaction count"
            )

        normalized = []
        canonical_rows = []
        seen_ids = set()
        for transaction_number, raw_transaction in enumerate(
            raw_transactions, start=1
        ):
            if not isinstance(raw_transaction, Mapping):
                raise ValueError(
                    f"settlement batch {row_number} transaction "
                    f"{transaction_number} must be a mapping"
                )
            transaction, canonical = self._normalize_event_transaction(
                raw_transaction,
                reference_date,
                transaction_number,
            )
            transaction_id = transaction["transaction_id"]
            if transaction_id in seen_ids:
                raise ValueError(
                    f"settlement batch {row_number} contains duplicate transaction ids"
                )
            seen_ids.add(transaction_id)
            normalized.append(transaction)
            canonical_rows.append((int(transaction_id), canonical))

        ordered_rows = sorted(canonical_rows, key=lambda row: row[0])
        self._verify_event_digest(
            event.get("sourceDigest"),
            "\n".join(row[1] for row in ordered_rows),
            f"settlement batch {row_number}",
        )
        self._verify_batch_totals(event, normalized, row_number)
        return normalized

    def _normalize_event_transaction(
        self,
        event: Mapping[str, object],
        reference_date: date,
        row_number: int,
    ) -> tuple[dict[str, object], str]:
        transaction_id = event.get("transaction_id")
        if (
            not isinstance(transaction_id, str)
            or not _EVENT_TRANSACTION_ID_PATTERN.fullmatch(transaction_id)
        ):
            raise ValueError(
                f"settlement transaction {row_number} has an invalid transaction id"
            )
        rail = event.get("rail")
        if not isinstance(rail, str) or rail not in _SUPPORTED_RAILS:
            raise ValueError(
                f"settlement transaction {row_number} has an unsupported rail"
            )
        raw_amount = event.get("amount")
        if not isinstance(raw_amount, str):
            raise ValueError(
                f"settlement transaction {row_number} has an invalid amount"
            )
        amount = self._money(raw_amount, f"settlement transaction {row_number}.amount")
        if format(amount, ".2f") != raw_amount:
            raise ValueError(
                f"settlement transaction {row_number} amount is not canonical"
            )
        settled_at_value = event.get("settled_at")
        if not isinstance(settled_at_value, str):
            raise ValueError(
                f"settlement transaction {row_number} has an invalid timestamp"
            )
        try:
            settled_at = datetime.fromisoformat(settled_at_value)
        except ValueError:
            raise ValueError(
                f"settlement transaction {row_number} has an invalid timestamp"
            ) from None
        if settled_at.date() != reference_date:
            raise ValueError(
                f"settlement transaction {row_number} is outside the reference date"
            )
        canonical = (
            f"{transaction_id}|{rail}|{raw_amount}|{settled_at_value}"
        )
        return {
            "transaction_id": transaction_id,
            "rail": rail,
            "amount": amount,
        }, canonical

    def _verify_event_digest(
        self,
        digest_value: object,
        canonical: str,
        source: str,
    ) -> None:
        if not isinstance(digest_value, str) or not _DIGEST_PATTERN.fullmatch(
            digest_value
        ):
            raise ValueError(f"{source} has an invalid source digest")
        expected_digest = hashlib.sha256(
            canonical.encode("utf-8")
        ).hexdigest()
        if not hmac.compare_digest(digest_value, expected_digest):
            raise ValueError(f"{source} failed source digest validation")

    def _verify_batch_totals(
        self,
        event: Mapping[str, object],
        transactions: list[dict[str, object]],
        row_number: int,
    ) -> None:
        transaction_count = self._integer(
            event.get("transactionCount"),
            f"settlement batch {row_number}.transactionCount",
        )
        if transaction_count != len(transactions):
            raise ValueError(
                f"settlement batch {row_number} count does not match its transactions"
            )
        settled_volume_value = event.get("settledVolume")
        if not isinstance(settled_volume_value, str):
            raise ValueError(
                f"settlement batch {row_number} has an invalid total volume"
            )
        settled_volume = self._money(
            settled_volume_value,
            f"settlement batch {row_number}.settledVolume",
        )
        if format(settled_volume, ".2f") != settled_volume_value:
            raise ValueError(
                f"settlement batch {row_number} total volume is not canonical"
            )
        actual_volume = sum(
            (transaction["amount"] for transaction in transactions),
            _ZERO,
        ).quantize(_CENT)
        if settled_volume != actual_volume:
            raise ValueError(
                f"settlement batch {row_number} volume does not match its transactions"
            )

        expected_by_rail = defaultdict(lambda: [0, _ZERO])
        for transaction in transactions:
            expected_by_rail[transaction["rail"]][0] += 1
            expected_by_rail[transaction["rail"]][1] += transaction["amount"]
        actual_by_rail = {}
        raw_rails = event.get("rails")
        if not isinstance(raw_rails, list):
            raise ValueError(f"settlement batch {row_number} rails must be a list")
        for rail_number, rail_summary in enumerate(raw_rails, start=1):
            if not isinstance(rail_summary, Mapping):
                raise ValueError(
                    f"settlement batch {row_number} rail {rail_number} must be a mapping"
                )
            rail = rail_summary.get("rail")
            if not isinstance(rail, str) or rail not in _SUPPORTED_RAILS:
                raise ValueError(
                    f"settlement batch {row_number} has an unsupported rail summary"
                )
            if rail in actual_by_rail:
                raise ValueError(
                    f"settlement batch {row_number} contains duplicate rail summaries"
                )
            count = self._integer(
                rail_summary.get("transactionCount"),
                f"settlement batch {row_number}.rails[{rail_number}].transactionCount",
            )
            volume_value = rail_summary.get("settledVolume")
            if not isinstance(volume_value, str):
                raise ValueError(
                    f"settlement batch {row_number} has an invalid rail volume"
                )
            volume = self._money(
                volume_value,
                f"settlement batch {row_number}.rails[{rail_number}].settledVolume",
            )
            if format(volume, ".2f") != volume_value:
                raise ValueError(
                    f"settlement batch {row_number} rail volume is not canonical"
                )
            actual_by_rail[rail] = (count, volume)
        expected_rail_values = {
            rail: (values[0], values[1].quantize(_CENT))
            for rail, values in expected_by_rail.items()
        }
        if actual_by_rail != expected_rail_values:
            raise ValueError(
                f"settlement batch {row_number} rail totals do not match its transactions"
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
