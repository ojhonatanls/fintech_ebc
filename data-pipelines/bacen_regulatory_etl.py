from collections import defaultdict
from dataclasses import dataclass
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
import csv
import hashlib
import hmac
import io
import json
import re
from typing import Iterable, Mapping


_CENT = Decimal("0.01")
_SUPPORTED_RAILS = frozenset({"PIX", "TED", "BOLETO"})
_MAXIMUM_SETTLEMENT_BATCH_SIZE = 50_000
_DIGEST_PATTERN = re.compile(r"[0-9a-f]{64}\Z")
_TRANSACTION_ID_PATTERN = re.compile(r"[1-9][0-9]{0,18}\Z")
_BATCH_ID_PATTERN = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]{0,63}\Z")


@dataclass(frozen=True)
class RegulatoryRecord:
    transaction_id: str
    occurred_at: datetime
    rail: str
    amount: Decimal
    status: str


@dataclass(frozen=True)
class RailAggregate:
    rail: str
    transaction_count: int
    settled_count: int
    settled_volume: Decimal
    reversed_volume: Decimal


@dataclass(frozen=True)
class BacenReport:
    institution_code: str
    reference_date: date
    generated_at: datetime
    total_count: int
    settled_count: int
    settled_volume: Decimal
    reversed_volume: Decimal
    rails: tuple[RailAggregate, ...]
    source_digest: str

    def as_dict(self) -> dict[str, object]:
        payload = {
            "schemaVersion": "1.0",
            "institutionCode": self.institution_code,
            "referenceDate": self.reference_date.isoformat(),
            "generatedAt": self.generated_at.astimezone(timezone.utc).isoformat(),
            "transactionCount": self.total_count,
            "settledCount": self.settled_count,
            "settledVolume": format(self.settled_volume, ".2f"),
            "reversedVolume": format(self.reversed_volume, ".2f"),
            "sourceDigest": self.source_digest,
            "rails": [
                {
                    "rail": aggregate.rail,
                    "transactionCount": aggregate.transaction_count,
                    "settledCount": aggregate.settled_count,
                    "settledVolume": format(aggregate.settled_volume, ".2f"),
                    "reversedVolume": format(aggregate.reversed_volume, ".2f"),
                }
                for aggregate in self.rails
            ],
        }
        payload["reportDigest"] = hashlib.sha256(
            json.dumps(
                payload,
                ensure_ascii=False,
                sort_keys=True,
                separators=(",", ":"),
                allow_nan=False,
            ).encode("utf-8")
        ).hexdigest()
        return payload

    def to_json(self) -> str:
        return json.dumps(self.as_dict(), ensure_ascii=False, sort_keys=True, separators=(",", ":"))

    def to_csv(self) -> str:
        output = io.StringIO(newline="")
        writer = csv.writer(output, lineterminator="\n")
        report_digest = self.as_dict()["reportDigest"]
        writer.writerow((
            "institution_code",
            "reference_date",
            "rail",
            "transaction_count",
            "settled_count",
            "settled_volume",
            "reversed_volume",
            "source_digest",
            "report_digest",
        ))
        for rail in self.rails:
            writer.writerow((
                self.institution_code,
                self.reference_date.isoformat(),
                rail.rail,
                rail.transaction_count,
                rail.settled_count,
                format(rail.settled_volume, ".2f"),
                format(rail.reversed_volume, ".2f"),
                self.source_digest,
                report_digest,
            ))
        return output.getvalue()


class BacenRegulatoryETL:
    def build_report_from_settlement_events(
        self,
        institution_code: str,
        reference_date: date,
        settlement_events: Iterable[Mapping[str, object] | str],
        generated_at: datetime | None = None,
    ) -> BacenReport:
        if not isinstance(reference_date, date) or isinstance(reference_date, datetime):
            raise ValueError("reference_date must be a calendar date")
        if settlement_events is None:
            raise ValueError("settlement_events are required")

        source_rows = []
        for row_number, raw_event in enumerate(settlement_events, start=1):
            event = self._event_mapping(raw_event, row_number)
            self._validate_event_envelope(event, reference_date, row_number)
            event_type = event.get("eventType")
            if event_type == "LEDGER_SETTLEMENT_V1":
                source_rows.append(self._decode_settlement_event(
                    event, reference_date, row_number
                ))
            elif event_type == "LEDGER_SETTLEMENT_BATCH_V1":
                source_rows.extend(
                    self._decode_settlement_batch(
                        event, reference_date, row_number
                    )
                )
            else:
                raise ValueError(
                    f"settlement event {row_number} has an unsupported event type"
                )

        return self.build_report(
            institution_code,
            reference_date,
            source_rows,
            generated_at,
        )

    def build_report(
        self,
        institution_code: str,
        reference_date: date,
        source_rows: Iterable[Mapping[str, object]],
        generated_at: datetime | None = None,
    ) -> BacenReport:
        institution = self._required_text(institution_code, "institution_code")
        if not institution.isdigit() or len(institution) != 8:
            raise ValueError("institution_code must contain eight digits")
        if not isinstance(reference_date, date) or isinstance(reference_date, datetime):
            raise ValueError("reference_date must be a calendar date")
        generated = generated_at or datetime.now(timezone.utc)
        if not isinstance(generated, datetime) or generated.tzinfo is None:
            raise ValueError("generated_at must be timezone-aware")

        records, source_digest = self._extract(source_rows, reference_date)
        aggregates = self._aggregate(records)
        settled_count = sum(item.settled_count for item in aggregates)
        settled_volume = sum((item.settled_volume for item in aggregates), Decimal("0.00"))
        reversed_volume = sum((item.reversed_volume for item in aggregates), Decimal("0.00"))
        return BacenReport(
            institution,
            reference_date,
            generated.astimezone(timezone.utc),
            len(records),
            settled_count,
            settled_volume,
            reversed_volume,
            aggregates,
            source_digest,
        )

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
        reference_date: date,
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
        if event.get("reference_date") != reference_date.isoformat():
            raise ValueError(
                f"settlement event {row_number} has a different reference date"
            )

    def _decode_settlement_event(
        self,
        event: Mapping[str, object],
        reference_date: date,
        row_number: int,
    ) -> dict[str, object]:
        transaction, canonical = self._normalize_settlement_transaction(
            event, reference_date, row_number
        )
        self._verify_settlement_digest(
            event.get("sourceDigest"),
            canonical,
            f"settlement event {row_number}",
        )
        return transaction

    def _decode_settlement_batch(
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
        if len(raw_transactions) > _MAXIMUM_SETTLEMENT_BATCH_SIZE:
            raise ValueError(
                f"settlement batch {row_number} exceeds the maximum transaction count"
            )

        transactions = []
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
            transaction, canonical = self._normalize_settlement_transaction(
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
            transactions.append(transaction)
            canonical_rows.append((int(transaction_id), canonical))

        canonical_batch = "\n".join(
            canonical for _, canonical in sorted(canonical_rows, key=lambda row: row[0])
        )
        self._verify_settlement_digest(
            event.get("sourceDigest"),
            canonical_batch,
            f"settlement batch {row_number}",
        )
        self._verify_settlement_batch_totals(event, transactions, row_number)
        return transactions

    def _normalize_settlement_transaction(
        self,
        event: Mapping[str, object],
        reference_date: date,
        row_number: int,
    ) -> tuple[dict[str, object], str]:
        transaction_id = event.get("transaction_id")
        if (
            not isinstance(transaction_id, str)
            or not _TRANSACTION_ID_PATTERN.fullmatch(transaction_id)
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
        amount = self._amount(raw_amount, row_number)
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
        if settled_at.tzinfo is not None:
            raise ValueError(
                f"settlement transaction {row_number} timestamp must not include a timezone"
            )
        if settled_at.date() != reference_date:
            raise ValueError(
                f"settlement transaction {row_number} is outside the reference date"
            )
        canonical = (
            f"{transaction_id}|{rail}|{raw_amount}|{settled_at_value}"
        )
        return {
            "transaction_id": transaction_id,
            "occurred_at": settled_at.replace(tzinfo=timezone.utc),
            "rail": rail,
            "amount": raw_amount,
            "status": "SETTLED",
        }, canonical

    def _verify_settlement_digest(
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

    def _verify_settlement_batch_totals(
        self,
        event: Mapping[str, object],
        transactions: list[dict[str, object]],
        row_number: int,
    ) -> None:
        transaction_count = event.get("transactionCount")
        if (
            isinstance(transaction_count, bool)
            or not isinstance(transaction_count, int)
            or transaction_count != len(transactions)
        ):
            raise ValueError(
                f"settlement batch {row_number} count does not match its transactions"
            )
        settled_volume_value = event.get("settledVolume")
        if not isinstance(settled_volume_value, str):
            raise ValueError(
                f"settlement batch {row_number} has an invalid total volume"
            )
        settled_volume = self._amount(settled_volume_value, row_number)
        if format(settled_volume, ".2f") != settled_volume_value:
            raise ValueError(
                f"settlement batch {row_number} total volume is not canonical"
            )
        transaction_volume = sum(
            (Decimal(str(transaction["amount"])) for transaction in transactions),
            Decimal("0.00"),
        ).quantize(_CENT)
        if settled_volume != transaction_volume:
            raise ValueError(
                f"settlement batch {row_number} volume does not match its transactions"
            )

        expected_rails = defaultdict(lambda: [0, Decimal("0.00")])
        for transaction in transactions:
            rail = transaction["rail"]
            expected_rails[rail][0] += 1
            expected_rails[rail][1] += Decimal(str(transaction["amount"]))

        raw_rails = event.get("rails")
        if not isinstance(raw_rails, list):
            raise ValueError(f"settlement batch {row_number} rails must be a list")
        observed_rails = {}
        for rail_number, summary in enumerate(raw_rails, start=1):
            if not isinstance(summary, Mapping):
                raise ValueError(
                    f"settlement batch {row_number} rail {rail_number} must be a mapping"
                )
            rail = summary.get("rail")
            count = summary.get("transactionCount")
            volume_value = summary.get("settledVolume")
            if (
                not isinstance(rail, str)
                or rail not in _SUPPORTED_RAILS
                or rail in observed_rails
                or isinstance(count, bool)
                or not isinstance(count, int)
                or not isinstance(volume_value, str)
            ):
                raise ValueError(
                    f"settlement batch {row_number} has an invalid rail summary"
                )
            volume = self._amount(volume_value, row_number)
            if format(volume, ".2f") != volume_value:
                raise ValueError(
                    f"settlement batch {row_number} has a non-canonical rail volume"
                )
            observed_rails[rail] = (count, volume)

        expected_rail_totals = {
            rail: (values[0], values[1].quantize(_CENT))
            for rail, values in expected_rails.items()
        }
        if observed_rails != expected_rail_totals:
            raise ValueError(
                f"settlement batch {row_number} rail totals do not match its transactions"
            )

    def _extract(
        self, rows: Iterable[Mapping[str, object]], reference_date: date
    ) -> tuple[tuple[RegulatoryRecord, ...], str]:
        if rows is None:
            raise ValueError("source_rows are required")
        normalized = []
        seen_ids = set()
        digest = hashlib.sha256()
        for row_number, row in enumerate(rows, start=1):
            if not isinstance(row, Mapping):
                raise ValueError(f"source row {row_number} must be a mapping")
            transaction_id = self._required_text(row.get("transaction_id"), "transaction_id")
            if transaction_id in seen_ids:
                raise ValueError(f"duplicate transaction_id at source row {row_number}")
            seen_ids.add(transaction_id)
            occurred_at = self._parse_timestamp(row.get("occurred_at"), row_number)
            if occurred_at.date() != reference_date:
                raise ValueError(f"source row {row_number} is outside the reference date")
            rail = self._required_text(row.get("rail"), "rail").upper()
            if rail not in _SUPPORTED_RAILS:
                raise ValueError(f"source row {row_number} has an unsupported rail")
            amount = self._amount(row.get("amount"), row_number)
            status = self._required_text(row.get("status"), "status").upper()
            if status not in {"SETTLED", "REVERSED", "PENDING", "REJECTED"}:
                raise ValueError(f"source row {row_number} has an unsupported status")

            record = RegulatoryRecord(
                transaction_id, occurred_at, rail, amount, status
            )
            normalized.append(record)
            digest.update(json.dumps({
                "transaction_id": record.transaction_id,
                "occurred_at": record.occurred_at.isoformat(),
                "rail": record.rail,
                "amount": format(record.amount, ".2f"),
                "status": record.status,
            }, sort_keys=True, separators=(",", ":")).encode("utf-8"))
            digest.update(b"\n")
        return tuple(normalized), digest.hexdigest()

    def _aggregate(self, records: tuple[RegulatoryRecord, ...]) -> tuple[RailAggregate, ...]:
        totals = defaultdict(lambda: {
            "count": 0,
            "settled_count": 0,
            "settled_volume": Decimal("0.00"),
            "reversed_volume": Decimal("0.00"),
        })
        for record in records:
            rail = totals[record.rail]
            rail["count"] += 1
            if record.status == "SETTLED":
                rail["settled_count"] += 1
                rail["settled_volume"] += record.amount
            elif record.status == "REVERSED":
                rail["reversed_volume"] += record.amount
        return tuple(
            RailAggregate(
                rail,
                values["count"],
                values["settled_count"],
                values["settled_volume"].quantize(_CENT),
                values["reversed_volume"].quantize(_CENT),
            )
            for rail, values in sorted(totals.items())
        )

    def _amount(self, value: object, row_number: int) -> Decimal:
        try:
            amount = Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"source row {row_number} has an invalid amount") from None
        if not amount.is_finite() or amount <= 0 or amount.as_tuple().exponent < -2:
            raise ValueError(f"source row {row_number} has an invalid amount")
        return amount.quantize(_CENT, rounding=ROUND_HALF_UP)

    def _parse_timestamp(self, value: object, row_number: int) -> datetime:
        if isinstance(value, datetime):
            timestamp = value
        elif isinstance(value, str):
            try:
                timestamp = datetime.fromisoformat(value.replace("Z", "+00:00"))
            except ValueError:
                raise ValueError(f"source row {row_number} has an invalid timestamp") from None
        else:
            raise ValueError(f"source row {row_number} has an invalid timestamp")
        if timestamp.tzinfo is None:
            raise ValueError(f"source row {row_number} timestamp must include a timezone")
        return timestamp.astimezone(timezone.utc)

    def _required_text(self, value: object, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        return value.strip()
