import unittest
from datetime import date
from decimal import Decimal

from batch_reconciler import BatchReconciler
from divergence_analyzer import DivergenceAnalyzer
from regulatory_reconciler import BacenReportReconciler


class ReconciliationWorkflowTest(unittest.TestCase):
    def _regulatory_report(self, transaction_count, settled_count, settled_volume):
        return {
            "schemaVersion": "1.0",
            "institutionCode": "12345678",
            "referenceDate": "2026-12-04",
            "generatedAt": "2026-12-05T00:00:00+00:00",
            "transactionCount": transaction_count,
            "settledCount": settled_count,
            "settledVolume": settled_volume,
            "reversedVolume": "0.00",
            "sourceDigest": "a" * 64,
            "rails": [
                {
                    "rail": "PIX",
                    "transactionCount": transaction_count,
                    "settledCount": settled_count,
                    "settledVolume": settled_volume,
                    "reversedVolume": "0.00",
                }
            ],
        }

    def test_reconciles_bacen_etl_contract_against_settled_transactions(self):
        report = self._regulatory_report(2, 2, "200.00")
        transactions = [
            {"transaction_id": "PIX-001", "rail": "pix", "amount": "125.50"},
            {"transaction_id": "PIX-002", "rail": "PIX", "amount": "74.50"},
        ]

        result = BacenReportReconciler().reconcile(report, transactions)

        self.assertTrue(result.is_reconciled)
        self.assertEqual(date(2026, 12, 4), result.reference_date)
        self.assertEqual(2, result.observed_count)
        self.assertEqual(Decimal("200.00"), result.observed_volume)
        self.assertEqual("a" * 64, result.source_digest)

    def test_reports_count_and_volume_divergences_per_rail(self):
        report = self._regulatory_report(2, 2, "200.00")
        transactions = [
            {"transaction_id": "PIX-001", "rail": "PIX", "amount": "150.00"},
        ]

        result = BacenReportReconciler().reconcile(report, transactions)

        self.assertFalse(result.is_reconciled)
        self.assertEqual(
            ["SETTLEMENT_COUNT_MISMATCH", "SETTLEMENT_VOLUME_MISMATCH"],
            [finding.code for finding in result.findings],
        )
        self.assertEqual(Decimal("50.00"), result.findings[-1].variance)

    def test_rejects_duplicate_settled_transaction_reference(self):
        report = self._regulatory_report(2, 2, "200.00")
        transactions = [
            {"transaction_id": "PIX-001", "rail": "PIX", "amount": "100.00"},
            {"transaction_id": "PIX-001", "rail": "PIX", "amount": "100.00"},
        ]

        with self.assertRaisesRegex(ValueError, "duplicate settled transaction_id"):
            BacenReportReconciler().reconcile(report, transactions)

    def test_reconciles_high_volume_settlement_batch(self):
        transaction_count = 10000
        report = self._regulatory_report(transaction_count, transaction_count, "100.00")
        transactions = [
            {
                "transaction_id": f"PIX-{index:05d}",
                "rail": "PIX",
                "amount": "0.01",
            }
            for index in range(transaction_count)
        ]

        result = BacenReportReconciler().reconcile(report, transactions)

        self.assertTrue(result.is_reconciled)
        self.assertEqual(transaction_count, result.observed_count)
        self.assertEqual(Decimal("100.00"), result.observed_volume)

    def test_reconciles_pix_and_ted_batch_without_divergences(self):
        reconciler = BatchReconciler()
        ledger = [
            {"transaction_id": "PIX-001", "rail": "pix", "amount": "125.50"},
            {"transaction_id": "TED-002", "rail": "TED", "amount": Decimal("800.00")},
        ]
        bank_statement = [
            {"transaction_id": "TED-002", "rail": "ted", "amount": "800.00"},
            {"transaction_id": "PIX-001", "rail": "PIX", "amount": Decimal("125.50")},
        ]

        report = reconciler.reconcile("NIGHT-2026-12-04", ledger, bank_statement)

        self.assertTrue(report.is_reconciled)
        self.assertEqual(2, report.matched_count)
        self.assertEqual(Decimal("925.50"), report.matched_total)
        self.assertEqual((), DivergenceAnalyzer().analyze(report))

    def test_detects_and_alerts_for_amount_divergence(self):
        report = BatchReconciler().reconcile(
            "NIGHT-2026-12-04",
            [{"transaction_id": "PIX-003", "rail": "PIX", "amount": "250.00"}],
            [{"transaction_id": "PIX-003", "rail": "PIX", "amount": "275.00"}],
        )

        alerts = DivergenceAnalyzer().analyze(report)

        self.assertEqual(1, len(alerts))
        self.assertEqual("AMOUNT_MISMATCH", alerts[0].code)
        self.assertEqual("MEDIUM", alerts[0].severity)
        self.assertEqual(Decimal("-25.00"), alerts[0].variance)
        self.assertEqual("NIGHT-2026-12-04:PIX-003:AMOUNT_MISMATCH", alerts[0].alert_id)


if __name__ == "__main__":
    unittest.main()
