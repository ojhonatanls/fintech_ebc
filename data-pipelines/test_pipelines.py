import json
import unittest
from datetime import date, datetime, timezone
from decimal import Decimal

from bacen_regulatory_etl import BacenRegulatoryETL


class BacenRegulatoryEtlTest(unittest.TestCase):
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
        self.assertIn("source_digest", report.to_csv())
        self.assertEqual(64, len(report.source_digest))


if __name__ == "__main__":
    unittest.main()
