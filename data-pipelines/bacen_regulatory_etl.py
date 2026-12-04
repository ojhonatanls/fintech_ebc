from collections import defaultdict
from dataclasses import dataclass
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
import csv
import hashlib
import io
import json
from typing import Iterable, Mapping


_CENT = Decimal("0.01")
_SUPPORTED_RAILS = frozenset({"PIX", "TED", "BOLETO"})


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
        return {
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

    def to_json(self) -> str:
        return json.dumps(self.as_dict(), ensure_ascii=False, sort_keys=True, separators=(",", ":"))

    def to_csv(self) -> str:
        output = io.StringIO(newline="")
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow((
            "institution_code",
            "reference_date",
            "rail",
            "transaction_count",
            "settled_count",
            "settled_volume",
            "reversed_volume",
            "source_digest",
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
            ))
        return output.getvalue()


class BacenRegulatoryETL:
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
