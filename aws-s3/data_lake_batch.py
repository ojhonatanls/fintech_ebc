# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import argparse
import hashlib
import hmac
import json
import re
from dataclasses import dataclass
from datetime import date, datetime
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any, Iterable
from zoneinfo import ZoneInfo


SCHEMA_VERSION = "1.0"
TRANSACTION_EVENT_TYPE = "LEDGER_SETTLEMENT_V1"
MAXIMUM_BATCH_SIZE = 50_000
MAXIMUM_EVENT_LENGTH = 16_384
_BATCH_ID_PATTERN = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]{0,63}")
_TRANSACTION_ID_PATTERN = re.compile(r"[1-9][0-9]{0,18}")
_DIGEST_PATTERN = re.compile(r"[0-9a-f]{64}")
_PIX_MED_EVENT_TYPE = "PIX_MED_REFUND_STATUS_V1"
_PIX_MED_BATCH_EVENT_TYPE = "PIX_MED_REFUND_EVIDENCE_BATCH_V1"
_BRAZIL_ZONE = ZoneInfo("America/Sao_Paulo")
_PIX_MED_TRANSITIONS = {
    "ACCEPTED": {"PROCESSING", "REJECTED", "COMPLETED"},
    "PROCESSING": {"REJECTED", "COMPLETED"},
    "REJECTED": set(),
    "COMPLETED": set(),
}
_PIX_MED_SEQUENCE = {"ACCEPTED": 1, "PROCESSING": 2, "REJECTED": 3, "COMPLETED": 3}
_LOCAL_DATE_TIME_PATTERN = re.compile(
    r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}"
    r"(?::[0-9]{2}(?:\.[0-9]{1,9})?)?"
)
_MAXIMUM_TRANSACTION_ID = 9_223_372_036_854_775_807
_EXPECTED_FIELDS = frozenset(
    {
        "schemaVersion",
        "eventType",
        "transaction_id",
        "rail",
        "amount",
        "settled_at",
        "reference_date",
        "sourceDigest",
    }
)
_OPTIONAL_FIELDS = frozenset({"riskAssessmentDigest"})


class SettlementBatchError(ValueError):
    pass


@dataclass(frozen=True)
class SettlementEntry:
    transaction_id: str
    rail: str
    amount: Decimal
    amount_text: str
    settled_at: str
    reference_date: str
    source_digest: str
    risk_assessment_digest: str | None = None

    def canonical_value(self) -> str:
        value = (
            f"{self.transaction_id}|{self.rail}|{self.amount_text}|{self.settled_at}"
        )
        if self.risk_assessment_digest is not None:
            value += f"|{self.risk_assessment_digest}"
        return value

    def as_event(self) -> dict[str, str]:
        event = {
            "schemaVersion": SCHEMA_VERSION,
            "eventType": TRANSACTION_EVENT_TYPE,
            "transaction_id": self.transaction_id,
            "rail": self.rail,
            "amount": self.amount_text,
            "settled_at": self.settled_at,
            "reference_date": self.reference_date,
            "sourceDigest": self.source_digest,
        }
        if self.risk_assessment_digest is not None:
            event["riskAssessmentDigest"] = self.risk_assessment_digest
        return event


@dataclass(frozen=True)
class RailSummary:
    rail: str
    transaction_count: int
    settled_volume: str

    def as_dict(self) -> dict[str, str | int]:
        result = {
            "rail": self.rail,
            "transactionCount": self.transaction_count,
            "settledVolume": self.settled_volume,
        }
        if self.rail == "CARD":
            result["retentionScope"] = "CARD_DISPUTE_EVIDENCE"
        return result


@dataclass(frozen=True)
class SettlementBatch:
    batch_id: str
    reference_date: str
    transactions: tuple[SettlementEntry, ...]
    rails: tuple[RailSummary, ...]
    settled_volume: str
    source_digest: str
    object_sha256: str
    object_key: str
    content: bytes

    def manifest(self) -> dict[str, Any]:
        return {
            "schemaVersion": SCHEMA_VERSION,
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": self.batch_id,
            "reference_date": self.reference_date,
            "transactionCount": len(self.transactions),
            "settledVolume": self.settled_volume,
            "sourceDigest": self.source_digest,
            "objectSha256": self.object_sha256,
            "objectKey": self.object_key,
            "rails": [summary.as_dict() for summary in self.rails],
        }


@dataclass(frozen=True)
class PixMedEvidenceEntry:
    event: dict[str, Any]
    refund_id: str
    status_sequence: int
    status: str
    source_digest: str


@dataclass(frozen=True)
class PixMedEvidenceBatch:
    batch_id: str
    reference_date: str
    events: tuple[PixMedEvidenceEntry, ...]
    refund_count: int
    source_digest: str
    object_sha256: str
    object_key: str
    content: bytes

    def manifest(self) -> dict[str, Any]:
        return {
            "schemaVersion": SCHEMA_VERSION,
            "eventType": _PIX_MED_BATCH_EVENT_TYPE,
            "batch_id": self.batch_id,
            "reference_date": self.reference_date,
            "statusEventCount": len(self.events),
            "refundCount": self.refund_count,
            "retentionScope": "PIX_MED_CASE_EVIDENCE",
            "sourceDigest": self.source_digest,
            "objectSha256": self.object_sha256,
            "objectKey": self.object_key,
        }


def _require_text(payload: dict[str, Any], field: str, line_number: int) -> str:
    value = payload.get(field)
    if not isinstance(value, str) or not value:
        raise SettlementBatchError(f"Line {line_number}: invalid {field}")
    return value


def _pix_med_digest(
    event: dict[str, Any],
    payload: dict[str, Any],
    channels: list[str],
    priority: str,
) -> str:
    values = (
        event["schemaVersion"], event["eventType"], event["notificationId"],
        event["recipientId"], ",".join(channels), priority, payload["event"],
        payload["transactionId"], payload["refundId"], payload["amount"],
        payload["status"], payload["reason"],
        "" if payload["protocol"] is None else payload["protocol"],
        payload["processedAt"],
    )
    return hashlib.sha256(
        "".join(f"{len(value.encode('utf-8'))}:{value}\n" for value in values).encode("utf-8")
    ).hexdigest()


def _parse_pix_med_entry(
    line: str,
    line_number: int,
    expected_date: str,
) -> PixMedEvidenceEntry:
    try:
        event = json.loads(line)
    except json.JSONDecodeError as error:
        raise SettlementBatchError(f"Line {line_number}: invalid JSON") from error
    envelope_fields = {
        "schemaVersion",
        "eventType",
        "notificationId",
        "recipientId",
        "channels",
        "priority",
        "sourceDigest",
        "payload",
    }
    if not isinstance(event, dict) or not envelope_fields.issubset(event):
        raise SettlementBatchError(f"Line {line_number}: PIX MED envelope is incomplete")
    if event["schemaVersion"] != SCHEMA_VERSION:
        raise SettlementBatchError(f"Line {line_number}: unsupported schema version")
    if event["eventType"] != _PIX_MED_EVENT_TYPE:
        raise SettlementBatchError(f"Line {line_number}: unsupported event type")
    if any(
        not isinstance(event[field], str) or not event[field].strip()
        for field in ("notificationId", "recipientId", "priority")
    ):
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED envelope")
    channels = event["channels"]
    if (
        not isinstance(channels, list)
        or any(not isinstance(channel, str) or not channel for channel in channels)
        or len(channels) != len(set(channels))
    ):
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED channels")
    payload = event["payload"]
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
        raise SettlementBatchError(f"Line {line_number}: PIX MED payload is incomplete")
    if payload["event"] != "PIX_MED_REFUND_STATUS":
        raise SettlementBatchError(f"Line {line_number}: unsupported PIX MED payload")
    for field in (
        "transactionId",
        "refundId",
        "amount",
        "status",
        "reason",
        "processedAt",
    ):
        if not isinstance(payload[field], str) or not payload[field].strip():
            raise SettlementBatchError(f"Line {line_number}: invalid PIX MED {field}")
    refund_id = payload["refundId"]
    if event["notificationId"] != f"pix-med-refund:{refund_id}":
        raise SettlementBatchError(f"Line {line_number}: mismatched notification ID")
    if payload["status"] not in _PIX_MED_TRANSITIONS:
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED status")
    if payload["reason"] not in {"FRAUD", "OPERATIONAL_FAILURE"}:
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED reason")
    protocol = payload["protocol"]
    if protocol is not None and (
        not isinstance(protocol, str)
        or protocol != protocol.strip()
        or len(protocol) > 128
    ):
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED protocol")
    try:
        amount = Decimal(payload["amount"])
    except InvalidOperation as error:
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED amount") from error
    if (
        not amount.is_finite()
        or amount <= 0
        or amount.as_tuple().exponent != -2
        or format(amount, "f") != payload["amount"]
    ):
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED amount")
    try:
        processed_at = datetime.fromisoformat(payload["processedAt"].replace("Z", "+00:00"))
    except ValueError as error:
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED processedAt") from error
    if processed_at.tzinfo is None:
        raise SettlementBatchError(f"Line {line_number}: PIX MED processedAt requires timezone")
    if processed_at.astimezone(_BRAZIL_ZONE).date().isoformat() != expected_date:
        raise SettlementBatchError(f"Line {line_number}: PIX MED event is outside reference_date")
    expected_sequence = _PIX_MED_SEQUENCE[payload["status"]]
    status_sequence = event.get("statusSequence", expected_sequence)
    if (
        isinstance(status_sequence, bool)
        or not isinstance(status_sequence, int)
        or status_sequence != expected_sequence
    ):
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED statusSequence")
    source_digest = event["sourceDigest"]
    if not isinstance(source_digest, str) or not _DIGEST_PATTERN.fullmatch(source_digest):
        raise SettlementBatchError(f"Line {line_number}: invalid PIX MED sourceDigest")
    if not hmac.compare_digest(
        source_digest,
        _pix_med_digest(event, payload, channels, event["priority"]),
    ):
        raise SettlementBatchError(f"Line {line_number}: PIX MED sourceDigest mismatch")
    return PixMedEvidenceEntry(
        event=event,
        refund_id=refund_id,
        status_sequence=status_sequence,
        status=payload["status"],
        source_digest=source_digest,
    )


def _parse_entry(line: str, line_number: int, expected_date: str) -> SettlementEntry:
    try:
        payload = json.loads(line)
    except json.JSONDecodeError as error:
        raise SettlementBatchError(f"Line {line_number}: invalid JSON") from error
    if (
        not isinstance(payload, dict)
        or set(payload) - _OPTIONAL_FIELDS != _EXPECTED_FIELDS
        or set(payload) - _EXPECTED_FIELDS - _OPTIONAL_FIELDS
    ):
        raise SettlementBatchError(f"Line {line_number}: event fields do not match schema 1.0")
    if payload["schemaVersion"] != SCHEMA_VERSION:
        raise SettlementBatchError(f"Line {line_number}: unsupported schema version")
    if payload["eventType"] != TRANSACTION_EVENT_TYPE:
        raise SettlementBatchError(f"Line {line_number}: unsupported event type")

    transaction_id = _require_text(payload, "transaction_id", line_number)
    if not _TRANSACTION_ID_PATTERN.fullmatch(transaction_id):
        raise SettlementBatchError(f"Line {line_number}: invalid transaction_id")
    if int(transaction_id) > _MAXIMUM_TRANSACTION_ID:
        raise SettlementBatchError(f"Line {line_number}: transaction_id exceeds long range")

    rail = _require_text(payload, "rail", line_number)
    if rail not in {"PIX", "TED", "BOLETO", "CARD"}:
        raise SettlementBatchError(f"Line {line_number}: unsupported rail")
    risk_assessment_digest = payload.get("riskAssessmentDigest")
    if risk_assessment_digest is not None and (
        not isinstance(risk_assessment_digest, str)
        or not _DIGEST_PATTERN.fullmatch(risk_assessment_digest)
    ):
        raise SettlementBatchError(
            f"Line {line_number}: invalid riskAssessmentDigest"
        )

    amount_text = _require_text(payload, "amount", line_number)
    try:
        amount = Decimal(amount_text)
    except InvalidOperation as error:
        raise SettlementBatchError(f"Line {line_number}: invalid amount") from error
    if not amount.is_finite() or amount <= 0 or amount.as_tuple().exponent != -2:
        raise SettlementBatchError(f"Line {line_number}: amount must be positive with scale 2")
    if format(amount, "f") != amount_text:
        raise SettlementBatchError(f"Line {line_number}: amount must use plain decimal notation")

    settled_at = _require_text(payload, "settled_at", line_number)
    if not _LOCAL_DATE_TIME_PATTERN.fullmatch(settled_at):
        raise SettlementBatchError(f"Line {line_number}: invalid settled_at")
    try:
        settled_datetime = datetime.fromisoformat(settled_at)
    except ValueError as error:
        raise SettlementBatchError(f"Line {line_number}: invalid settled_at") from error
    if settled_datetime.tzinfo is not None:
        raise SettlementBatchError(f"Line {line_number}: settled_at must use local time")

    reference_date = _require_text(payload, "reference_date", line_number)
    try:
        parsed_date = date.fromisoformat(reference_date)
    except ValueError as error:
        raise SettlementBatchError(f"Line {line_number}: invalid reference_date") from error
    if parsed_date.isoformat() != reference_date or reference_date != expected_date:
        raise SettlementBatchError(f"Line {line_number}: reference_date does not match batch")
    if settled_datetime.date() != parsed_date:
        raise SettlementBatchError(f"Line {line_number}: settled_at is outside reference_date")

    source_digest = _require_text(payload, "sourceDigest", line_number)
    if not _DIGEST_PATTERN.fullmatch(source_digest):
        raise SettlementBatchError(f"Line {line_number}: invalid sourceDigest")
    entry = SettlementEntry(
        transaction_id=transaction_id,
        rail=rail,
        amount=amount,
        amount_text=amount_text,
        settled_at=settled_at,
        reference_date=reference_date,
        source_digest=source_digest,
        risk_assessment_digest=risk_assessment_digest,
    )
    expected_digest = hashlib.sha256(entry.canonical_value().encode("utf-8")).hexdigest()
    if not hmac.compare_digest(source_digest, expected_digest):
        raise SettlementBatchError(f"Line {line_number}: sourceDigest mismatch")
    return entry


def prepare_pix_med_evidence_batch(
    lines: Iterable[str],
    batch_id: str,
    reference_date: str,
    expected_source_digest: str | None = None,
) -> PixMedEvidenceBatch:
    if not isinstance(batch_id, str) or not _BATCH_ID_PATTERN.fullmatch(batch_id):
        raise SettlementBatchError("Invalid batch_id")
    try:
        parsed_reference_date = date.fromisoformat(reference_date)
    except (TypeError, ValueError) as error:
        raise SettlementBatchError("Invalid reference_date") from error
    if parsed_reference_date.isoformat() != reference_date:
        raise SettlementBatchError("Invalid reference_date")
    if expected_source_digest is not None and (
        not isinstance(expected_source_digest, str)
        or not _DIGEST_PATTERN.fullmatch(expected_source_digest)
    ):
        raise SettlementBatchError("Invalid expected_source_digest")

    entries: list[PixMedEvidenceEntry] = []
    seen_digests: set[str] = set()
    histories: dict[str, list[PixMedEvidenceEntry]] = {}
    identities: dict[str, tuple[str, str, str, str, str | None]] = {}
    for line_number, line in enumerate(lines, start=1):
        if not isinstance(line, str):
            raise SettlementBatchError(f"Line {line_number}: input must contain text lines")
        if not line.strip():
            continue
        if len(line) > MAXIMUM_EVENT_LENGTH:
            raise SettlementBatchError(f"Line {line_number}: event line exceeds size limit")
        entry = _parse_pix_med_entry(line, line_number, reference_date)
        if entry.source_digest in seen_digests:
            continue
        if len(entries) >= MAXIMUM_BATCH_SIZE:
            raise SettlementBatchError("Batch exceeds the 50000 event limit")
        event = entry.event
        payload = event["payload"]
        identity = (
            payload["transactionId"],
            event["recipientId"],
            payload["amount"],
            payload["reason"],
            payload["protocol"],
        )
        if entry.refund_id in identities and identities[entry.refund_id] != identity:
            raise SettlementBatchError("PIX MED history changes refund identity")
        history = histories.setdefault(entry.refund_id, [])
        if any(previous.status_sequence == entry.status_sequence for previous in history):
            raise SettlementBatchError("PIX MED history conflicts at the same sequence")
        identities[entry.refund_id] = identity
        history.append(entry)
        entries.append(entry)
        seen_digests.add(entry.source_digest)
    if not entries:
        raise SettlementBatchError("Batch must contain at least one PIX MED event")

    for history in histories.values():
        history.sort(key=lambda entry: entry.status_sequence)
        previous_status = None
        for entry in history:
            if (
                previous_status is not None
                and entry.status not in _PIX_MED_TRANSITIONS[previous_status]
            ):
                raise SettlementBatchError("PIX MED status history is not monotonic")
            previous_status = entry.status
    ordered_entries = tuple(sorted(
        entries,
        key=lambda entry: (entry.refund_id, entry.status_sequence),
    ))
    source_digest = hashlib.sha256(
        "\n".join(entry.source_digest for entry in ordered_entries).encode("utf-8")
    ).hexdigest()
    if expected_source_digest is not None and not hmac.compare_digest(
        expected_source_digest, source_digest
    ):
        raise SettlementBatchError("Batch sourceDigest mismatch")
    content = "".join(
        json.dumps(entry.event, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
        + "\n"
        for entry in ordered_entries
    ).encode("utf-8")
    object_sha256 = hashlib.sha256(content).hexdigest()
    object_key = f"settlements/pix-med/reference_date={reference_date}/batch={batch_id}/"
    object_key += f"{object_sha256}.jsonl"
    return PixMedEvidenceBatch(
        batch_id=batch_id,
        reference_date=reference_date,
        events=ordered_entries,
        refund_count=len(histories),
        source_digest=source_digest,
        object_sha256=object_sha256,
        object_key=object_key,
        content=content,
    )


def prepare_settlement_batch(
    lines: Iterable[str],
    batch_id: str,
    reference_date: str,
    expected_source_digest: str | None = None,
) -> SettlementBatch:
    if not isinstance(batch_id, str) or not _BATCH_ID_PATTERN.fullmatch(batch_id):
        raise SettlementBatchError("Invalid batch_id")
    try:
        parsed_reference_date = date.fromisoformat(reference_date)
    except (TypeError, ValueError) as error:
        raise SettlementBatchError("Invalid reference_date") from error
    if parsed_reference_date.isoformat() != reference_date:
        raise SettlementBatchError("Invalid reference_date")
    if expected_source_digest is not None:
        if not isinstance(expected_source_digest, str) or not _DIGEST_PATTERN.fullmatch(
            expected_source_digest
        ):
            raise SettlementBatchError("Invalid expected_source_digest")

    transactions: list[SettlementEntry] = []
    seen_transaction_ids: set[str] = set()
    for line_number, line in enumerate(lines, start=1):
        if not isinstance(line, str):
            raise SettlementBatchError(f"Line {line_number}: input must contain text lines")
        if not line.strip():
            continue
        if len(line) > MAXIMUM_EVENT_LENGTH:
            raise SettlementBatchError(f"Line {line_number}: event line exceeds size limit")
        if len(transactions) >= MAXIMUM_BATCH_SIZE:
            raise SettlementBatchError("Batch exceeds the 50000 transaction limit")
        entry = _parse_entry(line, line_number, reference_date)
        if entry.transaction_id in seen_transaction_ids:
            raise SettlementBatchError(f"Line {line_number}: duplicate transaction_id")
        seen_transaction_ids.add(entry.transaction_id)
        transactions.append(entry)
    if not transactions:
        raise SettlementBatchError("Batch must contain at least one settlement")

    ordered_transactions = tuple(
        sorted(transactions, key=lambda entry: int(entry.transaction_id))
    )
    batch_rails = {entry.rail for entry in ordered_transactions}
    if "CARD" in batch_rails and len(batch_rails) > 1:
        raise SettlementBatchError(
            "CARD settlements must be isolated for retention handling"
        )
    canonical_batch = "\n".join(
        entry.canonical_value() for entry in ordered_transactions
    )
    source_digest = hashlib.sha256(canonical_batch.encode("utf-8")).hexdigest()
    if expected_source_digest is not None and not hmac.compare_digest(
        expected_source_digest, source_digest
    ):
        raise SettlementBatchError("Batch sourceDigest mismatch")

    rails: dict[str, tuple[int, Decimal]] = {}
    for entry in ordered_transactions:
        count, volume = rails.get(entry.rail, (0, Decimal("0.00")))
        rails[entry.rail] = (count + 1, volume + entry.amount)
    summaries = tuple(
        RailSummary(
            rail=rail,
            transaction_count=count,
            settled_volume=f"{volume:.2f}",
        )
        for rail, (count, volume) in sorted(rails.items())
    )
    settled_volume = f"{sum((entry.amount for entry in ordered_transactions), Decimal('0.00')):.2f}"
    content = b"".join(
        (
            json.dumps(
                entry.as_event(),
                ensure_ascii=False,
                separators=(",", ":"),
                sort_keys=True,
            )
            + "\n"
        ).encode("utf-8")
        for entry in ordered_transactions
    )
    object_sha256 = hashlib.sha256(content).hexdigest()
    retention_prefix = "settlements/card/" if batch_rails == {"CARD"} else "settlements/"
    object_key = (
        f"{retention_prefix}reference_date={reference_date}/batch={batch_id}/"
        f"{object_sha256}.jsonl"
    )
    return SettlementBatch(
        batch_id=batch_id,
        reference_date=reference_date,
        transactions=ordered_transactions,
        rails=summaries,
        settled_volume=settled_volume,
        source_digest=source_digest,
        object_sha256=object_sha256,
        object_key=object_key,
        content=content,
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--batch-id", required=True)
    parser.add_argument("--reference-date", required=True)
    parser.add_argument("--expected-source-digest")
    parser.add_argument(
        "--event-family",
        choices=("settlement", "pix-med"),
        default="settlement",
    )
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("source", type=Path)
    arguments = parser.parse_args(argv)
    try:
        with arguments.source.open(encoding="utf-8") as source:
            if arguments.event_family == "pix-med":
                batch = prepare_pix_med_evidence_batch(
                    source,
                    batch_id=arguments.batch_id,
                    reference_date=arguments.reference_date,
                    expected_source_digest=arguments.expected_source_digest,
                )
            else:
                batch = prepare_settlement_batch(
                    source,
                    batch_id=arguments.batch_id,
                    reference_date=arguments.reference_date,
                    expected_source_digest=arguments.expected_source_digest,
                )
        object_path = arguments.output_dir.joinpath(*batch.object_key.split("/"))
        manifest_path = object_path.with_name(object_path.name + ".manifest.json")
        object_path.parent.mkdir(parents=True, exist_ok=True)
        object_path.write_bytes(batch.content)
        manifest_path.write_text(
            json.dumps(batch.manifest(), ensure_ascii=False, sort_keys=True) + "\n",
            encoding="utf-8",
        )
    except (OSError, SettlementBatchError) as error:
        parser.error(str(error))
    print(
        json.dumps(
            {
                "objectPath": str(object_path),
                "manifestPath": str(manifest_path),
                "manifest": batch.manifest(),
            },
            ensure_ascii=False,
            sort_keys=True,
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
