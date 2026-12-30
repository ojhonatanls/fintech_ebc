# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from concurrent.futures import ThreadPoolExecutor
from dataclasses import replace
from datetime import datetime, timedelta, timezone
import json
import unittest

from manual_review_queue import (
    AuditIntegrityError,
    ManualReviewQueue,
    ReviewAction,
    ReviewConflictError,
    ReviewOutcome,
    ReviewPriority,
    ReviewStatus,
)
from risk_compliance_orchestrator import (
    DecisionReason,
    FinalDecision,
    RiskAssessment,
    RiskBatchReport,
)


class ManualReviewQueueTests(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 5, 1, 12, 0, tzinfo=timezone.utc)
        self.queue = ManualReviewQueue(
            clock=lambda: self.now,
            supervisor_ids=("supervisor-a", "supervisor-b"),
        )

    def assessment(
        self,
        transaction_id="txn-1",
        score=350,
        *,
        factors=("velocity",),
        alert_types=(),
        decision=FinalDecision.REVIEW,
    ):
        return RiskAssessment(
            transaction_id,
            decision,
            score,
            DecisionReason.FRAUD_REVIEW,
            factors,
            alert_types,
        )

    def med_reconciliation(self, **overrides):
        payload = {
            "submissionId": "319d0d39-339c-4f94-9f06-c8f25d489f15",
            "reconciliationId": "88396266-ec83-41e2-9952-27410e0f3006",
            "expectedCount": None,
            "observedCount": 1,
            "expectedVolume": "0.02",
            "observedVolume": "0.01",
            "netVariance": "0.01",
            "sourceDigest": "a" * 64,
            "inputDigest": "b" * 64,
            "status": "DIVERGENT",
            "reconciled": False,
            "legacyField": None,
        }
        payload.update(overrides)
        return payload

    def test_enqueue_creates_auditable_queued_case(self):
        case = self.queue.enqueue(self.assessment())

        self.assertEqual(case.status, ReviewStatus.QUEUED)
        self.assertEqual(case.priority, ReviewPriority.STANDARD)
        self.assertEqual(case.version, 1)
        self.assertEqual(len(case.audit_events), 1)
        self.assertIsNone(case.audit_events[0].from_status)
        self.assertEqual(case.audit_events[0].to_status, ReviewStatus.QUEUED)
        self.assertEqual(case.audit_events[0].action, ReviewAction.CREATED)
        self.assertTrue(self.queue.verify_audit(case.case_id))

    def test_enqueue_is_idempotent_and_rejects_conflicting_assessment(self):
        first = self.queue.enqueue(self.assessment())
        duplicate = self.queue.enqueue(self.assessment())

        self.assertEqual(first.case_id, duplicate.case_id)
        self.assertEqual(duplicate.version, first.version)
        with self.assertRaises(ReviewConflictError):
            self.queue.enqueue(self.assessment(score=360))
        self.assertEqual(self.queue.summary().total_cases, 1)

    def test_pix_med_divergence_opens_one_idempotent_review_case(self):
        reconciliation = self.med_reconciliation()

        first = self.queue.enqueue_pix_med_reconciliation(reconciliation)
        replay = self.queue.enqueue_pix_med_reconciliation(reconciliation)

        self.assertEqual(first.case_id, replay.case_id)
        self.assertEqual(first.transaction_id, "pix-med-refund:" + reconciliation["submissionId"])
        self.assertEqual(first.priority, ReviewPriority.CRITICAL)
        self.assertEqual(
            first.alert_types,
            ("PIX_MED_RECONCILIATION", "PIX_MED_VOLUME_MISMATCH"),
        )
        self.assertEqual(self.queue.summary().total_cases, 1)
        changed = self.med_reconciliation(inputDigest="c" * 64)
        with self.assertRaises(ReviewConflictError):
            self.queue.enqueue_pix_med_reconciliation(changed)
        self.assertEqual(self.queue.summary().total_cases, 1)

    def test_pix_med_count_divergence_is_reviewed_when_amounts_net_to_zero(self):
        reconciliation = self.med_reconciliation(
            expectedCount=2,
            observedCount=1,
            expectedVolume="0.01",
            observedVolume="0.01",
            netVariance="0.00",
        )

        first = self.queue.enqueue_pix_med_reconciliation(reconciliation)
        replay = self.queue.enqueue_pix_med_reconciliation(reconciliation)

        self.assertEqual(first.case_id, replay.case_id)
        self.assertEqual(
            first.alert_types,
            ("PIX_MED_COUNT_MISMATCH", "PIX_MED_RECONCILIATION"),
        )
        self.assertIn("PIX_MED_EXPECTED_COUNT_2", first.factors)
        self.assertIn("PIX_MED_OBSERVED_COUNT_1", first.factors)
        with self.assertRaises(ReviewConflictError):
            self.queue.enqueue_pix_med_reconciliation(
                self.med_reconciliation(
                    expectedCount=2,
                    observedCount=0,
                    expectedVolume="0.01",
                    observedVolume="0.01",
                    netVariance="0.00",
                )
            )
        self.assertEqual(1, self.queue.summary().total_cases)

    def test_pix_med_legacy_count_unknown_keeps_volume_only_alert(self):
        reconciliation = self.med_reconciliation(expectedCount=None)

        case = self.queue.enqueue_pix_med_reconciliation(reconciliation)

        self.assertEqual(
            case.alert_types,
            ("PIX_MED_RECONCILIATION", "PIX_MED_VOLUME_MISMATCH"),
        )
        self.assertIn("PIX_MED_EXPECTED_COUNT_LEGACY", case.factors)

    def test_pix_med_rejects_boolean_counts_and_subcent_amounts_atomically(self):
        invalid_payloads = (
            self.med_reconciliation(expectedCount=True),
            self.med_reconciliation(observedCount=True),
            self.med_reconciliation(expectedVolume="0.001"),
            self.med_reconciliation(netVariance="0.00"),
        )

        for payload in invalid_payloads:
            with self.subTest(payload=payload):
                with self.assertRaises(ValueError):
                    self.queue.enqueue_pix_med_reconciliation(payload)

        self.assertEqual(0, self.queue.summary().total_cases)

    def test_pix_med_rejects_divergent_status_when_all_totals_match(self):
        reconciliation = self.med_reconciliation(
            expectedCount=1,
            observedCount=1,
            expectedVolume="0.01",
            observedVolume="0.01",
            netVariance="0.00",
        )

        with self.assertRaisesRegex(ValueError, "not actually divergent"):
            self.queue.enqueue_pix_med_reconciliation(reconciliation)

        self.assertEqual(0, self.queue.summary().total_cases)

    def test_pix_med_matched_reconciliation_is_ignored_and_invalid_variance_rejected(self):
        matched = self.med_reconciliation(
            expectedCount=1,
            expectedVolume="0.01",
            observedVolume="0.01",
            netVariance="0.00",
            status="RECONCILED",
            reconciled=True,
        )
        self.assertIsNone(self.queue.enqueue_pix_med_reconciliation(matched))
        self.assertEqual(self.queue.summary().total_cases, 0)

        with self.assertRaisesRegex(ValueError, "variance"):
            self.queue.enqueue_pix_med_reconciliation(
                self.med_reconciliation(netVariance="0.00")
            )

    def test_batch_is_atomic_on_capacity_and_duplicate_conflicts(self):
        small_queue = ManualReviewQueue(clock=lambda: self.now, max_cases=2)
        with self.assertRaises(OverflowError):
            small_queue.enqueue_many(
                (self.assessment("txn-1"), self.assessment("txn-2"),
                 self.assessment("txn-3"))
            )
        self.assertEqual(small_queue.summary().total_cases, 0)

        with self.assertRaises(ReviewConflictError):
            self.queue.enqueue_many(
                (self.assessment("txn-1"), self.assessment("txn-1", score=360))
            )
        self.assertEqual(self.queue.summary().total_cases, 0)

    def test_batch_deduplicates_identical_assessments(self):
        cases = self.queue.enqueue_many(
            (self.assessment(), self.assessment(), self.assessment())
        )

        self.assertEqual(len(cases), 3)
        self.assertEqual(len({case.case_id for case in cases}), 1)
        self.assertEqual(self.queue.summary().total_cases, 1)

    def test_enqueue_report_only_adds_review_assessments(self):
        report = RiskBatchReport(
            self.now,
            (
                self.assessment("approved", decision=FinalDecision.APPROVE),
                self.assessment("manual-review"),
                self.assessment("declined", decision=FinalDecision.DECLINE),
            ),
            "report-digest",
        )

        cases = self.queue.enqueue_report(report)

        self.assertEqual([case.transaction_id for case in cases], ["manual-review"])
        self.assertEqual(self.queue.summary().total_cases, 1)

    def test_claim_next_obeys_priority_and_reviewer_capacity(self):
        self.queue.enqueue_many(
            (
                self.assessment("standard", 350),
                self.assessment("high", 450),
                self.assessment("critical", 550),
            )
        )
        limited_queue = ManualReviewQueue(
            clock=lambda: self.now,
            max_active_per_reviewer=1,
        )
        limited_queue.enqueue_many(
            (
                self.assessment("standard", 350),
                self.assessment("high", 450),
            )
        )

        first = limited_queue.claim_next("reviewer-a")

        self.assertEqual(first.transaction_id, "high")
        with self.assertRaises(ReviewConflictError):
            limited_queue.claim_next("reviewer-a")
        self.assertEqual(
            limited_queue.claim_next("reviewer-b").transaction_id,
            "standard",
        )

    def test_claim_next_is_atomic_under_concurrent_reviewers(self):
        self.queue.enqueue(self.assessment())

        with ThreadPoolExecutor(max_workers=16) as executor:
            results = list(executor.map(
                self.queue.claim_next,
                (f"reviewer-{index}" for index in range(64)),
            ))

        claimed = [case for case in results if case is not None]
        self.assertEqual(len(claimed), 1)
        self.assertEqual(self.queue.get_case(claimed[0].case_id).version, 2)

    def test_assignment_review_and_approval_preserve_event_chain(self):
        case = self.queue.enqueue(self.assessment())
        assigned = self.queue.assign(
            case.case_id,
            "reviewer-a",
            "dispatcher",
            expected_version=1,
        )
        started = self.queue.start_review(
            case.case_id,
            "reviewer-a",
            expected_version=2,
        )
        approved = self.queue.approve(
            case.case_id,
            "reviewer-a",
            "Customer activity confirmed",
            expected_version=3,
        )

        self.assertEqual(assigned.status, ReviewStatus.ASSIGNED)
        self.assertEqual(started.status, ReviewStatus.IN_REVIEW)
        self.assertTrue(approved.terminal)
        self.assertEqual(approved.version, 4)
        self.assertEqual(self.queue.summary().approved_count, 1)
        self.assertTrue(self.queue.verify_audit(case.case_id))

    def test_stale_versions_and_non_owner_actions_are_rejected(self):
        case = self.queue.enqueue(self.assessment())
        self.queue.assign(case.case_id, "reviewer-a", "dispatcher")

        with self.assertRaises(ReviewConflictError):
            self.queue.start_review(
                case.case_id,
                "reviewer-a",
                expected_version=1,
            )
        with self.assertRaises(PermissionError):
            self.queue.start_review(case.case_id, "reviewer-b")
        with self.assertRaises(ReviewConflictError):
            self.queue.approve(case.case_id, "reviewer-a", "not started")

    def test_release_returns_case_to_queue_and_frees_capacity(self):
        queue = ManualReviewQueue(
            clock=lambda: self.now,
            max_active_per_reviewer=1,
            supervisor_ids=("supervisor-a",),
        )
        first, second = queue.enqueue_many(
            (self.assessment("first"), self.assessment("second"))
        )
        queue.assign(first.case_id, "reviewer-a", "dispatcher")
        queue.assign(second.case_id, "reviewer-b", "dispatcher")
        with self.assertRaises(ReviewConflictError):
            queue.reassign(
                second.case_id,
                "supervisor-a",
                "reviewer-a",
                "capacity test",
            )

        released = queue.release(first.case_id, "reviewer-a", "handoff")
        reassigned = queue.reassign(
            second.case_id,
            "supervisor-a",
            "reviewer-a",
            "urgent coverage",
        )

        self.assertEqual(released.status, ReviewStatus.QUEUED)
        self.assertIsNone(released.reviewer_id)
        self.assertEqual(reassigned.reviewer_id, "reviewer-a")
        self.assertTrue(queue.verify_audit(first.case_id))
        self.assertTrue(queue.verify_audit(second.case_id))

    def test_critical_decision_requires_distinct_supervisor_and_audits_it(self):
        case = self.queue.enqueue(self.assessment(score=550))
        self.queue.claim_next("reviewer-a")
        self.queue.start_review(case.case_id, "reviewer-a")

        with self.assertRaises(PermissionError):
            self.queue.approve(
                case.case_id,
                "reviewer-a",
                "approved",
                second_reviewer_id="reviewer-a",
            )
        with self.assertRaises(PermissionError):
            self.queue.approve(
                case.case_id,
                "reviewer-a",
                "approved",
                second_reviewer_id="reviewer-c",
            )

        approved = self.queue.approve(
            case.case_id,
            "reviewer-a",
            "approved",
            second_reviewer_id="supervisor-a",
        )

        self.assertEqual(approved.status, ReviewStatus.APPROVED)
        self.assertEqual(
            approved.audit_events[-1].second_reviewer_id,
            "supervisor-a",
        )
        exported = json.loads(self.queue.export_json())
        self.assertEqual(
            exported["cases"][0]["auditEvents"][-1]["secondReviewerId"],
            "supervisor-a",
        )
        self.assertTrue(self.queue.verify_audit(case.case_id))

    def test_escalation_resolution_requires_supervisor(self):
        case = self.queue.enqueue(self.assessment())
        self.queue.claim_next("reviewer-a")
        self.queue.start_review(case.case_id, "reviewer-a")
        escalated = self.queue.escalate(case.case_id, "reviewer-a", "needs review")

        self.assertEqual(escalated.status, ReviewStatus.ESCALATED)
        with self.assertRaises(PermissionError):
            self.queue.resolve_escalation(
                case.case_id,
                "reviewer-a",
                ReviewOutcome.DECLINE,
                "decision",
            )
        resolved = self.queue.resolve_escalation(
            case.case_id,
            "supervisor-a",
            ReviewOutcome.DECLINE,
            "confirmed fraud",
            expected_version=4,
        )

        self.assertEqual(resolved.status, ReviewStatus.DECLINED)
        self.assertTrue(self.queue.verify_audit(case.case_id))

    def test_overdue_cases_are_escalated_at_sla_boundary(self):
        case = self.queue.enqueue(self.assessment())
        self.now += ManualReviewQueue.DEFAULT_SLAS[ReviewPriority.STANDARD]

        escalated = self.queue.escalate_overdue()

        self.assertEqual([item.case_id for item in escalated], [case.case_id])
        self.assertEqual(escalated[0].status, ReviewStatus.ESCALATED)
        self.assertEqual(self.queue.summary().overdue_count, 1)
        self.assertEqual(self.queue.escalate_overdue(), ())
        self.assertTrue(self.queue.verify_audit(case.case_id))

    def test_audit_verification_detects_modified_event(self):
        case = self.queue.enqueue(self.assessment())
        state = self.queue._cases[case.case_id]
        state.audit_events = (
            replace(state.audit_events[0], note="tampered"),
        )

        with self.assertRaises(AuditIntegrityError):
            self.queue.verify_audit(case.case_id)

    def test_export_is_stable_and_contains_summary_and_digest(self):
        self.queue.enqueue_many(
            (self.assessment("txn-b"), self.assessment("txn-a"))
        )

        first = self.queue.export_json()
        second = self.queue.export_json()
        payload = json.loads(first)

        self.assertEqual(first, second)
        self.assertEqual(payload["schemaVersion"], "1.0")
        self.assertEqual(payload["summary"]["totalCases"], 2)
        self.assertEqual(
            [case["transactionId"] for case in payload["cases"]],
            ["txn-a", "txn-b"],
        )
        self.assertEqual(len(payload["auditDigest"]), 64)

    def test_input_validation_rejects_non_review_and_bad_supervisor_list(self):
        with self.assertRaises(ValueError):
            self.queue.enqueue(
                self.assessment(decision=FinalDecision.APPROVE)
            )
        with self.assertRaises(TypeError):
            ManualReviewQueue(supervisor_ids="supervisor-a")
        with self.assertRaises(ValueError):
            self.queue.enqueue(self.assessment(" txn-with-space "))
        with self.assertRaises(ValueError):
            ManualReviewQueue(
                slas={ReviewPriority.HIGH: timedelta(seconds=0)}
            )

    def test_large_batch_is_processed_with_one_case_per_assessment(self):
        queue = ManualReviewQueue(
            clock=lambda: self.now,
            max_cases=5_000,
        )
        assessments = (
            self.assessment(f"volume-{index:05d}", score=350)
            for index in range(5_000)
        )

        cases = queue.enqueue_many(assessments)

        self.assertEqual(len(cases), 5_000)
        self.assertEqual(queue.summary().total_cases, 5_000)
        self.assertTrue(queue.verify_audit(cases[-1].case_id))


if __name__ == "__main__":
    unittest.main()
