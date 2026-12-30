# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from collections import defaultdict
from dataclasses import dataclass
from datetime import date, datetime
from decimal import Decimal, InvalidOperation
import hashlib
import hmac
import json
import re
from typing import Iterable, Mapping, Protocol
from uuid import UUID
from zoneinfo import ZoneInfo


_CENT = Decimal("0.01")
_ZERO = Decimal("0.00")
_SUPPORTED_RAILS = frozenset({"PIX", "TED", "BOLETO", "CARD"})
_MAXIMUM_BATCH_SIZE = 50_000
_DIGEST_PATTERN = re.compile(r"[0-9a-f]{64}\Z")
_EVENT_TRANSACTION_ID_PATTERN = re.compile(r"[1-9][0-9]{0,18}\Z")
_BATCH_ID_PATTERN = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]{0,63}\Z")
_PIX_MED_EVENT_TYPE = "PIX_MED_REFUND_STATUS_V1"
_BRAZIL_ZONE = ZoneInfo("America/Sao_Paulo")
_MAXIMUM_MED_REFUND_EVENTS = 50_000
_REFUND_TRANSITIONS = {
    "ACCEPTED": {"PROCESSING", "REJECTED", "COMPLETED"},
    "PROCESSING": {"REJECTED", "COMPLETED"},
    "REJECTED": set(),
    "COMPLETED": set(),
}


class PixMedLedgerClient(Protocol):
    def submit_pix_med_refund_reconciliation(
        self,
        reference_date: str,
        submission_id: str,
        expected_count: int | None,
        observed_count: int,
        expected_volume: Decimal,
        observed_volume: Decimal,
        source_digest: str,
    ) -> Mapping[str, object]:
        ...


class PixMedReviewQueue(Protocol):
    def enqueue_pix_med_reconciliation(
        self,
        reconciliation: Mapping[str, object],
    ) -> object:
        ...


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
    expected_refund_count: int | None = None
    observed_refund_count: int = 0
    expected_refund_volume: Decimal = _ZERO
    observed_refund_volume: Decimal = _ZERO

    @property
    def is_reconciled(self) -> bool:
        return not self.findings


class BacenReportReconciler:
    def reconcile(
        self,
        regulatory_report: Mapping[str, object],
        settled_transactions: Iterable[Mapping[str, object]],
        refund_events: Iterable[Mapping[str, object]] = (),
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
        expected_refund_count_value = regulatory_report.get("reversedCount")
        expected_refund_count = (
            None
            if expected_refund_count_value is None
            else self._integer(expected_refund_count_value, "reversedCount")
        )
        expected_refund_volume = self._money(
            regulatory_report.get("reversedVolume"),
            "reversedVolume",
        )
        observed_refund_count, observed_refund_volume = self._observed_refunds(
            refund_events
        )
        expected_count = self._integer(regulatory_report.get("settledCount"), "settledCount")
        expected_volume = self._money(regulatory_report.get("settledVolume"), "settledVolume")
        reported_count = self._integer(regulatory_report.get("transactionCount"), "transactionCount")
        reported_volume = self._money(regulatory_report.get("reversedVolume"), "reversedVolume")
        rail_transaction_count = sum(values[0] for values in expected.values())
        rail_settled_count = sum(values[1] for values in expected.values())
        rail_settled_volume = sum((values[2] for values in expected.values()), _ZERO)
        rail_reversed_volume = sum((values[3] for values in expected.values()), _ZERO)
        rail_reversed_counts = [values[4] for values in expected.values()]
        if reported_count != rail_transaction_count:
            raise ValueError("regulatory report transaction count does not match its rails")
        if expected_count != rail_settled_count or expected_count > reported_count:
            raise ValueError("regulatory report settled count does not match its rails")
        if expected_volume != rail_settled_volume:
            raise ValueError("regulatory report settled volume does not match its rails")
        if reported_volume != rail_reversed_volume:
            raise ValueError("regulatory report reversed volume does not match its rails")
        if (
            expected_refund_count is not None
            and all(count is not None for count in rail_reversed_counts)
            and expected_refund_count != sum(rail_reversed_counts)
        ):
            raise ValueError(
                "regulatory report reversed count does not match its rails"
            )

        findings = []
        for rail in sorted(set(expected) | set(observed)):
            expected_values = expected.get(rail, (0, 0, _ZERO, _ZERO, None))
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

        if (
            expected_refund_count is not None
            and expected_refund_count != observed_refund_count
        ):
            findings.append(RegulatoryFinding(
                "PIX",
                "PIX_MED_REFUND_COUNT_MISMATCH",
                expected_refund_count,
                observed_refund_count,
                expected_refund_volume,
                observed_refund_volume,
                (expected_refund_volume - observed_refund_volume).quantize(_CENT),
            ))
        if expected_refund_volume != observed_refund_volume:
            findings.append(RegulatoryFinding(
                "PIX",
                "PIX_MED_REFUND_VOLUME_MISMATCH",
                expected_refund_count or 0,
                observed_refund_count,
                expected_refund_volume,
                observed_refund_volume,
                (expected_refund_volume - observed_refund_volume).quantize(_CENT),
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
            expected_refund_count,
            observed_refund_count,
            expected_refund_volume,
            observed_refund_volume,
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
        refund_history = defaultdict(list)
        refund_event_count = 0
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
            elif event_type == _PIX_MED_EVENT_TYPE:
                refund = self._decode_med_refund_event(event, row_number)
                seen = refund_history[refund["refund_id"]]
                if any(item["source_digest"] == refund["source_digest"] for item in seen):
                    continue
                if any(not self._same_refund_identity(item, refund) for item in seen):
                    raise ValueError(
                        f"MED refund event {row_number} changes refund identity"
                    )
                if any(item["occurred_at"] == refund["occurred_at"] for item in seen):
                    raise ValueError(
                        f"MED refund event {row_number} conflicts at the same instant"
                    )
                seen.append(refund)
                refund_event_count += 1
            else:
                raise ValueError(
                    f"settlement event {row_number} has an unsupported event type"
                )
            if refund_event_count > _MAXIMUM_MED_REFUND_EVENTS:
                raise ValueError("MED refund event stream exceeds the supported size")
        refunds = self._current_med_refunds(refund_history, reference_date)
        return self.reconcile(regulatory_report, transactions, refunds)

    def reconcile_and_submit_pix_med(
        self,
        regulatory_report: Mapping[str, object],
        settlement_events: Iterable[Mapping[str, object] | str],
        submission_id: str,
        ledger_client: PixMedLedgerClient,
        review_queue: PixMedReviewQueue,
    ) -> Mapping[str, object]:
        result = self.reconcile_events(regulatory_report, settlement_events)
        try:
            expected_submission_id = str(UUID(submission_id))
        except (TypeError, ValueError, AttributeError):
            raise ValueError("submission_id must be a UUID") from None
        response = ledger_client.submit_pix_med_refund_reconciliation(
            result.reference_date.isoformat(),
            submission_id,
            result.expected_refund_count,
            result.observed_refund_count,
            result.expected_refund_volume,
            result.observed_refund_volume,
            result.source_digest,
        )
        if not isinstance(response, Mapping):
            raise TypeError("ledger client must return a reconciliation mapping")
        if response.get("submissionId") != expected_submission_id:
            raise ValueError("ledger response belongs to another PIX MED submission")
        if response.get("sourceDigest") != result.source_digest:
            raise ValueError("ledger response has a different PIX MED source digest")
        review_queue.enqueue_pix_med_reconciliation(response)
        return response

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
            _PIX_MED_EVENT_TYPE,
        }:
            raise ValueError(
                f"settlement event {row_number} has an unsupported event type"
            )
        event_reference = event.get("reference_date")
        if (
            event.get("eventType") != _PIX_MED_EVENT_TYPE
            and event_reference != reference_value
        ):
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

    def _decode_med_refund_event(
        self,
        event: Mapping[str, object],
        row_number: int,
    ) -> dict[str, object]:
        notification_id = event.get("notificationId")
        recipient_id = event.get("recipientId")
        channels = event.get("channels")
        priority = event.get("priority")
        payload = event.get("payload")
        if (
            not isinstance(notification_id, str)
            or not isinstance(recipient_id, str)
            or not recipient_id.strip()
            or not isinstance(channels, list)
            or any(not isinstance(channel, str) or not channel for channel in channels)
            or not isinstance(priority, str)
            or not isinstance(payload, Mapping)
        ):
            raise ValueError(f"MED refund event {row_number} has an invalid envelope")

        refund_id = payload.get("refundId")
        transaction_id = payload.get("transactionId")
        amount_value = payload.get("amount")
        status = payload.get("status")
        reason = payload.get("reason")
        protocol = payload.get("protocol")
        processed_at_value = payload.get("processedAt")
        if (
            not isinstance(refund_id, str)
            or not refund_id.strip()
            or notification_id != f"pix-med-refund:{refund_id}"
            or not isinstance(transaction_id, str)
            or not transaction_id.strip()
            or not isinstance(amount_value, str)
            or not isinstance(status, str)
            or status not in _REFUND_TRANSITIONS
            or not isinstance(reason, str)
            or reason not in {"FRAUD", "OPERATIONAL_FAILURE"}
            or (protocol is not None and not isinstance(protocol, str))
            or not isinstance(processed_at_value, str)
            or payload.get("event") != "PIX_MED_REFUND_STATUS"
        ):
            raise ValueError(f"MED refund event {row_number} has an invalid payload")

        amount = self._money(amount_value, f"MED refund event {row_number}.amount")
        if amount <= 0 or format(amount, ".2f") != amount_value:
            raise ValueError(
                f"MED refund event {row_number} amount is not canonical"
            )
        try:
            occurred_at = datetime.fromisoformat(
                processed_at_value.replace("Z", "+00:00")
            )
        except ValueError:
            raise ValueError(
                f"MED refund event {row_number} has an invalid timestamp"
            ) from None
        if occurred_at.tzinfo is None:
            raise ValueError(
                f"MED refund event {row_number} timestamp must include a timezone"
            )

        canonical_fields = (
            event["schemaVersion"],
            event["eventType"],
            notification_id,
            recipient_id,
            ",".join(channels),
            priority,
            payload["event"],
            transaction_id,
            refund_id,
            amount_value,
            status,
            reason,
            "" if protocol is None else protocol,
            processed_at_value,
        )
        canonical = "".join(
            f"{len(value.encode('utf-8'))}:{value}\n"
            for value in canonical_fields
        )
        self._verify_event_digest(
            event.get("sourceDigest"),
            canonical,
            f"MED refund event {row_number}",
        )
        return {
            "refund_id": refund_id.strip(),
            "transaction_id": transaction_id.strip(),
            "amount": amount,
            "status": status,
            "reason": reason,
            "recipient_id": recipient_id.strip(),
            "source_digest": event["sourceDigest"],
            "occurred_at": occurred_at,
            "business_date": occurred_at.astimezone(_BRAZIL_ZONE).date(),
        }

    def _same_refund_identity(
        self,
        first: Mapping[str, object],
        second: Mapping[str, object],
    ) -> bool:
        return all(
            first[field] == second[field]
            for field in (
                "transaction_id",
                "amount",
                "reason",
                "recipient_id",
            )
        )

    def _current_med_refunds(
        self,
        histories: Mapping[str, list[Mapping[str, object]]],
        reference_date: date,
    ) -> list[dict[str, object]]:
        completed = []
        for refund_history in histories.values():
            prior_status = None
            latest = None
            for refund in sorted(
                refund_history,
                key=lambda item: item["occurred_at"],
            ):
                if (
                    prior_status is not None
                    and refund["status"] != prior_status
                    and refund["status"] not in _REFUND_TRANSITIONS[prior_status]
                ):
                    raise ValueError("MED refund status history is not monotonic")
                prior_status = refund["status"]
                latest = refund
            if (
                latest is not None
                and latest["status"] == "COMPLETED"
                and latest["business_date"] == reference_date
            ):
                completed.append({
                    "refund_id": latest["refund_id"],
                    "amount": latest["amount"],
                    "status": "COMPLETED",
                })
        return completed

    def _observed_refunds(
        self,
        refund_events: Iterable[Mapping[str, object]],
    ) -> tuple[int, Decimal]:
        if refund_events is None:
            raise ValueError("refund_events are required")
        by_refund = {}
        for row_number, refund in enumerate(refund_events, start=1):
            if not isinstance(refund, Mapping):
                raise ValueError(f"MED refund {row_number} must be a mapping")
            refund_id = refund.get("refund_id")
            if not isinstance(refund_id, str) or not refund_id.strip():
                raise ValueError(f"MED refund {row_number} has no refund_id")
            status = refund.get("status")
            if status != "COMPLETED":
                if status not in _REFUND_TRANSITIONS:
                    raise ValueError(f"MED refund {row_number} has an invalid status")
                continue
            amount = self._money(
                refund.get("amount"),
                f"MED refund {row_number}.amount",
            )
            if amount <= 0:
                raise ValueError(f"MED refund {row_number} has an invalid amount")
            prior = by_refund.get(refund_id)
            if prior is not None:
                if prior != amount:
                    raise ValueError(
                        f"MED refund {row_number} reuses a refund_id with another amount"
                    )
                continue
            by_refund[refund_id] = amount
        return len(by_refund), sum(by_refund.values(), _ZERO).quantize(_CENT)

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
        risk_assessment_digest = event.get("riskAssessmentDigest")
        if risk_assessment_digest is not None and (
            not isinstance(risk_assessment_digest, str)
            or not _DIGEST_PATTERN.fullmatch(risk_assessment_digest)
        ):
            raise ValueError(
                f"settlement transaction {row_number} has an invalid risk assessment digest"
            )
        canonical = (
            f"{transaction_id}|{rail}|{raw_amount}|{settled_at_value}"
        )
        transaction = {
            "transaction_id": transaction_id,
            "rail": rail,
            "amount": amount,
        }
        if risk_assessment_digest is not None:
            canonical += f"|{risk_assessment_digest}"
            transaction["risk_assessment_digest"] = risk_assessment_digest
        return transaction, canonical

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
    ) -> dict[str, tuple[int, int, Decimal, Decimal, int | None]]:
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
            reversed_count_value = item.get("reversedCount")
            reversed_count = (
                None
                if reversed_count_value is None
                else self._integer(
                    reversed_count_value,
                    f"rails[{row_number}].reversedCount",
                )
            )
            if settled_count > transaction_count:
                raise ValueError(f"regulatory report rail {row_number} has invalid counts")
            expected[rail] = (
                transaction_count,
                settled_count,
                settled_volume,
                reversed_volume,
                reversed_count,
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
