# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
from enum import Enum
from hashlib import sha256
import json
import threading
from typing import Callable, Iterable, Mapping

from risk_compliance_orchestrator import (
    DecisionReason,
    FinalDecision,
    RiskAssessment,
    RiskBatchReport,
)


_ZERO_DIGEST = "0" * 64
_MAXIMUM_TEXT_LENGTH = 256
_MAXIMUM_NOTE_LENGTH = 1000
_MAXIMUM_FACTORS = 100
_MAXIMUM_BATCH_SIZE = 50_000
_UNSET = object()


class ReviewStatus(Enum):
    QUEUED = "QUEUED"
    ASSIGNED = "ASSIGNED"
    IN_REVIEW = "IN_REVIEW"
    APPROVED = "APPROVED"
    DECLINED = "DECLINED"
    ESCALATED = "ESCALATED"


class ReviewPriority(Enum):
    CRITICAL = "CRITICAL"
    HIGH = "HIGH"
    STANDARD = "STANDARD"


class ReviewOutcome(Enum):
    APPROVE = "APPROVE"
    DECLINE = "DECLINE"


class ReviewAction(Enum):
    CREATED = "CREATED"
    ASSIGNED = "ASSIGNED"
    STARTED = "STARTED"
    RELEASED = "RELEASED"
    REASSIGNED = "REASSIGNED"
    APPROVED = "APPROVED"
    DECLINED = "DECLINED"
    ESCALATED = "ESCALATED"
    SLA_ESCALATED = "SLA_ESCALATED"
    ESCALATION_RESOLVED = "ESCALATION_RESOLVED"


class ReviewConflictError(RuntimeError):
    pass


class AuditIntegrityError(RuntimeError):
    pass


@dataclass(frozen=True)
class ReviewAuditEvent:
    sequence: int
    action: ReviewAction
    actor_id: str
    occurred_at: datetime
    from_status: ReviewStatus | None
    to_status: ReviewStatus
    reviewer_id: str | None
    second_reviewer_id: str | None
    note: str
    previous_digest: str
    digest: str

    def as_dict(self) -> dict[str, object]:
        return {
            "sequence": self.sequence,
            "action": self.action.value,
            "actorId": self.actor_id,
            "occurredAt": self.occurred_at.astimezone(timezone.utc).isoformat(),
            "fromStatus": (
                None if self.from_status is None else self.from_status.value
            ),
            "toStatus": self.to_status.value,
            "reviewerId": self.reviewer_id,
            "secondReviewerId": self.second_reviewer_id,
            "note": self.note,
            "previousDigest": self.previous_digest,
            "digest": self.digest,
        }


@dataclass(frozen=True)
class ManualReviewCase:
    case_id: str
    transaction_id: str
    status: ReviewStatus
    priority: ReviewPriority
    score: int
    reason: DecisionReason
    factors: tuple[str, ...]
    alert_types: tuple[str, ...]
    created_at: datetime
    due_at: datetime
    reviewer_id: str | None
    version: int
    assessment_digest: str
    audit_events: tuple[ReviewAuditEvent, ...]

    @property
    def terminal(self) -> bool:
        return self.status in {ReviewStatus.APPROVED, ReviewStatus.DECLINED}

    def as_dict(self) -> dict[str, object]:
        return {
            "caseId": self.case_id,
            "transactionId": self.transaction_id,
            "status": self.status.value,
            "priority": self.priority.value,
            "score": self.score,
            "reason": self.reason.value,
            "factors": list(self.factors),
            "alertTypes": list(self.alert_types),
            "createdAt": self.created_at.astimezone(timezone.utc).isoformat(),
            "dueAt": self.due_at.astimezone(timezone.utc).isoformat(),
            "reviewerId": self.reviewer_id,
            "version": self.version,
            "assessmentDigest": self.assessment_digest,
            "auditEvents": [event.as_dict() for event in self.audit_events],
        }


@dataclass(frozen=True)
class ReviewQueueSummary:
    total_cases: int
    queued_count: int
    assigned_count: int
    in_review_count: int
    approved_count: int
    declined_count: int
    escalated_count: int
    overdue_count: int
    critical_count: int
    high_count: int
    standard_count: int

    def as_dict(self) -> dict[str, int]:
        return {
            "totalCases": self.total_cases,
            "queued": self.queued_count,
            "assigned": self.assigned_count,
            "inReview": self.in_review_count,
            "approved": self.approved_count,
            "declined": self.declined_count,
            "escalated": self.escalated_count,
            "overdue": self.overdue_count,
            "critical": self.critical_count,
            "high": self.high_count,
            "standard": self.standard_count,
        }


@dataclass
class _ReviewState:
    case_id: str
    transaction_id: str
    status: ReviewStatus
    priority: ReviewPriority
    score: int
    reason: DecisionReason
    factors: tuple[str, ...]
    alert_types: tuple[str, ...]
    created_at: datetime
    due_at: datetime
    reviewer_id: str | None
    version: int
    assessment_digest: str
    audit_events: tuple[ReviewAuditEvent, ...]


class ManualReviewQueue:
    DEFAULT_SLAS = {
        ReviewPriority.CRITICAL: timedelta(minutes=15),
        ReviewPriority.HIGH: timedelta(hours=1),
        ReviewPriority.STANDARD: timedelta(hours=4),
    }
    _PRIORITY_ORDER = {
        ReviewPriority.CRITICAL: 0,
        ReviewPriority.HIGH: 1,
        ReviewPriority.STANDARD: 2,
    }
    _ACTIVE_STATUSES = {
        ReviewStatus.QUEUED,
        ReviewStatus.ASSIGNED,
        ReviewStatus.IN_REVIEW,
        ReviewStatus.ESCALATED,
    }
    _TRANSITIONS = {
        ReviewStatus.QUEUED: {
            ReviewStatus.ASSIGNED,
            ReviewStatus.ESCALATED,
        },
        ReviewStatus.ASSIGNED: {
            ReviewStatus.QUEUED,
            ReviewStatus.IN_REVIEW,
            ReviewStatus.ASSIGNED,
            ReviewStatus.ESCALATED,
        },
        ReviewStatus.IN_REVIEW: {
            ReviewStatus.QUEUED,
            ReviewStatus.ASSIGNED,
            ReviewStatus.APPROVED,
            ReviewStatus.DECLINED,
            ReviewStatus.ESCALATED,
        },
        ReviewStatus.ESCALATED: {
            ReviewStatus.APPROVED,
            ReviewStatus.DECLINED,
        },
        ReviewStatus.APPROVED: set(),
        ReviewStatus.DECLINED: set(),
    }

    def __init__(
        self,
        *,
        clock: Callable[[], datetime] | None = None,
        slas: Mapping[ReviewPriority, timedelta] | None = None,
        supervisor_ids: Iterable[str] = (),
        max_cases: int = _MAXIMUM_BATCH_SIZE,
        max_active_per_reviewer: int = 100,
    ):
        self._clock = clock or (lambda: datetime.now(timezone.utc))
        self._slas = self._validate_slas(slas)
        self._supervisors = self._unique_ids(supervisor_ids, "supervisor_ids")
        self._max_cases = self._positive_integer(max_cases, "max_cases")
        if self._max_cases > _MAXIMUM_BATCH_SIZE:
            raise ValueError(
                f"max_cases cannot exceed {_MAXIMUM_BATCH_SIZE}"
            )
        self._max_active_per_reviewer = self._positive_integer(
            max_active_per_reviewer,
            "max_active_per_reviewer",
        )
        self._cases: dict[str, _ReviewState] = {}
        self._case_by_transaction: dict[str, str] = {}
        self._lock = threading.RLock()

    def enqueue(self, assessment: RiskAssessment) -> ManualReviewCase:
        return self.enqueue_many((assessment,))[0]

    def enqueue_many(
        self,
        assessments: Iterable[RiskAssessment],
    ) -> tuple[ManualReviewCase, ...]:
        prepared = self._prepare_assessments(assessments)
        unique_by_transaction = {}
        for item in prepared:
            previous = unique_by_transaction.get(item["transaction_id"])
            if previous is not None and previous["assessment_digest"] != item[
                "assessment_digest"
            ]:
                raise ReviewConflictError(
                    "a batch contains conflicting assessments for one transaction"
                )
            unique_by_transaction[item["transaction_id"]] = item

        with self._lock:
            new_items = []
            for transaction_id, item in unique_by_transaction.items():
                existing_case_id = self._case_by_transaction.get(transaction_id)
                if existing_case_id is None:
                    new_items.append(item)
                    continue
                existing = self._cases[existing_case_id]
                if existing.assessment_digest != item["assessment_digest"]:
                    raise ReviewConflictError(
                        f"transaction {transaction_id} already has another assessment"
                    )
            if len(self._cases) + len(new_items) > self._max_cases:
                raise OverflowError("manual review queue capacity would be exceeded")

            now = self._now()
            for item in new_items:
                state = self._new_state(item, now)
                self._cases[state.case_id] = state
                self._case_by_transaction[state.transaction_id] = state.case_id

            return tuple(
                self._snapshot(
                    self._cases[
                        self._case_by_transaction[item["transaction_id"]]
                    ]
                )
                for item in prepared
            )

    def enqueue_report(self, report: RiskBatchReport) -> tuple[ManualReviewCase, ...]:
        if not isinstance(report, RiskBatchReport):
            raise TypeError("report must be a RiskBatchReport")
        return self.enqueue_many(
            assessment
            for assessment in report.assessments
            if assessment.decision is FinalDecision.REVIEW
        )

    def enqueue_pix_med_reconciliation(
        self,
        reconciliation: Mapping[str, object],
    ) -> ManualReviewCase | None:
        if not isinstance(reconciliation, Mapping):
            raise TypeError("reconciliation must be a mapping")
        status = reconciliation.get("status")
        reconciled = reconciliation.get("reconciled")
        if status == "RECONCILED" and reconciled is True:
            return None
        if status != "DIVERGENT" or reconciled is not False:
            raise ValueError("PIX MED reconciliation status is invalid")

        submission_id = self._required_text(
            reconciliation.get("submissionId"),
            "submissionId",
        )
        reconciliation_id = self._required_text(
            reconciliation.get("reconciliationId"),
            "reconciliationId",
        )
        source_digest = reconciliation.get("sourceDigest")
        input_digest = reconciliation.get("inputDigest")
        for field, digest in (
            ("sourceDigest", source_digest),
            ("inputDigest", input_digest),
        ):
            if (
                not isinstance(digest, str)
                or len(digest) != 64
                or any(character not in "0123456789abcdef" for character in digest)
            ):
                raise ValueError(f"{field} must be a lowercase SHA-256 digest")

        expected_count = reconciliation.get("expectedCount")
        if expected_count is not None and (
            isinstance(expected_count, bool)
            or not isinstance(expected_count, int)
            or expected_count < 0
        ):
            raise ValueError("expectedCount must be a non-negative integer or null")
        observed_count = reconciliation.get("observedCount")
        if (
            isinstance(observed_count, bool)
            or not isinstance(observed_count, int)
            or observed_count < 0
        ):
            raise ValueError("observedCount must be a non-negative integer")
        expected_volume = self._reconciliation_money(
            reconciliation.get("expectedVolume"),
            "expectedVolume",
        )
        observed_volume = self._reconciliation_money(
            reconciliation.get("observedVolume"),
            "observedVolume",
        )
        variance = self._reconciliation_money(
            reconciliation.get("netVariance"),
            "netVariance",
            allow_negative=True,
        )
        if variance != expected_volume - observed_volume:
            raise ValueError("PIX MED reconciliation variance does not match its volumes")
        if (
            (expected_count is not None and expected_count == observed_count)
            and variance == 0
        ):
            raise ValueError("PIX MED reconciliation is not actually divergent")
        factors = [
            "PIX_MED_REFUND_RECONCILIATION",
            f"PIX_MED_EXPECTED_COUNT_{expected_count if expected_count is not None else 'LEGACY'}",
            f"PIX_MED_OBSERVED_COUNT_{observed_count}",
            f"PIX_MED_EXPECTED_VOLUME_{expected_volume:.2f}",
            f"PIX_MED_OBSERVED_VOLUME_{observed_volume:.2f}",
            f"PIX_MED_SOURCE_{source_digest[:16]}",
            f"PIX_MED_INPUT_{input_digest[:16]}",
        ]
        alert_types = ["PIX_MED_RECONCILIATION"]
        if expected_count is not None and expected_count != observed_count:
            alert_types.append("PIX_MED_COUNT_MISMATCH")
        if variance != 0:
            alert_types.append("PIX_MED_VOLUME_MISMATCH")
        assessment = RiskAssessment(
            f"pix-med-refund:{submission_id}",
            FinalDecision.REVIEW,
            550,
            DecisionReason.FRAUD_REVIEW,
            tuple(factors),
            tuple(alert_types),
        )
        return self.enqueue(assessment)

    def get_case(self, case_id: str) -> ManualReviewCase:
        normalized = self._required_text(case_id, "case_id")
        with self._lock:
            state = self._cases.get(normalized)
            if state is None:
                raise LookupError(f"review case {normalized} was not found")
            return self._snapshot(state)

    def find_transaction(self, transaction_id: str) -> ManualReviewCase | None:
        normalized = self._required_text(transaction_id, "transaction_id")
        with self._lock:
            case_id = self._case_by_transaction.get(normalized)
            if case_id is None:
                return None
            return self._snapshot(self._cases[case_id])

    def list_cases(
        self,
        *,
        statuses: Iterable[ReviewStatus] | None = None,
        reviewer_id: str | None = None,
        priority: ReviewPriority | None = None,
        limit: int = 100,
    ) -> tuple[ManualReviewCase, ...]:
        normalized_statuses = self._statuses(statuses)
        normalized_reviewer = (
            None
            if reviewer_id is None
            else self._required_text(reviewer_id, "reviewer_id")
        )
        if priority is not None and not isinstance(priority, ReviewPriority):
            raise TypeError("priority must be a ReviewPriority")
        bounded_limit = self._positive_integer(limit, "limit")
        if bounded_limit > 500:
            raise ValueError("limit cannot exceed 500")
        with self._lock:
            states = [
                state
                for state in self._cases.values()
                if (normalized_statuses is None or state.status in normalized_statuses)
                and (normalized_reviewer is None
                     or state.reviewer_id == normalized_reviewer)
                and (priority is None or state.priority is priority)
            ]
            states.sort(key=self._sort_key)
            return tuple(
                self._snapshot(state)
                for state in states[:bounded_limit]
            )

    def claim_next(self, reviewer_id: str) -> ManualReviewCase | None:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        with self._lock:
            self._assert_reviewer_capacity(reviewer)
            queued = [
                state
                for state in self._cases.values()
                if state.status is ReviewStatus.QUEUED
            ]
            if not queued:
                return None
            queued.sort(key=self._sort_key)
            state = queued[0]
            self._transition(
                state,
                ReviewAction.ASSIGNED,
                ReviewStatus.ASSIGNED,
                reviewer,
                "",
                reviewer,
            )
            return self._snapshot(state)

    def assign(
        self,
        case_id: str,
        reviewer_id: str,
        actor_id: str,
        *,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        actor = self._required_text(actor_id, "actor_id")
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {ReviewStatus.QUEUED})
            self._assert_reviewer_capacity(reviewer)
            self._transition(
                state,
                ReviewAction.ASSIGNED,
                ReviewStatus.ASSIGNED,
                actor,
                "",
                reviewer,
            )
            return self._snapshot(state)

    def start_review(
        self,
        case_id: str,
        reviewer_id: str,
        *,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {ReviewStatus.ASSIGNED})
            self._require_owner(state, reviewer)
            self._transition(
                state,
                ReviewAction.STARTED,
                ReviewStatus.IN_REVIEW,
                reviewer,
                "",
                reviewer,
            )
            return self._snapshot(state)

    def release(
        self,
        case_id: str,
        reviewer_id: str,
        reason: str,
        *,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        note = self._required_note(reason)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(
                state,
                {ReviewStatus.ASSIGNED, ReviewStatus.IN_REVIEW},
            )
            self._require_owner(state, reviewer)
            self._transition(
                state,
                ReviewAction.RELEASED,
                ReviewStatus.QUEUED,
                reviewer,
                note,
                None,
            )
            return self._snapshot(state)

    def reassign(
        self,
        case_id: str,
        supervisor_id: str,
        reviewer_id: str,
        reason: str,
        *,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        supervisor = self._require_supervisor(supervisor_id)
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        note = self._required_note(reason)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(
                state,
                {ReviewStatus.ASSIGNED, ReviewStatus.IN_REVIEW},
            )
            self._assert_reviewer_capacity(reviewer, state.case_id)
            self._transition(
                state,
                ReviewAction.REASSIGNED,
                ReviewStatus.ASSIGNED,
                supervisor,
                note,
                reviewer,
            )
            return self._snapshot(state)

    def approve(
        self,
        case_id: str,
        reviewer_id: str,
        note: str,
        *,
        second_reviewer_id: str | None = None,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        return self._decide(
            case_id,
            reviewer_id,
            ReviewOutcome.APPROVE,
            note,
            second_reviewer_id,
            expected_version,
        )

    def decline(
        self,
        case_id: str,
        reviewer_id: str,
        note: str,
        *,
        second_reviewer_id: str | None = None,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        return self._decide(
            case_id,
            reviewer_id,
            ReviewOutcome.DECLINE,
            note,
            second_reviewer_id,
            expected_version,
        )

    def escalate(
        self,
        case_id: str,
        actor_id: str,
        reason: str,
        *,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        actor = self._required_text(actor_id, "actor_id")
        note = self._required_note(reason)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(
                state,
                {ReviewStatus.ASSIGNED, ReviewStatus.IN_REVIEW},
            )
            self._require_owner_or_supervisor(state, actor)
            self._transition(
                state,
                ReviewAction.ESCALATED,
                ReviewStatus.ESCALATED,
                actor,
                note,
                None,
            )
            return self._snapshot(state)

    def resolve_escalation(
        self,
        case_id: str,
        supervisor_id: str,
        outcome: ReviewOutcome,
        note: str,
        *,
        second_reviewer_id: str | None = None,
        expected_version: int | None = None,
    ) -> ManualReviewCase:
        supervisor = self._require_supervisor(supervisor_id)
        return self._finalize(
            case_id,
            supervisor,
            outcome,
            self._required_note(note),
            second_reviewer_id,
            expected_version,
            {ReviewStatus.ESCALATED},
            True,
        )

    def escalate_overdue(self) -> tuple[ManualReviewCase, ...]:
        with self._lock:
            now = self._now()
            overdue = [
                state
                for state in self._cases.values()
                if state.status in {
                    ReviewStatus.QUEUED,
                    ReviewStatus.ASSIGNED,
                    ReviewStatus.IN_REVIEW,
                }
                and state.due_at <= now
            ]
            overdue.sort(key=self._sort_key)
            for state in overdue:
                self._transition(
                    state,
                    ReviewAction.SLA_ESCALATED,
                    ReviewStatus.ESCALATED,
                    "sla-monitor",
                    "REVIEW_SLA_EXCEEDED",
                    None,
                    occurred_at=now,
                )
            return tuple(self._snapshot(state) for state in overdue)

    def summary(self) -> ReviewQueueSummary:
        with self._lock:
            now = self._now()
            statuses = CounterStatus(state.status for state in self._cases.values())
            priorities = CounterPriority(
                state.priority for state in self._cases.values()
            )
            overdue = sum(
                state.status in self._ACTIVE_STATUSES and state.due_at <= now
                for state in self._cases.values()
            )
            return ReviewQueueSummary(
                len(self._cases),
                statuses[ReviewStatus.QUEUED],
                statuses[ReviewStatus.ASSIGNED],
                statuses[ReviewStatus.IN_REVIEW],
                statuses[ReviewStatus.APPROVED],
                statuses[ReviewStatus.DECLINED],
                statuses[ReviewStatus.ESCALATED],
                overdue,
                priorities[ReviewPriority.CRITICAL],
                priorities[ReviewPriority.HIGH],
                priorities[ReviewPriority.STANDARD],
            )

    def export_json(self) -> str:
        with self._lock:
            states = sorted(
                self._cases.values(),
                key=lambda state: state.case_id,
            )
            cases = [self._snapshot(state).as_dict() for state in states]
            audit_material = [
                (state.case_id, state.audit_events[-1].digest)
                for state in states
            ]
            audit_digest = self._digest_json(audit_material)
            payload = {
                "schemaVersion": "1.0",
                "summary": self.summary().as_dict(),
                "auditDigest": audit_digest,
                "cases": cases,
            }
        return json.dumps(
            payload,
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        )

    def verify_audit(self, case_id: str) -> bool:
        with self._lock:
            state = self._case(case_id)
            previous_digest = _ZERO_DIGEST
            previous_status = None
            for expected_sequence, event in enumerate(state.audit_events, start=1):
                if event.sequence != expected_sequence:
                    raise AuditIntegrityError("audit event sequence is invalid")
                if event.previous_digest != previous_digest:
                    raise AuditIntegrityError("audit previous digest does not match")
                if event.from_status is not previous_status:
                    raise AuditIntegrityError("audit transition origin does not match")
                if event.to_status not in self._transitions_for(previous_status):
                    raise AuditIntegrityError("audit contains an invalid status transition")
                expected_digest = self._event_digest(
                    event.sequence,
                    event.action,
                    event.actor_id,
                    event.occurred_at,
                    event.from_status,
                    event.to_status,
                    event.reviewer_id,
                    event.note,
                    previous_digest,
                    event.second_reviewer_id,
                )
                if event.digest != expected_digest:
                    raise AuditIntegrityError("audit event digest does not match")
                previous_status = event.to_status
                previous_digest = event.digest
            if previous_status is not state.status:
                raise AuditIntegrityError("audit final status does not match case")
            if not state.audit_events:
                raise AuditIntegrityError("case has no audit events")
            return True

    def _decide(
        self,
        case_id: str,
        reviewer_id: str,
        outcome: ReviewOutcome,
        note: str,
        second_reviewer_id: str | None,
        expected_version: int | None,
    ) -> ManualReviewCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        normalized_note = self._required_note(note)
        return self._finalize(
            case_id,
            reviewer,
            outcome,
            normalized_note,
            second_reviewer_id,
            expected_version,
            {ReviewStatus.IN_REVIEW},
            False,
        )

    def _finalize(
        self,
        case_id: str,
        actor_id: str,
        outcome: ReviewOutcome,
        note: str,
        second_reviewer_id: str | None,
        expected_version: int | None,
        allowed_statuses: set[ReviewStatus],
        supervisor_resolved: bool,
    ) -> ManualReviewCase:
        if not isinstance(outcome, ReviewOutcome):
            raise TypeError("outcome must be a ReviewOutcome")
        second_reviewer = (
            None
            if second_reviewer_id is None
            else self._required_text(second_reviewer_id, "second_reviewer_id")
        )
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, allowed_statuses)
            if not supervisor_resolved:
                self._require_owner(state, actor_id)
            if state.priority is ReviewPriority.CRITICAL:
                if second_reviewer is None:
                    raise PermissionError(
                        "critical review decisions require a second supervisor"
                    )
                if second_reviewer == actor_id or second_reviewer not in self._supervisors:
                    raise PermissionError(
                        "critical review decisions require a distinct supervisor"
                    )
            elif second_reviewer is not None and second_reviewer == actor_id:
                raise ValueError("second reviewer must differ from the acting reviewer")

            target = (
                ReviewStatus.APPROVED
                if outcome is ReviewOutcome.APPROVE
                else ReviewStatus.DECLINED
            )
            action = (
                ReviewAction.APPROVED
                if outcome is ReviewOutcome.APPROVE
                else ReviewAction.DECLINED
            )
            self._transition(
                state,
                action,
                target,
                actor_id,
                note,
                None,
                second_reviewer=second_reviewer,
            )
            return self._snapshot(state)

    def _prepare_assessments(
        self,
        assessments: Iterable[RiskAssessment],
    ) -> tuple[dict[str, object], ...]:
        if assessments is None:
            raise ValueError("assessments are required")
        try:
            iterator = iter(assessments)
        except TypeError:
            raise TypeError("assessments must be iterable") from None
        prepared = []
        seen = {}
        for row_number, assessment in enumerate(iterator, start=1):
            if row_number > self._max_cases:
                raise OverflowError("assessment batch exceeds queue capacity")
            normalized = self._normalize_assessment(assessment, row_number)
            transaction_id = normalized["transaction_id"]
            previous = seen.get(transaction_id)
            if previous is not None and previous != normalized["assessment_digest"]:
                raise ReviewConflictError(
                    f"assessment batch contains conflicting transaction {transaction_id}"
                )
            seen[transaction_id] = normalized["assessment_digest"]
            prepared.append(normalized)
        return tuple(prepared)

    def _normalize_assessment(
        self,
        assessment: RiskAssessment,
        row_number: int,
    ) -> dict[str, object]:
        if not isinstance(assessment, RiskAssessment):
            raise TypeError(f"assessment {row_number} must be a RiskAssessment")
        transaction_id = self._required_text(
            assessment.transaction_id,
            "transaction_id",
        )
        if transaction_id != assessment.transaction_id:
            raise ValueError("transaction_id must be canonical")
        if assessment.decision is not FinalDecision.REVIEW:
            raise ValueError("only REVIEW assessments can enter the manual queue")
        if (
            isinstance(assessment.score, bool)
            or not isinstance(assessment.score, int)
            or not 0 <= assessment.score <= 1000
        ):
            raise ValueError("assessment score must be an integer from zero to one thousand")
        if not isinstance(assessment.reason, DecisionReason):
            raise TypeError("assessment reason must be a DecisionReason")
        factors = self._labels(assessment.factors, "factors")
        alert_types = self._labels(assessment.alert_types, "alert_types")
        canonical_assessment = {
            "transactionId": transaction_id,
            "decision": assessment.decision.value,
            "score": assessment.score,
            "reason": assessment.reason.value,
            "factors": factors,
            "alertTypes": alert_types,
        }
        assessment_digest = self._digest_json(canonical_assessment)
        return {
            "transaction_id": transaction_id,
            "score": assessment.score,
            "reason": assessment.reason,
            "factors": factors,
            "alert_types": alert_types,
            "assessment_digest": assessment_digest,
            "priority": self._priority(assessment.score, alert_types),
        }

    def _reconciliation_money(
        self,
        value: object,
        field: str,
        *,
        allow_negative: bool = False,
    ) -> Decimal:
        if isinstance(value, bool) or isinstance(value, float):
            raise ValueError(f"{field} must not use binary floating-point")
        try:
            amount = value if isinstance(value, Decimal) else Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"{field} must be a valid amount") from None
        if (
            not amount.is_finite()
            or (not allow_negative and amount < 0)
            or amount.as_tuple().exponent < -2
            or len(amount.as_tuple().digits) > 18
        ):
            raise ValueError(f"{field} is outside the supported money range")
        return amount.quantize(Decimal("0.01"))

    def _labels(self, values: tuple[str, ...], field: str) -> tuple[str, ...]:
        if not isinstance(values, (tuple, list)):
            raise ValueError(f"{field} must be a list or tuple")
        if len(values) > _MAXIMUM_FACTORS:
            raise ValueError(f"{field} exceed the maximum supported count")
        normalized = []
        seen = set()
        for value in values:
            label = self._required_text(value, field)
            if len(label) > _MAXIMUM_TEXT_LENGTH:
                raise ValueError(f"{field} entries exceed the maximum length")
            if label in seen:
                raise ValueError(f"{field} entries must be unique")
            seen.add(label)
            normalized.append(label)
        return tuple(sorted(normalized))

    def _priority(
        self,
        score: int,
        alert_types: tuple[str, ...],
    ) -> ReviewPriority:
        if score >= 500 or "RESTRICTED_PARTY_MATCH" in alert_types:
            return ReviewPriority.CRITICAL
        if score >= 400 or alert_types:
            return ReviewPriority.HIGH
        return ReviewPriority.STANDARD

    def _new_state(
        self,
        item: Mapping[str, object],
        now: datetime,
    ) -> _ReviewState:
        transaction_id = item["transaction_id"]
        case_id = "review-" + sha256(
            f"risk-review-v1\0{transaction_id}".encode("utf-8")
        ).hexdigest()
        priority = item["priority"]
        state = _ReviewState(
            case_id,
            transaction_id,
            ReviewStatus.QUEUED,
            priority,
            item["score"],
            item["reason"],
            item["factors"],
            item["alert_types"],
            now,
            now + self._slas[priority],
            None,
            0,
            item["assessment_digest"],
            (),
        )
        self._transition(
            state,
            ReviewAction.CREATED,
            ReviewStatus.QUEUED,
            "risk-engine",
            "",
            None,
            from_status=None,
            occurred_at=now,
        )
        return state

    def _transition(
        self,
        state: _ReviewState,
        action: ReviewAction,
        target: ReviewStatus,
        actor_id: str,
        note: str,
        reviewer_id: str | None,
        *,
        from_status: ReviewStatus | None | object = _UNSET,
        occurred_at: datetime | None = None,
        second_reviewer: str | None = None,
    ) -> None:
        current = state.status if from_status is _UNSET else from_status
        if current is not None and not isinstance(current, ReviewStatus):
            raise TypeError("from_status must be a ReviewStatus or None")
        if target not in self._transitions_for(current):
            raise ReviewConflictError(
                f"transition from {current.value if current else 'NONE'} "
                f"to {target.value} is not allowed"
            )
        moment = self._normalize_time(occurred_at) if occurred_at else self._now()
        normalized_actor = self._required_text(actor_id, "actor_id")
        normalized_note = self._optional_note(note)
        sequence = len(state.audit_events) + 1
        previous_digest = (
            state.audit_events[-1].digest
            if state.audit_events
            else _ZERO_DIGEST
        )
        digest = self._event_digest(
            sequence,
            action,
            normalized_actor,
            moment,
            current,
            target,
            reviewer_id,
            normalized_note,
            previous_digest,
            second_reviewer,
        )
        event = ReviewAuditEvent(
            sequence,
            action,
            normalized_actor,
            moment,
            current,
            target,
            reviewer_id,
            second_reviewer,
            normalized_note,
            previous_digest,
            digest,
        )
        state.status = target
        state.reviewer_id = reviewer_id
        state.version += 1
        state.audit_events = state.audit_events + (event,)

    def _event_digest(
        self,
        sequence: int,
        action: ReviewAction,
        actor_id: str,
        occurred_at: datetime,
        from_status: ReviewStatus | None,
        to_status: ReviewStatus,
        reviewer_id: str | None,
        note: str,
        previous_digest: str,
        second_reviewer: str | None = None,
    ) -> str:
        canonical = json.dumps(
            {
                "sequence": sequence,
                "action": action.value,
                "actorId": actor_id,
                "occurredAt": occurred_at.astimezone(timezone.utc).isoformat(),
                "fromStatus": None if from_status is None else from_status.value,
                "toStatus": to_status.value,
                "reviewerId": reviewer_id,
                "note": note,
                "previousDigest": previous_digest,
                "secondReviewerId": second_reviewer,
            },
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return sha256(canonical).hexdigest()

    def _snapshot(self, state: _ReviewState) -> ManualReviewCase:
        return ManualReviewCase(
            state.case_id,
            state.transaction_id,
            state.status,
            state.priority,
            state.score,
            state.reason,
            tuple(state.factors),
            tuple(state.alert_types),
            state.created_at,
            state.due_at,
            state.reviewer_id,
            state.version,
            state.assessment_digest,
            tuple(state.audit_events),
        )

    def _sort_key(self, state: _ReviewState) -> tuple[object, ...]:
        return (
            self._PRIORITY_ORDER[state.priority],
            state.due_at,
            state.created_at,
            state.case_id,
        )

    def _assert_reviewer_capacity(
        self,
        reviewer_id: str,
        excluding_case_id: str | None = None,
    ) -> None:
        active = sum(
            state.reviewer_id == reviewer_id
            and state.case_id != excluding_case_id
            and state.status in {ReviewStatus.ASSIGNED, ReviewStatus.IN_REVIEW}
            for state in self._cases.values()
        )
        if active >= self._max_active_per_reviewer:
            raise ReviewConflictError(
                f"reviewer {reviewer_id} has reached the active case limit"
            )

    def _case(self, case_id: str) -> _ReviewState:
        normalized = self._required_text(case_id, "case_id")
        state = self._cases.get(normalized)
        if state is None:
            raise LookupError(f"review case {normalized} was not found")
        return state

    def _require_status(
        self,
        state: _ReviewState,
        allowed: set[ReviewStatus],
    ) -> None:
        if state.status not in allowed:
            raise ReviewConflictError(
                f"case {state.case_id} is {state.status.value}"
            )

    def _require_owner(self, state: _ReviewState, reviewer_id: str) -> None:
        if state.reviewer_id != reviewer_id:
            raise PermissionError("only the assigned reviewer can perform this action")

    def _require_owner_or_supervisor(
        self,
        state: _ReviewState,
        actor_id: str,
    ) -> None:
        if state.reviewer_id != actor_id and actor_id not in self._supervisors:
            raise PermissionError(
                "only the assigned reviewer or a supervisor can escalate a case"
            )

    def _require_supervisor(self, value: str) -> str:
        supervisor = self._required_text(value, "supervisor_id")
        if supervisor not in self._supervisors:
            raise PermissionError("supervisor authorization is required")
        return supervisor

    def _check_version(
        self,
        state: _ReviewState,
        expected_version: int | None,
    ) -> None:
        if expected_version is None:
            return
        if (
            isinstance(expected_version, bool)
            or not isinstance(expected_version, int)
            or expected_version < 0
        ):
            raise ValueError("expected_version must be a non-negative integer")
        if state.version != expected_version:
            raise ReviewConflictError(
                f"case version changed from {expected_version} to {state.version}"
            )

    def _statuses(
        self,
        values: Iterable[ReviewStatus] | None,
    ) -> set[ReviewStatus] | None:
        if values is None:
            return None
        try:
            statuses = tuple(values)
        except TypeError:
            raise TypeError("statuses must be iterable") from None
        if any(not isinstance(status, ReviewStatus) for status in statuses):
            raise TypeError("statuses must contain ReviewStatus values")
        if len(statuses) != len(set(statuses)):
            raise ValueError("statuses must not contain duplicates")
        return set(statuses)

    def _validate_slas(
        self,
        slas: Mapping[ReviewPriority, timedelta] | None,
    ) -> dict[ReviewPriority, timedelta]:
        result = dict(self.DEFAULT_SLAS)
        if slas is None:
            return result
        if not isinstance(slas, Mapping):
            raise TypeError("slas must be a mapping")
        for priority, duration in slas.items():
            if not isinstance(priority, ReviewPriority):
                raise TypeError("sla keys must be ReviewPriority values")
            if not isinstance(duration, timedelta) or duration <= timedelta(0):
                raise ValueError("sla durations must be positive timedeltas")
            result[priority] = duration
        return result

    def _unique_ids(
        self,
        values: Iterable[str],
        field: str,
    ) -> frozenset[str]:
        if values is None:
            raise ValueError(f"{field} are required")
        if isinstance(values, (str, bytes, bytearray)):
            raise TypeError(f"{field} must be an iterable of identifiers")
        try:
            iterator = iter(values)
        except TypeError:
            raise TypeError(f"{field} must be iterable") from None
        normalized = []
        for value in iterator:
            identifier = self._required_text(value, field)
            if len(identifier) > _MAXIMUM_TEXT_LENGTH:
                raise ValueError(f"{field} entry exceeds the maximum length")
            normalized.append(identifier)
        if len(normalized) != len(set(normalized)):
            raise ValueError(f"{field} must be unique")
        return frozenset(normalized)

    def _positive_integer(self, value: int, field: str) -> int:
        if isinstance(value, bool) or not isinstance(value, int) or value < 1:
            raise ValueError(f"{field} must be a positive integer")
        return value

    def _required_text(self, value: object, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        normalized = value.strip()
        if len(normalized) > _MAXIMUM_TEXT_LENGTH:
            raise ValueError(f"{field} exceeds the maximum length")
        return normalized

    def _required_note(self, value: object) -> str:
        note = self._required_text(value, "note")
        if len(note) > _MAXIMUM_NOTE_LENGTH:
            raise ValueError("note exceeds the maximum length")
        if any(ord(character) < 32 and character not in "\t\n" for character in note):
            raise ValueError("note contains unsupported control characters")
        return note

    def _optional_note(self, value: object) -> str:
        if value == "":
            return ""
        return self._required_note(value)

    def _normalize_time(self, value: datetime) -> datetime:
        if not isinstance(value, datetime) or value.tzinfo is None:
            raise ValueError("review event time must be timezone-aware")
        return value.astimezone(timezone.utc)

    def _now(self) -> datetime:
        return self._normalize_time(self._clock())

    def _digest_json(self, value: object) -> str:
        canonical = json.dumps(
            value,
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return sha256(canonical).hexdigest()

    def _transitions_for(
        self,
        status: ReviewStatus | None,
    ) -> set[ReviewStatus]:
        if status is None:
            return {ReviewStatus.QUEUED}
        return self._TRANSITIONS[status]


class CounterStatus(dict[ReviewStatus, int]):
    def __init__(self, values: Iterable[ReviewStatus]):
        super().__init__((status, 0) for status in ReviewStatus)
        for value in values:
            self[value] = self.get(value, 0) + 1


class CounterPriority(dict[ReviewPriority, int]):
    def __init__(self, values: Iterable[ReviewPriority]):
        super().__init__((priority, 0) for priority in ReviewPriority)
        for value in values:
            self[value] = self.get(value, 0) + 1
