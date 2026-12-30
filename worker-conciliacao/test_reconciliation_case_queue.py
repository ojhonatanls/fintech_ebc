# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import json
import threading
import unittest
from dataclasses import replace
from datetime import datetime, timedelta, timezone
from decimal import Decimal

from batch_reconciler import BatchReconciler
from divergence_analyzer import DivergenceAnalyzer
from reconciliation_case_queue import (
    AuditIntegrityError,
    CaseAction,
    CaseConflictError,
    CaseDisposition,
    CasePriority,
    CaseStatus,
    ReconciliationCaseQueue,
)


class ReconciliationCaseQueueTest(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 12, 7, 12, 0, tzinfo=timezone.utc)
        self.queue = ReconciliationCaseQueue(
            clock=lambda: self.now,
            analyzer=DivergenceAnalyzer(
                materiality_threshold=Decimal("20.00")
            ),
            supervisor_ids={"supervisor-1"},
        )

    def _report(
        self,
        *,
        batch_id="BATCH-2026-12-07",
        transaction_id="PIX-001",
        internal_amount="125.50",
        bank_amount="150.00",
    ):
        return BatchReconciler().reconcile(
            batch_id,
            [{"transaction_id": transaction_id, "rail": "PIX", "amount": internal_amount}],
            [{"transaction_id": transaction_id, "rail": "PIX", "amount": bank_amount}],
        )

    def _open_case(self, **kwargs):
        return self.queue.ingest(self._report(**kwargs))[0]

    def _investigating(self, case):
        assigned = self.queue.assign(
            case.case_id,
            "analyst-1",
            "dispatcher-1",
            expected_version=case.version,
        )
        return self.queue.start_investigation(
            case.case_id,
            "analyst-1",
            expected_version=assigned.version,
        )

    def test_ingest_opens_a_case_for_each_distinct_finding(self):
        report = BatchReconciler().reconcile(
            "NIGHT-2026-12-07",
            [
                {"transaction_id": "PIX-001", "rail": "PIX", "amount": "125.50"},
                {"transaction_id": "PIX-002", "rail": "PIX", "amount": "90.00"},
            ],
            [
                {"transaction_id": "PIX-001", "rail": "PIX", "amount": "150.00"},
            ],
        )

        cases = self.queue.ingest(report)

        self.assertEqual(2, len(cases))
        self.assertTrue(all(case.status is CaseStatus.OPEN for case in cases))
        self.assertEqual(
            {"MISSING_BANK", "AMOUNT_MISMATCH"},
            {case.code for case in cases},
        )
        self.assertEqual(1, cases[0].version)
        self.assertEqual(CaseAction.OPENED, cases[0].audit_events[0].action)

    def test_reingesting_same_report_is_idempotent(self):
        report = self._report()

        first = self.queue.ingest(report)
        second = self.queue.ingest(report)

        self.assertEqual(first, second)
        self.assertEqual(1, self.queue.summary().total_cases)

    def test_deterministic_case_id_uses_alert_identity(self):
        first_queue = ReconciliationCaseQueue(clock=lambda: self.now)
        second_queue = ReconciliationCaseQueue(clock=lambda: self.now)
        report = self._report()

        first = first_queue.ingest(report)[0]
        second = second_queue.ingest(report)[0]

        self.assertEqual(first.case_id, second.case_id)
        self.assertEqual(first.alert_id, second.alert_id)
        self.assertTrue(first.case_id.startswith("recon-"))

    def test_same_alert_with_changed_finding_is_rejected(self):
        self.queue.ingest(self._report())
        changed = self._report(internal_amount="120.00")

        with self.assertRaisesRegex(CaseConflictError, "another finding"):
            self.queue.ingest(changed)

    def test_ingest_of_reconciled_batch_has_no_cases(self):
        report = BatchReconciler().reconcile(
            "MATCHED-2026-12-07",
            [{"transaction_id": "PIX-009", "rail": "PIX", "amount": "1.00"}],
            [{"transaction_id": "PIX-009", "rail": "PIX", "amount": "1.00"}],
        )

        self.assertEqual((), self.queue.ingest(report))
        self.assertEqual(0, self.queue.summary().total_cases)

    def test_claim_next_assigns_critical_case_before_medium_case(self):
        medium = self._open_case()
        critical_report = BatchReconciler().reconcile(
            "BATCH-CRITICAL",
            [
                {"transaction_id": "PIX-DUP", "rail": "PIX", "amount": "5.00"},
                {"transaction_id": "PIX-DUP", "rail": "PIX", "amount": "5.00"},
            ],
            [{"transaction_id": "PIX-DUP", "rail": "PIX", "amount": "5.00"}],
        )
        critical = self.queue.ingest(critical_report)[0]

        claimed = self.queue.claim_next("analyst-1")

        self.assertEqual(critical.case_id, claimed.case_id)
        self.assertEqual(CasePriority.CRITICAL, claimed.priority)
        self.assertEqual(CaseStatus.ASSIGNED, claimed.status)
        self.assertEqual(medium.case_id, self.queue.claim_next("analyst-2").case_id)

    def test_claim_next_respects_reviewer_active_case_limit(self):
        constrained = ReconciliationCaseQueue(
            clock=lambda: self.now,
            max_active_per_reviewer=1,
        )
        constrained.ingest(self._report())
        constrained.ingest(self._report(batch_id="BATCH-SECOND"))

        first = constrained.claim_next("analyst-1")

        self.assertIsNotNone(first)
        with self.assertRaisesRegex(CaseConflictError, "active case limit"):
            constrained.claim_next("analyst-1")

    def test_investigation_actions_require_assigned_analyst(self):
        case = self._open_case()
        assigned = self.queue.assign(case.case_id, "analyst-1", "dispatcher-1")

        with self.assertRaisesRegex(PermissionError, "assigned reviewer"):
            self.queue.start_investigation(case.case_id, "analyst-2")

        started = self.queue.start_investigation(
            case.case_id,
            "analyst-1",
            expected_version=assigned.version,
        )
        self.assertEqual(CaseStatus.INVESTIGATING, started.status)

    def test_optimistic_version_rejects_stale_assignment(self):
        case = self._open_case()
        assigned = self.queue.assign(
            case.case_id,
            "analyst-1",
            "dispatcher-1",
            expected_version=case.version,
        )

        with self.assertRaisesRegex(CaseConflictError, "version changed"):
            self.queue.start_investigation(
                case.case_id,
                "analyst-1",
                expected_version=case.version,
            )
        self.assertEqual(CaseStatus.ASSIGNED, assigned.status)

    def test_evidence_is_immutable_and_requires_investigation(self):
        case = self._open_case()

        with self.assertRaisesRegex(CaseConflictError, "is OPEN"):
            self.queue.add_evidence(
                case.case_id,
                "analyst-1",
                "EV-1",
                "BANK_STATEMENT",
                "statement://2026-12-07/PIX-001",
                "Statement line captured",
            )

        started = self._investigating(case)
        recorded = self.queue.add_evidence(
            case.case_id,
            "analyst-1",
            "EV-1",
            "BANK_STATEMENT",
            "statement://2026-12-07/PIX-001",
            "Statement line captured",
            expected_version=started.version,
        )

        self.assertEqual(1, len(recorded.evidence))
        self.assertEqual("EV-1", recorded.evidence[0].evidence_id)
        self.assertEqual(4, recorded.version)
        self.assertEqual(CaseStatus.INVESTIGATING, recorded.status)
        with self.assertRaisesRegex(CaseConflictError, "already exists"):
            self.queue.add_evidence(
                case.case_id,
                "analyst-1",
                "EV-1",
                "BANK_STATEMENT",
                "statement://another",
                "duplicate evidence",
            )

    def test_release_returns_case_to_open_queue(self):
        case = self._open_case()
        started = self._investigating(case)

        released = self.queue.release(
            case.case_id,
            "analyst-1",
            "Waiting for statement from the settlement provider",
        )

        self.assertEqual(CaseStatus.OPEN, released.status)
        self.assertIsNone(released.reviewer_id)
        self.assertEqual(CaseAction.RELEASED, released.audit_events[-1].action)
        self.assertEqual(case.case_id, self.queue.claim_next("analyst-2").case_id)

    def test_only_supervisor_can_reassign(self):
        case = self._open_case()
        self.queue.assign(case.case_id, "analyst-1", "dispatcher-1")

        with self.assertRaisesRegex(PermissionError, "supervisor authorization"):
            self.queue.reassign(
                case.case_id,
                "analyst-1",
                "analyst-2",
                "Workload redistribution",
            )

        reassigned = self.queue.reassign(
            case.case_id,
            "supervisor-1",
            "analyst-2",
            "Workload redistribution",
        )
        self.assertEqual("analyst-2", reassigned.reviewer_id)
        self.assertEqual(CaseAction.REASSIGNED, reassigned.audit_events[-1].action)

    def test_accept_variance_requires_supervisor_and_reason(self):
        case = self._open_case()
        started = self._investigating(case)

        with self.assertRaisesRegex(PermissionError, "supervisor authorization"):
            self.queue.accept_variance(
                case.case_id,
                "analyst-1",
                "Bank confirmed historical timing difference",
            )
        with self.assertRaisesRegex(CaseConflictError, "supporting evidence"):
            self.queue.accept_variance(
                case.case_id,
                "supervisor-1",
                "Bank confirmed historical timing difference",
            )
        self.queue.add_evidence(
            case.case_id,
            "analyst-1",
            "EV-APPROVAL",
            "BANK_CONFIRMATION",
            "bank-case://CONF-2026-1207",
            "Confirmation received from settlement operations",
            expected_version=started.version,
        )
        accepted = self.queue.accept_variance(
            case.case_id,
            "supervisor-1",
            "Bank confirmed historical timing difference",
        )

        self.assertEqual(CaseStatus.ACCEPTED, accepted.status)
        self.assertEqual(
            CaseDisposition.ACCEPTED_VARIANCE,
            accepted.disposition,
        )
        self.assertEqual("analyst-1", accepted.reviewer_id)

    def test_accepted_variance_can_be_reopened_by_supervisor(self):
        case = self._open_case()
        started = self._investigating(case)
        self.queue.add_evidence(
            case.case_id,
            "analyst-1",
            "EV-REOPEN",
            "BANK_CONFIRMATION",
            "bank-case://CONF-2026-1208",
            "Initial confirmation",
            expected_version=started.version,
        )
        accepted = self.queue.accept_variance(
            case.case_id,
            "supervisor-1",
            "Approved by bank operations",
        )

        reopened = self.queue.reopen(
            case.case_id,
            "supervisor-1",
            "New bank statement contradicts prior confirmation",
            expected_version=accepted.version,
        )

        self.assertEqual(CaseStatus.OPEN, reopened.status)
        self.assertIsNone(reopened.disposition)
        self.assertIsNone(reopened.reviewer_id)
        self.assertEqual(CaseAction.REOPENED, reopened.audit_events[-1].action)

    def test_standard_disposition_resolves_investigated_case(self):
        case = self._open_case()
        self._investigating(case)

        resolved = self.queue.resolve(
            case.case_id,
            "analyst-1",
            CaseDisposition.BANK_CONFIRMED,
            "Statement confirms settlement on the next banking day",
        )

        self.assertEqual(CaseStatus.RESOLVED, resolved.status)
        self.assertEqual(CaseDisposition.BANK_CONFIRMED, resolved.disposition)
        self.assertTrue(resolved.terminal)

    def test_standard_resolve_cannot_accept_variance(self):
        case = self._open_case()
        self._investigating(case)

        with self.assertRaisesRegex(ValueError, "accept_variance"):
            self.queue.resolve(
                case.case_id,
                "analyst-1",
                CaseDisposition.ACCEPTED_VARIANCE,
                "Approved",
            )

    def test_sla_summary_and_escalation_use_injected_clock(self):
        case = self._open_case()
        self.assertEqual(self.now + timedelta(hours=1), case.due_at)
        self.now += timedelta(hours=1)

        summary = self.queue.summary()
        escalated = self.queue.escalate_overdue()

        self.assertEqual(1, summary.overdue_count)
        self.assertEqual(1, summary.high_count)
        self.assertEqual(CaseStatus.ESCALATED, escalated[0].status)
        self.assertEqual(1, self.queue.summary().escalated_count)
        self.assertEqual((), self.queue.escalate_overdue())

    def test_priority_specific_slas_are_applied(self):
        critical = BatchReconciler().reconcile(
            "BATCH-DUPLICATE",
            [
                {"transaction_id": "PIX-DUP", "rail": "PIX", "amount": "5.00"},
                {"transaction_id": "PIX-DUP", "rail": "PIX", "amount": "5.00"},
            ],
            [{"transaction_id": "PIX-DUP", "rail": "PIX", "amount": "5.00"}],
        )
        case = self.queue.ingest(critical)[0]

        self.assertEqual(CasePriority.CRITICAL, case.priority)
        self.assertEqual(self.now + timedelta(minutes=15), case.due_at)

    def test_list_filters_and_limits_are_applied(self):
        first = self._open_case()
        self.queue.ingest(self._report(batch_id="BATCH-2", transaction_id="PIX-2"))
        self.queue.assign(first.case_id, "analyst-1", "dispatcher")

        assigned = self.queue.list_cases(
            statuses={CaseStatus.ASSIGNED},
            reviewer_id="analyst-1",
            limit=1,
        )

        self.assertEqual((self.queue.get_case(first.case_id),), assigned)
        with self.assertRaisesRegex(ValueError, "limit must be between"):
            self.queue.list_cases(limit=501)
        with self.assertRaisesRegex(TypeError, "CaseStatus"):
            self.queue.list_cases(statuses={"OPEN"})

    def test_summary_reports_status_priority_and_absolute_variance(self):
        self._open_case(internal_amount="125.50", bank_amount="150.00")
        self._open_case(
            batch_id="BATCH-2",
            transaction_id="PIX-002",
            internal_amount="20.00",
            bank_amount="10.00",
        )

        summary = self.queue.summary()

        self.assertEqual(2, summary.total_cases)
        self.assertEqual(2, summary.open_count)
        self.assertEqual(1, summary.high_count)
        self.assertEqual(1, summary.medium_count)
        self.assertEqual(Decimal("34.50"), summary.total_absolute_variance)
        self.assertEqual("34.50", summary.as_dict()["totalAbsoluteVariance"])

    def test_export_is_deterministic_and_contains_audit(self):
        case = self._open_case()
        self._investigating(case)
        self.queue.add_evidence(
            case.case_id,
            "analyst-1",
            "EV-EXPORT",
            "BANK_STATEMENT",
            "statement://record-1",
            "Statement row",
        )

        first = self.queue.export_json()
        second = self.queue.export_json()
        exported = json.loads(first)

        self.assertEqual(first, second)
        self.assertEqual(1, exported["summary"]["totalCases"])
        self.assertEqual("EV-EXPORT", exported["cases"][0]["evidence"][0]["evidenceId"])
        self.assertEqual(4, len(exported["cases"][0]["auditEvents"]))

    def test_audit_chain_verifies_all_workflow_transitions(self):
        case = self._open_case()
        started = self._investigating(case)
        with_evidence = self.queue.add_evidence(
            case.case_id,
            "analyst-1",
            "EV-AUDIT",
            "BANK_STATEMENT",
            "statement://record-2",
            "Statement row",
            expected_version=started.version,
        )
        resolved = self.queue.resolve(
            case.case_id,
            "analyst-1",
            CaseDisposition.INTERNAL_CORRECTION,
            "Ledger was corrected",
            expected_version=with_evidence.version,
        )

        self.assertEqual(5, len(resolved.audit_events))
        self.assertTrue(self.queue.verify_audit(case.case_id))

    def test_audit_detects_modified_event_digest(self):
        case = self._open_case()
        state = self.queue._cases[case.case_id]
        original_event = state.audit_events[0]
        state.audit_events = (
            original_event.__class__(
                original_event.sequence,
                original_event.action,
                original_event.actor_id,
                original_event.occurred_at,
                original_event.from_status,
                original_event.to_status,
                original_event.reviewer_id,
                original_event.disposition,
                original_event.reference_id,
                "tampered",
                original_event.previous_digest,
                original_event.digest,
            ),
        )

        with self.assertRaisesRegex(AuditIntegrityError, "digest"):
            self.queue.verify_audit(case.case_id)

    def test_audit_detects_modified_evidence_reference(self):
        case = self._open_case()
        started = self._investigating(case)
        self.queue.add_evidence(
            case.case_id,
            "analyst-1",
            "EV-TAMPER",
            "BANK_STATEMENT",
            "statement://original",
            "Original statement row",
            expected_version=started.version,
        )
        state = self.queue._cases[case.case_id]
        state.evidence = (
            replace(state.evidence[0], reference="statement://altered"),
        )

        with self.assertRaisesRegex(AuditIntegrityError, "evidence"):
            self.queue.verify_audit(case.case_id)

    def test_audit_detects_modified_financial_finding(self):
        case = self._open_case()
        state = self.queue._cases[case.case_id]
        state.variance = Decimal("999999.99")

        with self.assertRaisesRegex(AuditIntegrityError, "opening case data"):
            self.queue.verify_audit(case.case_id)

    def test_overdue_escalation_is_safe_under_concurrent_invocations(self):
        case = self._open_case()
        self.now += timedelta(hours=2)
        results = []
        failures = []

        def escalate():
            try:
                results.append(self.queue.escalate_overdue())
            except Exception as error:
                failures.append(error)

        workers = [threading.Thread(target=escalate) for _ in range(8)]
        for worker in workers:
            worker.start()
        for worker in workers:
            worker.join()

        self.assertEqual([], failures)
        self.assertEqual(1, sum(len(result) for result in results))
        self.assertEqual(CaseStatus.ESCALATED, self.queue.get_case(case.case_id).status)

    def test_high_volume_ingestion_and_idempotent_replay(self):
        count = 1000
        internal = [
            {
                "transaction_id": f"PIX-{index:05d}",
                "rail": "PIX",
                "amount": "10.00",
            }
            for index in range(count)
        ]
        bank = [
            {
                "transaction_id": f"PIX-{index:05d}",
                "rail": "PIX",
                "amount": "11.00",
            }
            for index in range(count)
        ]
        report = BatchReconciler().reconcile("VOLUME-2026-12-07", internal, bank)

        first = self.queue.ingest(report)
        second = self.queue.ingest(report)

        self.assertEqual(count, len(first))
        self.assertEqual(count, len(second))
        self.assertEqual(count, self.queue.summary().total_cases)
        self.assertEqual(
            Decimal("1000.00"),
            self.queue.summary().total_absolute_variance,
        )
        self.assertEqual(500, len(self.queue.list_cases(limit=500)))
        self.assertEqual(500, len(self.queue.list_cases(limit=500, priority=CasePriority.MEDIUM)))

    def test_queue_capacity_rejects_ingestion_without_partial_cases(self):
        limited = ReconciliationCaseQueue(
            clock=lambda: self.now,
            max_cases=1,
        )
        report = BatchReconciler().reconcile(
            "CAPACITY",
            [
                {"transaction_id": "PIX-001", "rail": "PIX", "amount": "10.00"},
                {"transaction_id": "PIX-002", "rail": "PIX", "amount": "20.00"},
            ],
            [],
        )

        with self.assertRaisesRegex(OverflowError, "capacity exceeded"):
            limited.ingest(report)
        self.assertEqual(0, limited.summary().total_cases)

    def test_missing_case_and_invalid_configuration_are_explicit(self):
        with self.assertRaisesRegex(LookupError, "was not found"):
            self.queue.get_case("unknown")
        with self.assertRaisesRegex(ValueError, "max_cases"):
            ReconciliationCaseQueue(max_cases=0)
        with self.assertRaisesRegex(ValueError, "must be unique"):
            ReconciliationCaseQueue(supervisor_ids=["supervisor-1", "supervisor-1"])
        with self.assertRaisesRegex(ValueError, "positive timedeltas"):
            ReconciliationCaseQueue(
                slas={CasePriority.HIGH: timedelta(0)}
            )

    def test_reviewer_capacity_checked_on_manual_assignment(self):
        limited = ReconciliationCaseQueue(
            clock=lambda: self.now,
            max_active_per_reviewer=1,
        )
        first = limited.ingest(self._report())[0]
        second = limited.ingest(self._report(batch_id="BATCH-SECOND"))[0]
        limited.assign(first.case_id, "analyst-1", "dispatcher")

        with self.assertRaisesRegex(CaseConflictError, "active case limit"):
            limited.assign(second.case_id, "analyst-1", "dispatcher")

    def test_failed_assignment_does_not_change_version_or_audit(self):
        limited = ReconciliationCaseQueue(
            clock=lambda: self.now,
            max_active_per_reviewer=1,
        )
        first = limited.ingest(self._report())[0]
        second = limited.ingest(self._report(batch_id="BATCH-SECOND"))[0]
        limited.assign(first.case_id, "analyst-1", "dispatcher")
        before = limited.get_case(second.case_id)

        with self.assertRaisesRegex(CaseConflictError, "active case limit"):
            limited.assign(second.case_id, "analyst-1", "dispatcher")

        after = limited.get_case(second.case_id)
        self.assertEqual(before.version, after.version)
        self.assertEqual(before.audit_events, after.audit_events)
        self.assertEqual(CaseStatus.OPEN, after.status)


if __name__ == "__main__":
    unittest.main()
