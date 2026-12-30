# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import json
import unittest
from datetime import datetime, timezone
from decimal import Decimal

from aml_compliance_scanner import Payment, RestrictedParty
from fraud_scoring_engine import CustomerProfile, TransactionContext
from risk_compliance_orchestrator import (
    DecisionReason,
    FinalDecision,
    RiskCase,
    RiskAssessment,
    RiskComplianceOrchestrator,
)


class RiskComplianceOrchestratorTest(unittest.TestCase):
    def setUp(self):
        self.profile = CustomerProfile(
            average_transaction_amount=Decimal("100.00"),
            account_age_days=365,
            chargeback_rate=Decimal("0"),
            home_latitude=-23.55,
            home_longitude=-46.63,
            timezone="America/Sao_Paulo",
        )
        self.clock_value = datetime(2026, 12, 7, 14, 0, tzinfo=timezone.utc)
        self.orchestrator = RiskComplianceOrchestrator(
            clock=lambda: self.clock_value
        )

    def case(
        self,
        transaction_id="PIX-1001",
        customer_id="customer-1",
        amount="50.00",
        occurred_at=None,
        latitude=-23.55,
        longitude=-46.63,
        profile=None,
    ):
        timestamp = occurred_at or datetime(
            2026, 12, 7, 14, 0, tzinfo=timezone.utc
        )
        transaction = TransactionContext(
            transaction_id,
            Decimal(amount),
            timestamp,
            latitude,
            longitude,
        )
        return RiskCase(customer_id, transaction, profile or self.profile)

    def payment(
        self,
        transaction_id,
        originator_id="customer-1",
        originator_name="Cliente Um",
        beneficiary_id="merchant-1",
        beneficiary_name="Loja Um",
        amount="100.00",
        occurred_at=None,
    ):
        timestamp = occurred_at or datetime(
            2026, 12, 7, 13, 0, tzinfo=timezone.utc
        )
        return Payment(
            transaction_id,
            originator_id,
            originator_name,
            beneficiary_id,
            beneficiary_name,
            Decimal(amount),
            timestamp,
        )

    def test_allows_transaction_without_fraud_or_compliance_signals(self):
        assessment = self.orchestrator.evaluate_one(self.case())

        self.assertEqual(FinalDecision.APPROVE, assessment.decision)
        self.assertEqual(DecisionReason.CLEAR, assessment.reason)
        self.assertEqual(0, assessment.score)
        self.assertEqual((), assessment.alert_types)
        self.assertFalse(assessment.requires_manual_review)
        self.assertFalse(assessment.is_blocked)

    def test_declines_transaction_when_fraud_score_crosses_threshold(self):
        suspicious_profile = CustomerProfile(
            Decimal("100.00"),
            4,
            Decimal("0.06"),
            -23.55,
            -46.63,
            "America/Sao_Paulo",
        )
        suspicious_case = self.case(
            amount="1000.00",
            occurred_at=datetime(2026, 12, 7, 2, 0, tzinfo=timezone.utc),
            latitude=40.71,
            longitude=-74.00,
            profile=suspicious_profile,
        )

        assessment = self.orchestrator.evaluate_one(suspicious_case)

        self.assertEqual(FinalDecision.DECLINE, assessment.decision)
        self.assertEqual(DecisionReason.FRAUD_DECLINE, assessment.reason)
        self.assertGreaterEqual(assessment.score, 600)
        self.assertIn("DISTANT_LOCATION", assessment.factors)
        self.assertTrue(assessment.is_blocked)

    def test_declines_restricted_party_match_with_highest_precedence(self):
        payment = self.payment(
            "PIX-1001",
            beneficiary_id="restricted-1",
            beneficiary_name="Parte Restrita",
            amount="50.00",
        )
        restricted = RestrictedParty("restricted-1", "Parte Restrita")

        assessment = self.orchestrator.evaluate_one(
            self.case(), [payment], [restricted]
        )

        self.assertEqual(FinalDecision.DECLINE, assessment.decision)
        self.assertEqual(DecisionReason.RESTRICTED_PARTY, assessment.reason)
        self.assertEqual(1000, assessment.score)
        self.assertEqual(("RESTRICTED_PARTY_MATCH",), assessment.alert_types)
        self.assertIn("AML_RESTRICTED_PARTY_MATCH", assessment.factors)
        self.assertEqual(
            tuple(f"AML_{alert_type}" for alert_type in assessment.alert_types),
            tuple(factor for factor in assessment.factors if factor.startswith("AML_")),
        )

    def test_suspicious_structuring_requires_manual_review(self):
        base = datetime(2026, 12, 7, 13, 0, tzinfo=timezone.utc)
        payments = [
            self.payment("PIX-1001", amount="4000.00", occurred_at=base),
            self.payment("PIX-1002", amount="3500.00", occurred_at=base.replace(minute=10)),
            self.payment("PIX-1003", amount="3000.00", occurred_at=base.replace(minute=20)),
        ]

        assessment = self.orchestrator.evaluate_one(
            self.case(), payments
        )

        self.assertEqual(FinalDecision.REVIEW, assessment.decision)
        self.assertEqual(DecisionReason.AML_ALERT, assessment.reason)
        self.assertEqual(Decimal("10500.00"), self._matching_alert_total(
            payments, assessment.transaction_id
        ))
        self.assertIn("SUSPICIOUS_STRUCTURING", assessment.alert_types)
        self.assertTrue(assessment.requires_manual_review)

    def test_fraud_decline_precedes_structuring_review(self):
        base = datetime(2026, 12, 7, 13, 0, tzinfo=timezone.utc)
        payments = [
            self.payment("PIX-1001", amount="4000.00", occurred_at=base),
            self.payment("PIX-1002", amount="3500.00", occurred_at=base.replace(minute=10)),
            self.payment("PIX-1003", amount="3000.00", occurred_at=base.replace(minute=20)),
        ]
        suspicious_profile = CustomerProfile(
            Decimal("100.00"),
            4,
            Decimal("0.06"),
            -23.55,
            -46.63,
            "America/Sao_Paulo",
        )
        suspicious_case = self.case(
            amount="1000.00",
            occurred_at=datetime(2026, 12, 7, 2, 0, tzinfo=timezone.utc),
            latitude=40.71,
            longitude=-74.00,
            profile=suspicious_profile,
        )

        assessment = self.orchestrator.evaluate_one(
            suspicious_case, payments
        )

        self.assertEqual(FinalDecision.DECLINE, assessment.decision)
        self.assertEqual(DecisionReason.FRAUD_DECLINE, assessment.reason)
        self.assertIn("SUSPICIOUS_STRUCTURING", assessment.alert_types)

    def test_batch_summary_preserves_input_order_and_counts_decisions(self):
        cases = (
            self.case("PIX-1001"),
            self.case(
                "PIX-1002",
                amount="1000.00",
                occurred_at=datetime(2026, 12, 7, 2, 0, tzinfo=timezone.utc),
                latitude=40.71,
                longitude=-74.00,
                profile=CustomerProfile(
                    Decimal("100.00"), 4, Decimal("0.06"),
                    -23.55, -46.63, "America/Sao_Paulo",
                ),
            ),
            self.case("PIX-1003"),
        )

        report = self.orchestrator.evaluate_batch(cases)

        self.assertEqual(3, report.total_count)
        self.assertEqual(2, report.approved_count)
        self.assertEqual(0, report.review_count)
        self.assertEqual(1, report.declined_count)
        self.assertEqual(
            ("PIX-1002",),
            report.declined_transaction_ids,
        )
        self.assertEqual(
            ["PIX-1001", "PIX-1002", "PIX-1003"],
            [item.transaction_id for item in report.assessments],
        )
        self.assertEqual(
            DecisionReason.FRAUD_DECLINE,
            report.find(" PIX-1002 ").reason,
        )
        self.assertIsNone(report.find("PIX-UNKNOWN"))

    def test_report_serialization_is_stable_and_omits_customer_identity(self):
        case = self.case(customer_id="sensitive-customer-reference")
        first = self.orchestrator.evaluate_batch([case])
        second = self.orchestrator.evaluate_batch([case])

        self.assertEqual(first.assessment_digest, second.assessment_digest)
        self.assertEqual(first.to_json(), second.to_json())
        payload = json.loads(first.to_json())
        self.assertEqual("1.0", payload["schemaVersion"])
        self.assertEqual("APPROVE", payload["assessments"][0]["decision"])
        self.assertNotIn("sensitive-customer-reference", first.to_json())
        self.assertEqual(
            "2026-12-07T14:00:00+00:00",
            payload["generatedAt"],
        )

    def test_assessment_digest_binds_one_cent_amount(self):
        one_cent = self.orchestrator.evaluate_one(
            self.case("CARD-ONE-CENT", amount="0.01")
        )
        two_cents = self.orchestrator.evaluate_one(
            self.case("CARD-ONE-CENT", amount="0.02")
        )

        self.assertEqual("0.01", one_cent.as_dict()["assessmentAmount"])
        self.assertNotEqual(
            one_cent.assessment_digest,
            two_cents.assessment_digest,
        )

    def test_assessment_digest_normalizes_equivalent_money_scales(self):
        integer_scale = self.orchestrator.evaluate_one(
            self.case("CARD-SCALE", amount="1")
        )
        cent_scale = self.orchestrator.evaluate_one(
            self.case("CARD-SCALE", amount="1.00")
        )

        self.assertEqual("1.00", integer_scale.as_dict()["assessmentAmount"])
        self.assertEqual(
            integer_scale.assessment_digest,
            cent_scale.assessment_digest,
        )

    def test_legacy_assessment_constructor_keeps_legacy_payload_shape(self):
        assessment = RiskAssessment(
            "CARD-LEGACY",
            FinalDecision.APPROVE,
            0,
            DecisionReason.CLEAR,
            (),
            (),
        )

        self.assertNotIn("assessmentDigest", assessment.as_dict())
        self.assertNotIn("assessmentAmount", assessment.as_dict())

    def test_assessment_payload_matches_card_authorization_contract(self):
        report = self.orchestrator.evaluate_batch([self.case("CARD-1001")])

        payload = json.loads(report.to_json())
        assessment = payload["assessments"][0]

        self.assertEqual("1.0", payload["schemaVersion"])
        self.assertEqual(
            {
                "transactionId",
                "decision",
                "score",
                "reason",
                "factors",
                "alertTypes",
                "requiresManualReview",
                "assessmentDigest",
                "assessmentAmount",
            },
            set(assessment),
        )
        self.assertEqual("CARD-1001", assessment["transactionId"])
        self.assertEqual("APPROVE", assessment["decision"])
        self.assertEqual("CLEAR", assessment["reason"])
        self.assertEqual(0, assessment["score"])
        self.assertFalse(assessment["requiresManualReview"])
        self.assertRegex(assessment["assessmentDigest"], r"^[0-9a-f]{64}$")

    def test_reason_and_alert_type_counts_are_deterministic(self):
        payment = self.payment(
            "PIX-1001",
            beneficiary_id="restricted-1",
            beneficiary_name="Parte Restrita",
        )
        report = self.orchestrator.evaluate_batch(
            [self.case()],
            [payment],
            [RestrictedParty("restricted-1", "Parte Restrita")],
        )

        self.assertEqual(
            {"RESTRICTED_PARTY": 1},
            report.counts_by_reason(),
        )
        self.assertEqual(
            {"RESTRICTED_PARTY_MATCH": 1},
            report.counts_by_alert_type(),
        )
        self.assertEqual(1, report.alert_count)

    def test_multiple_transactions_in_alert_are_indexed_for_each_case(self):
        base = datetime(2026, 12, 7, 13, 0, tzinfo=timezone.utc)
        payments = [
            self.payment("PIX-1001", amount="4000.00", occurred_at=base),
            self.payment("PIX-1002", amount="3500.00", occurred_at=base.replace(minute=10)),
            self.payment("PIX-1003", amount="3000.00", occurred_at=base.replace(minute=20)),
        ]
        report = self.orchestrator.evaluate_batch([
            self.case("PIX-1001"),
            self.case("PIX-1002"),
            self.case("PIX-1003"),
        ], payments)

        self.assertEqual(3, report.review_count)
        self.assertEqual(
            ("PIX-1001", "PIX-1002", "PIX-1003"),
            report.manual_review_transaction_ids,
        )
        self.assertEqual(
            {"SUSPICIOUS_STRUCTURING": 3},
            report.counts_by_alert_type(),
        )

    def test_rejects_duplicate_case_transaction_ids_before_scanning(self):
        with self.assertRaisesRegex(ValueError, "duplicate transaction_id"):
            self.orchestrator.evaluate_batch([
                self.case("PIX-DUPLICATE"),
                self.case("PIX-DUPLICATE", customer_id="customer-2"),
            ])

    def test_rejects_invalid_case_and_customer_reference(self):
        with self.assertRaisesRegex(TypeError, "case 1 must be a RiskCase"):
            self.orchestrator.evaluate_batch([object()])
        with self.assertRaisesRegex(ValueError, "customer_id"):
            self.orchestrator.evaluate_batch([
                self.case(customer_id="  ")
            ])

    def test_rejects_invalid_history_inputs(self):
        with self.assertRaisesRegex(ValueError, "payment_history are required"):
            self.orchestrator.evaluate_batch([self.case()], None)
        with self.assertRaisesRegex(TypeError, "restricted_parties must be iterable"):
            self.orchestrator.evaluate_batch([self.case()], (), 1)

    def test_rejects_clock_without_timezone(self):
        orchestrator = RiskComplianceOrchestrator(
            clock=lambda: datetime(2026, 12, 7, 14, 0)
        )

        with self.assertRaisesRegex(ValueError, "timezone-aware"):
            orchestrator.evaluate_batch([self.case()])

    def test_empty_batch_has_zero_counts_and_stable_digest(self):
        report = self.orchestrator.evaluate_batch([])

        self.assertEqual(0, report.total_count)
        self.assertEqual(0, report.approved_count)
        self.assertEqual(0, report.review_count)
        self.assertEqual(0, report.declined_count)
        self.assertEqual(0, report.alert_count)
        self.assertEqual(64, len(report.assessment_digest))
        self.assertEqual((), report.manual_review_transaction_ids)
        self.assertEqual((), report.declined_transaction_ids)

    def test_large_batch_keeps_counts_and_order(self):
        count = 2500
        cases = [
            self.case(
                transaction_id=f"PIX-{index:05d}",
                customer_id=f"customer-{index}",
            )
            for index in range(count)
        ]
        payments = [
            self.payment(
                transaction_id=f"PIX-{index:05d}",
                originator_id=f"customer-{index}",
            )
            for index in range(count)
        ]

        report = self.orchestrator.evaluate_batch(cases, payments)

        self.assertEqual(count, report.total_count)
        self.assertEqual(count, report.approved_count)
        self.assertEqual(0, report.review_count)
        self.assertEqual(0, report.declined_count)
        self.assertEqual("PIX-00000", report.assessments[0].transaction_id)
        self.assertEqual(f"PIX-{count - 1:05d}", report.assessments[-1].transaction_id)
        self.assertEqual(64, len(report.assessment_digest))

    def test_serialized_assessments_contain_only_decision_fields(self):
        assessment = self.orchestrator.evaluate_one(self.case())

        self.assertEqual(
            {
                "transactionId",
                "decision",
                "score",
                "reason",
                "factors",
                "alertTypes",
                "requiresManualReview",
                "assessmentDigest",
                "assessmentAmount",
            },
            set(assessment.as_dict()),
        )
        self.assertNotIn("customerId", assessment.as_dict())

    def test_assessment_factor_list_is_unique_and_sorted(self):
        base = datetime(2026, 12, 7, 13, 0, tzinfo=timezone.utc)
        payments = [
            self.payment("PIX-1001", amount="4000.00", occurred_at=base),
            self.payment("PIX-1002", amount="3500.00", occurred_at=base.replace(minute=10)),
            self.payment("PIX-1003", amount="3000.00", occurred_at=base.replace(minute=20)),
        ]

        assessment = self.orchestrator.evaluate_one(self.case(), payments)

        self.assertEqual(tuple(sorted(set(assessment.factors))), assessment.factors)
        self.assertEqual(1, assessment.factors.count("AML_SUSPICIOUS_STRUCTURING"))

    def _matching_alert_total(self, payments, transaction_id):
        from aml_compliance_scanner import AMLComplianceScanner

        alerts = AMLComplianceScanner().scan(payments)
        return next(
            alert.total_amount
            for alert in alerts
            if transaction_id in alert.transaction_ids
            and alert.alert_type == "SUSPICIOUS_STRUCTURING"
        )


if __name__ == "__main__":
    unittest.main()
