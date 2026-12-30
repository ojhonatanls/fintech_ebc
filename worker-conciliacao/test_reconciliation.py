# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import unittest
from datetime import date
from decimal import Decimal
import hashlib
import json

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

    def _seal_regulatory_report(self, report):
        report["reportDigest"] = hashlib.sha256(
            json.dumps(
                report,
                ensure_ascii=False,
                sort_keys=True,
                separators=(",", ":"),
                allow_nan=False,
            ).encode("utf-8")
        ).hexdigest()
        return report

    def _med_event(
        self,
        refund_id,
        status,
        processed_at,
        amount="0.01",
        protocol=None,
    ):
        payload = {
            "event": "PIX_MED_REFUND_STATUS",
            "transactionId": "PIX-ORIGINAL-1",
            "refundId": refund_id,
            "amount": amount,
            "status": status,
            "reason": "FRAUD",
            "protocol": protocol,
            "processedAt": processed_at,
            "legacyField": None,
        }
        event = {
            "schemaVersion": "1.0",
            "eventType": "PIX_MED_REFUND_STATUS_V1",
            "notificationId": f"pix-med-refund:{refund_id}",
            "recipientId": "12345678",
            "channels": ["PUSH", "SMS"],
            "priority": "HIGH",
            "payload": payload,
            "legacyEnvelopeField": {"source": "v1"},
        }
        canonical_fields = (
            event["schemaVersion"],
            event["eventType"],
            event["notificationId"],
            event["recipientId"],
            ",".join(event["channels"]),
            event["priority"],
            payload["event"],
            payload["transactionId"],
            payload["refundId"],
            payload["amount"],
            payload["status"],
            payload["reason"],
            "" if protocol is None else protocol,
            payload["processedAt"],
        )
        canonical = "".join(
            f"{len(value.encode('utf-8'))}:{value}\n"
            for value in canonical_fields
        )
        event["sourceDigest"] = hashlib.sha256(
            canonical.encode("utf-8")
        ).hexdigest()
        return event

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

    def test_rejects_modified_report_aggregates_with_stale_digest(self):
        report = self._seal_regulatory_report(
            self._regulatory_report(2, 2, "200.00")
        )
        transactions = [
            {"transaction_id": "PIX-001", "rail": "PIX", "amount": "100.00"},
            {"transaction_id": "PIX-002", "rail": "PIX", "amount": "100.00"},
        ]
        result = BacenReportReconciler().reconcile(report, transactions)
        self.assertTrue(result.is_reconciled)

        report["settledVolume"] = "199.99"

        with self.assertRaisesRegex(ValueError, "report digest validation"):
            BacenReportReconciler().reconcile(report, transactions)

    def test_consumes_java_ledger_outbox_event_and_validates_digest(self):
        report = self._regulatory_report(1, 1, "100.00")
        canonical = "1|PIX|100.00|2026-12-04T10:00"
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_V1",
            "transaction_id": "1",
            "rail": "PIX",
            "amount": "100.00",
            "settled_at": "2026-12-04T10:00",
            "reference_date": "2026-12-04",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
        }

        result = BacenReportReconciler().reconcile_events(
            report,
            [json.dumps(event)],
        )

        self.assertTrue(result.is_reconciled)
        self.assertEqual(1, result.observed_count)
        self.assertEqual(Decimal("100.00"), result.observed_volume)

        event["amount"] = "99.00"
        with self.assertRaisesRegex(ValueError, "digest validation"):
            BacenReportReconciler().reconcile_events(report, [event])

    def test_reconciles_card_settlement_with_risk_provenance(self):
        report = self._regulatory_report(1, 1, "0.01")
        report["rails"] = [
            {
                "rail": "CARD",
                "transactionCount": 1,
                "settledCount": 1,
                "settledVolume": "0.01",
                "reversedVolume": "0.00",
            }
        ]
        risk_digest = "a" * 64
        canonical = f"1|CARD|0.01|2026-12-04T10:00|{risk_digest}"
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_V1",
            "transaction_id": "1",
            "rail": "CARD",
            "amount": "0.01",
            "settled_at": "2026-12-04T10:00",
            "reference_date": "2026-12-04",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
            "riskAssessmentDigest": risk_digest,
        }

        result = BacenReportReconciler().reconcile_events(report, [event])

        self.assertTrue(result.is_reconciled)
        self.assertEqual(Decimal("0.01"), result.observed_volume)
        event["riskAssessmentDigest"] = "b" * 64
        with self.assertRaisesRegex(ValueError, "source digest validation"):
            BacenReportReconciler().reconcile_events(report, [event])

    def test_replays_legacy_one_cent_card_settlement_without_provenance(self):
        report = self._regulatory_report(1, 1, "0.01")
        report["rails"] = [
            {
                "rail": "CARD",
                "transactionCount": 1,
                "settledCount": 1,
                "settledVolume": "0.01",
                "reversedVolume": "0.00",
            }
        ]
        canonical = "7|CARD|0.01|2026-12-04T10:00"
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_V1",
            "transaction_id": "7",
            "rail": "CARD",
            "amount": "0.01",
            "settled_at": "2026-12-04T10:00",
            "reference_date": "2026-12-04",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
            "legacyField": None,
        }

        result = BacenReportReconciler().reconcile_events(report, [event])

        self.assertTrue(result.is_reconciled)
        self.assertEqual(1, result.observed_count)
        self.assertEqual(Decimal("0.01"), result.observed_volume)

    def test_rejects_duplicate_card_settlement_replay_in_one_batch(self):
        report = self._regulatory_report(1, 1, "0.01")
        report["rails"] = [
            {
                "rail": "CARD",
                "transactionCount": 1,
                "settledCount": 1,
                "settledVolume": "0.01",
                "reversedVolume": "0.00",
            }
        ]
        canonical = "8|CARD|0.01|2026-12-04T10:00"
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_V1",
            "transaction_id": "8",
            "rail": "CARD",
            "amount": "0.01",
            "settled_at": "2026-12-04T10:00",
            "reference_date": "2026-12-04",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
        }

        with self.assertRaisesRegex(ValueError, "duplicate"):
            BacenReportReconciler().reconcile_events(report, [event, event.copy()])

    def test_consumes_java_settlement_batch_and_checks_rail_totals(self):
        report = self._regulatory_report(2, 2, "100.00")
        report["rails"] = [
            {
                "rail": "PIX",
                "transactionCount": 1,
                "settledCount": 1,
                "settledVolume": "40.00",
                "reversedVolume": "0.00",
            },
            {
                "rail": "TED",
                "transactionCount": 1,
                "settledCount": 1,
                "settledVolume": "60.00",
                "reversedVolume": "0.00",
            },
        ]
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

        result = BacenReportReconciler().reconcile_events(report, [event])

        self.assertTrue(result.is_reconciled)
        self.assertEqual(2, result.observed_count)
        self.assertEqual(Decimal("100.00"), result.observed_volume)

        event["rails"][1]["settledVolume"] = "59.99"
        with self.assertRaisesRegex(ValueError, "rail totals"):
            BacenReportReconciler().reconcile_events(report, [event])

    def test_reconciles_med_refund_replay_out_of_order_and_brazilian_day_boundary(self):
        report = self._regulatory_report(0, 0, "0.00")
        report["reversedCount"] = 1
        report["reversedVolume"] = "0.01"
        report["rails"][0]["reversedCount"] = 1
        report["rails"][0]["reversedVolume"] = "0.01"
        accepted = self._med_event(
            "MED-REFUND-1",
            "ACCEPTED",
            "2026-12-05T00:50:00Z",
        )
        processing = self._med_event(
            "MED-REFUND-1",
            "PROCESSING",
            "2026-12-05T00:55:00Z",
        )
        completed = self._med_event(
            "MED-REFUND-1",
            "COMPLETED",
            "2026-12-05T01:00:00Z",
            protocol=None,
        )

        result = BacenReportReconciler().reconcile_events(
            report,
            [completed, accepted, processing, completed],
        )

        self.assertTrue(result.is_reconciled)
        self.assertEqual(1, result.expected_refund_count)
        self.assertEqual(1, result.observed_refund_count)
        self.assertEqual(Decimal("0.01"), result.observed_refund_volume)

    def test_legacy_report_without_refund_count_keeps_count_unknown(self):
        report = self._regulatory_report(0, 0, "0.00")
        report["reversedVolume"] = "0.01"
        report["rails"][0]["reversedVolume"] = "0.01"
        event = self._med_event(
            "MED-LEGACY-2",
            "COMPLETED",
            "2026-12-04T10:00:00-03:00",
        )

        result = BacenReportReconciler().reconcile_events(report, [event])

        self.assertTrue(result.is_reconciled)
        self.assertIsNone(result.expected_refund_count)
        self.assertEqual(1, result.observed_refund_count)
        self.assertEqual(Decimal("0.01"), result.expected_refund_volume)

    def test_reports_one_cent_med_refund_divergence(self):
        report = self._regulatory_report(0, 0, "0.00")
        report["reversedCount"] = 1
        report["reversedVolume"] = "0.02"
        report["rails"][0]["reversedCount"] = 1
        report["rails"][0]["reversedVolume"] = "0.02"
        event = self._med_event(
            "MED-DIVERGENT-3",
            "COMPLETED",
            "2026-12-04T10:00:00-03:00",
        )

        result = BacenReportReconciler().reconcile_events(report, [event])

        self.assertFalse(result.is_reconciled)
        self.assertEqual(
            ["PIX_MED_REFUND_VOLUME_MISMATCH"],
            [finding.code for finding in result.findings],
        )
        self.assertEqual(Decimal("0.01"), result.findings[0].variance)

    def test_submits_reconciled_med_totals_and_forwards_the_response_to_risk(self):
        report = self._regulatory_report(0, 0, "0.00")
        report["reversedCount"] = 1
        report["reversedVolume"] = "0.01"
        report["rails"][0]["reversedCount"] = 1
        report["rails"][0]["reversedVolume"] = "0.01"
        event = self._med_event(
            "MED-WORKFLOW-4",
            "COMPLETED",
            "2026-12-04T10:00:00-03:00",
        )
        submitted = {}
        queued = []
        response = {
            "submissionId": "319d0d39-339c-4f94-9f06-c8f25d489f15",
            "status": "RECONCILED",
            "reconciled": True,
            "sourceDigest": "a" * 64,
        }

        class LedgerClient:
            def submit_pix_med_refund_reconciliation(
                self,
                reference_date,
                submission_id,
                expected_count,
                observed_count,
                expected_volume,
                observed_volume,
                source_digest,
            ):
                submitted.update(locals())
                return response

        class ReviewQueue:
            def enqueue_pix_med_reconciliation(self, reconciliation):
                queued.append(reconciliation)

        result = BacenReportReconciler().reconcile_and_submit_pix_med(
            report,
            [event],
            response["submissionId"],
            LedgerClient(),
            ReviewQueue(),
        )

        self.assertEqual(response, result)
        self.assertEqual(date(2026, 12, 4).isoformat(), submitted["reference_date"])
        self.assertEqual(1, submitted["expected_count"])
        self.assertEqual(1, submitted["observed_count"])
        self.assertEqual(Decimal("0.01"), submitted["expected_volume"])
        self.assertEqual(Decimal("0.01"), submitted["observed_volume"])
        self.assertEqual([response], queued)

    def test_does_not_forward_pix_med_response_from_another_submission(self):
        report = self._regulatory_report(0, 0, "0.00")
        submission_id = "319d0d39-339c-4f94-9f06-c8f25d489f15"
        queued = []

        class LedgerClient:
            def submit_pix_med_refund_reconciliation(self, *args):
                return {
                    "submissionId": "419d0d39-339c-4f94-9f06-c8f25d489f15",
                    "sourceDigest": "a" * 64,
                }

        class ReviewQueue:
            def enqueue_pix_med_reconciliation(self, reconciliation):
                queued.append(reconciliation)

        with self.assertRaisesRegex(ValueError, "another PIX MED submission"):
            BacenReportReconciler().reconcile_and_submit_pix_med(
                report,
                [],
                submission_id,
                LedgerClient(),
                ReviewQueue(),
            )

        self.assertEqual([], queued)

    def test_matches_canonical_response_for_uppercase_submission_uuid(self):
        report = self._regulatory_report(0, 0, "0.00")
        response = {
            "submissionId": "319d0d39-339c-4f94-9f06-c8f25d489f15",
            "sourceDigest": "a" * 64,
            "status": "RECONCILED",
            "reconciled": True,
        }
        queued = []

        class LedgerClient:
            def submit_pix_med_refund_reconciliation(self, *args):
                return response

        class ReviewQueue:
            def enqueue_pix_med_reconciliation(self, reconciliation):
                queued.append(reconciliation)

        result = BacenReportReconciler().reconcile_and_submit_pix_med(
            report,
            [],
            response["submissionId"].upper(),
            LedgerClient(),
            ReviewQueue(),
        )

        self.assertEqual(response, result)
        self.assertEqual([response], queued)

    def test_does_not_forward_pix_med_response_for_another_source_digest(self):
        report = self._regulatory_report(0, 0, "0.00")
        queued = []

        class LedgerClient:
            def submit_pix_med_refund_reconciliation(self, *args):
                return {
                    "submissionId": "319d0d39-339c-4f94-9f06-c8f25d489f15",
                    "sourceDigest": "b" * 64,
                }

        class ReviewQueue:
            def enqueue_pix_med_reconciliation(self, reconciliation):
                queued.append(reconciliation)

        with self.assertRaisesRegex(ValueError, "different PIX MED source digest"):
            BacenReportReconciler().reconcile_and_submit_pix_med(
                report,
                [],
                "319d0d39-339c-4f94-9f06-c8f25d489f15",
                LedgerClient(),
                ReviewQueue(),
            )

        self.assertEqual([], queued)

    def test_submits_count_only_med_divergence_at_equal_one_cent_volume(self):
        report = self._regulatory_report(0, 0, "0.00")
        report["reversedCount"] = 2
        report["reversedVolume"] = "0.01"
        report["rails"][0]["reversedCount"] = 2
        report["rails"][0]["reversedVolume"] = "0.01"
        event = self._med_event(
            "MED-COUNT-ONLY-5",
            "COMPLETED",
            "2026-12-04T10:00:00-03:00",
            amount="0.01",
        )
        response = {
            "reconciliationId": "88396266-ec83-41e2-9952-27410e0f3006",
            "submissionId": "319d0d39-339c-4f94-9f06-c8f25d489f15",
            "expectedCount": 2,
            "observedCount": 1,
            "expectedVolume": Decimal("0.01"),
            "observedVolume": Decimal("0.01"),
            "netVariance": Decimal("0.00"),
            "sourceDigest": "a" * 64,
            "inputDigest": "b" * 64,
            "status": "DIVERGENT",
            "reconciled": False,
            "legacyField": None,
        }
        submitted = []
        queued = []

        class LedgerClient:
            def submit_pix_med_refund_reconciliation(self, *args):
                submitted.append(args)
                return response

        class ReviewQueue:
            def enqueue_pix_med_reconciliation(self, reconciliation):
                queued.append(reconciliation)

        result = BacenReportReconciler().reconcile_and_submit_pix_med(
            report,
            [event],
            response["submissionId"],
            LedgerClient(),
            ReviewQueue(),
        )

        self.assertEqual(response, result)
        self.assertEqual(2, submitted[0][2])
        self.assertEqual(1, submitted[0][3])
        self.assertEqual(Decimal("0.01"), submitted[0][4])
        self.assertEqual(Decimal("0.01"), submitted[0][5])
        self.assertEqual([response], queued)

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

    def test_reconciles_high_volume_java_settlement_event_stream(self):
        transaction_count = 3000
        report = self._regulatory_report(
            transaction_count,
            transaction_count,
            "30.00",
        )
        report["rails"] = [
            {
                "rail": "PIX",
                "transactionCount": transaction_count // 2,
                "settledCount": transaction_count // 2,
                "settledVolume": "15.00",
                "reversedVolume": "0.00",
            },
            {
                "rail": "TED",
                "transactionCount": transaction_count // 2,
                "settledCount": transaction_count // 2,
                "settledVolume": "15.00",
                "reversedVolume": "0.00",
            },
        ]
        events = []
        for index in range(1, transaction_count + 1):
            transaction_id = str(index)
            rail = "PIX" if index % 2 == 0 else "TED"
            settled_at = "2026-12-04T10:00"
            canonical = (
                f"{transaction_id}|{rail}|0.01|{settled_at}"
            )
            events.append({
                "schemaVersion": "1.0",
                "eventType": "LEDGER_SETTLEMENT_V1",
                "transaction_id": transaction_id,
                "rail": rail,
                "amount": "0.01",
                "settled_at": settled_at,
                "reference_date": "2026-12-04",
                "sourceDigest": hashlib.sha256(
                    canonical.encode("utf-8")
                ).hexdigest(),
            })

        result = BacenReportReconciler().reconcile_events(report, events)

        self.assertTrue(result.is_reconciled)
        self.assertEqual(transaction_count, result.observed_count)
        self.assertEqual(Decimal("30.00"), result.observed_volume)

    def test_reconciles_java_batch_at_maximum_supported_size(self):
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
        report = self._regulatory_report(
            transaction_count,
            transaction_count,
            "500.00",
        )
        report["rails"] = [
            {
                "rail": "BOLETO",
                "transactionCount": transaction_count,
                "settledCount": transaction_count,
                "settledVolume": "500.00",
                "reversedVolume": "0.00",
            }
        ]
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

        result = BacenReportReconciler().reconcile_events(report, [event])

        self.assertTrue(result.is_reconciled)
        self.assertEqual(transaction_count, result.observed_count)
        self.assertEqual(Decimal("500.00"), result.observed_volume)

    def test_rejects_java_batch_above_maximum_supported_size(self):
        report = self._regulatory_report(0, 0, "0.00")
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-OVERSIZED-20261204",
            "reference_date": "2026-12-04",
            "transactions": [{}] * 50001,
        }

        with self.assertRaisesRegex(ValueError, "exceeds the maximum transaction count"):
            BacenReportReconciler().reconcile_events(report, [event])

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
