import unittest
from decimal import Decimal

from batch_reconciler import BatchReconciler
from divergence_analyzer import DivergenceAnalyzer


class ReconciliationWorkflowTest(unittest.TestCase):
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
