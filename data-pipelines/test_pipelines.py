import hashlib
import json
import unittest
from datetime import date, datetime, timezone
from decimal import Decimal

from bacen_regulatory_etl import BacenRegulatoryETL


class BacenRegulatoryEtlTest(unittest.TestCase):
    def test_consumes_java_settlement_batch_contract(self):
        transactions = [
            {
                "transaction_id": "2",
                "rail": "TED",
                "amount": "60.00",
                "settled_at": "2026-12-04T11:00",
            },
            {
                "transaction_id": "1",
                "rail": "PIX",
                "amount": "40.00",
                "settled_at": "2026-12-04T10:00",
            },
        ]
        canonical = "\n".join(
            f"{item['transaction_id']}|{item['rail']}|{item['amount']}|"
            f"{item['settled_at']}"
            for item in sorted(transactions, key=lambda row: int(row["transaction_id"]))
        )
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-SETTLE-20261204",
            "reference_date": "2026-12-04",
            "transactionCount": 2,
            "settledVolume": "100.00",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
            "rails": [
                {"rail": "PIX", "transactionCount": 1, "settledVolume": "40.00"},
                {"rail": "TED", "transactionCount": 1, "settledVolume": "60.00"},
            ],
            "transactions": transactions,
        }

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [json.dumps(event)],
            datetime(2026, 12, 5, 0, 0, tzinfo=timezone.utc),
        )

        self.assertEqual(2, report.total_count)
        self.assertEqual(2, report.settled_count)
        self.assertEqual(Decimal("100.00"), report.settled_volume)
        self.assertEqual(["PIX", "TED"], [item.rail for item in report.rails])

    def test_rejects_tampered_java_settlement_event(self):
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_V1",
            "transaction_id": "1",
            "rail": "PIX",
            "amount": "100.00",
            "settled_at": "2026-12-04T10:00",
            "reference_date": "2026-12-04",
            "sourceDigest": hashlib.sha256(
                b"1|PIX|100.00|2026-12-04T10:00"
            ).hexdigest(),
        }
        event["amount"] = "99.00"

        with self.assertRaisesRegex(ValueError, "source digest validation"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [event],
            )

    def test_rejects_java_settlement_batch_above_producer_limit(self):
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-OVERSIZED-20261204",
            "reference_date": "2026-12-04",
            "transactions": [None] * 50001,
        }

        with self.assertRaisesRegex(ValueError, "maximum transaction count"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [event],
            )

    def test_processes_java_settlement_batch_at_producer_limit(self):
        transaction_count = 50000
        settled_at = "2026-12-04T10:00"
        transactions = [
            {
                "transaction_id": str(index),
                "rail": "BOLETO",
                "amount": "0.01",
                "settled_at": settled_at,
            }
            for index in range(1, transaction_count + 1)
        ]
        canonical = "\n".join(
            f"{item['transaction_id']}|{item['rail']}|{item['amount']}|"
            f"{item['settled_at']}"
            for item in transactions
        )
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-BOLETO-20261204",
            "reference_date": "2026-12-04",
            "transactionCount": transaction_count,
            "settledVolume": "500.00",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
            "rails": [
                {
                    "rail": "BOLETO",
                    "transactionCount": transaction_count,
                    "settledVolume": "500.00",
                }
            ],
            "transactions": transactions,
        }

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [event],
        )

        self.assertEqual(transaction_count, report.total_count)
        self.assertEqual(transaction_count, report.settled_count)
        self.assertEqual(Decimal("500.00"), report.settled_volume)

    def test_builds_daily_regulatory_report_and_rail_aggregates(self):
        source_rows = [
            {
                "transaction_id": "PIX-1001",
                "occurred_at": "2026-12-04T10:15:00-03:00",
                "rail": "pix",
                "amount": "125.50",
                "status": "settled",
            },
            {
                "transaction_id": "PIX-1002",
                "occurred_at": datetime(2026, 12, 4, 14, 0, tzinfo=timezone.utc),
                "rail": "PIX",
                "amount": Decimal("74.50"),
                "status": "SETTLED",
            },
            {
                "transaction_id": "TED-1003",
                "occurred_at": "2026-12-04T12:30:00Z",
                "rail": "TED",
                "amount": "300.00",
                "status": "REVERSED",
            },
        ]

        report = BacenRegulatoryETL().build_report(
            "12345678",
            date(2026, 12, 4),
            source_rows,
            datetime(2026, 12, 5, 0, 0, tzinfo=timezone.utc),
        )

        self.assertEqual(3, report.total_count)
        self.assertEqual(2, report.settled_count)
        self.assertEqual(Decimal("200.00"), report.settled_volume)
        self.assertEqual(Decimal("300.00"), report.reversed_volume)
        self.assertEqual(["PIX", "TED"], [item.rail for item in report.rails])
        payload = json.loads(report.to_json())
        self.assertEqual("12345678", payload["institutionCode"])
        self.assertEqual("200.00", payload["settledVolume"])
        report_digest = payload.pop("reportDigest")
        self.assertEqual(
            hashlib.sha256(
                json.dumps(
                    payload,
                    ensure_ascii=False,
                    sort_keys=True,
                    separators=(",", ":"),
                    allow_nan=False,
                ).encode("utf-8")
            ).hexdigest(),
            report_digest,
        )
        self.assertIn("source_digest", report.to_csv())
        self.assertIn("report_digest", report.to_csv())
        self.assertEqual(64, len(report.source_digest))


if __name__ == "__main__":
    unittest.main()
