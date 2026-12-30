# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from enum import Enum
from hashlib import sha256
import json
import threading
from typing import Callable, Iterable, Mapping

from batch_reconciler import BatchReport
from divergence_analyzer import DivergenceAnalyzer, ReconciliationAlert


_ZERO_DIGEST = "0" * 64
_MAXIMUM_TEXT_LENGTH = 256
_MAXIMUM_NOTE_LENGTH = 1000
_MAXIMUM_CASES = 100_000
_MAXIMUM_EVIDENCE_PER_CASE = 100
_MAXIMUM_LIST_SIZE = 500
_UNSET = object()


class CaseStatus(Enum):
    OPEN = "OPEN"
    ASSIGNED = "ASSIGNED"
    INVESTIGATING = "INVESTIGATING"
    ESCALATED = "ESCALATED"
    RESOLVED = "RESOLVED"
    ACCEPTED = "ACCEPTED"


class CasePriority(Enum):
    CRITICAL = "CRITICAL"
    HIGH = "HIGH"
    MEDIUM = "MEDIUM"


class CaseDisposition(Enum):
    INTERNAL_CORRECTION = "INTERNAL_CORRECTION"
    BANK_CONFIRMED = "BANK_CONFIRMED"
    DUPLICATE_CONFIRMED = "DUPLICATE_CONFIRMED"
    REPLAY_REQUESTED = "REPLAY_REQUESTED"
    ACCEPTED_VARIANCE = "ACCEPTED_VARIANCE"


class CaseAction(Enum):
    OPENED = "OPENED"
    ASSIGNED = "ASSIGNED"
    STARTED = "STARTED"
    EVIDENCE_ADDED = "EVIDENCE_ADDED"
    RELEASED = "RELEASED"
    REASSIGNED = "REASSIGNED"
    ESCALATED = "ESCALATED"
    SLA_ESCALATED = "SLA_ESCALATED"
    RESOLVED = "RESOLVED"
    ACCEPTED = "ACCEPTED"
    REOPENED = "REOPENED"


class CaseConflictError(RuntimeError):
    pass


class AuditIntegrityError(RuntimeError):
    pass


@dataclass(frozen=True)
class EvidenceReference:
    evidence_id: str
    category: str
    reference: str
    added_by: str
    added_at: datetime
    note: str

    def as_dict(self) -> dict[str, object]:
        return {
            "evidenceId": self.evidence_id,
            "category": self.category,
            "reference": self.reference,
            "addedBy": self.added_by,
            "addedAt": self.added_at.astimezone(timezone.utc).isoformat(),
            "note": self.note,
        }


@dataclass(frozen=True)
class CaseAuditEvent:
    sequence: int
    action: CaseAction
    actor_id: str
    occurred_at: datetime
    from_status: CaseStatus | None
    to_status: CaseStatus
    reviewer_id: str | None
    disposition: CaseDisposition | None
    reference_id: str | None
    note: str
    previous_digest: str
    digest: str

    def as_dict(self) -> dict[str, object]:
        return {
            "sequence": self.sequence,
            "action": self.action.value,
            "actorId": self.actor_id,
            "occurredAt": self.occurred_at.astimezone(timezone.utc).isoformat(),
            "fromStatus": None if self.from_status is None else self.from_status.value,
            "toStatus": self.to_status.value,
            "reviewerId": self.reviewer_id,
            "disposition": (
                None if self.disposition is None else self.disposition.value
            ),
            "referenceId": self.reference_id,
            "note": self.note,
            "previousDigest": self.previous_digest,
            "digest": self.digest,
        }


@dataclass(frozen=True)
class ReconciliationCase:
    case_id: str
    alert_id: str
    batch_id: str
    transaction_id: str
    code: str
    priority: CasePriority
    severity: str
    variance: Decimal
    message: str
    status: CaseStatus
    reviewer_id: str | None
    disposition: CaseDisposition | None
    created_at: datetime
    due_at: datetime
    updated_at: datetime
    version: int
    evidence: tuple[EvidenceReference, ...]
    audit_events: tuple[CaseAuditEvent, ...]

    @property
    def terminal(self) -> bool:
        return self.status in {CaseStatus.RESOLVED, CaseStatus.ACCEPTED}

    def as_dict(self) -> dict[str, object]:
        return {
            "caseId": self.case_id,
            "alertId": self.alert_id,
            "batchId": self.batch_id,
            "transactionId": self.transaction_id,
            "code": self.code,
            "priority": self.priority.value,
            "severity": self.severity,
            "variance": format(self.variance, ".2f"),
            "message": self.message,
            "status": self.status.value,
            "reviewerId": self.reviewer_id,
            "disposition": (
                None if self.disposition is None else self.disposition.value
            ),
            "createdAt": self.created_at.astimezone(timezone.utc).isoformat(),
            "dueAt": self.due_at.astimezone(timezone.utc).isoformat(),
            "updatedAt": self.updated_at.astimezone(timezone.utc).isoformat(),
            "version": self.version,
            "evidence": [item.as_dict() for item in self.evidence],
            "auditEvents": [item.as_dict() for item in self.audit_events],
        }


@dataclass(frozen=True)
class CaseQueueSummary:
    total_cases: int
    open_count: int
    assigned_count: int
    investigating_count: int
    escalated_count: int
    resolved_count: int
    accepted_count: int
    overdue_count: int
    critical_count: int
    high_count: int
    medium_count: int
    total_absolute_variance: Decimal

    def as_dict(self) -> dict[str, object]:
        return {
            "totalCases": self.total_cases,
            "open": self.open_count,
            "assigned": self.assigned_count,
            "investigating": self.investigating_count,
            "escalated": self.escalated_count,
            "resolved": self.resolved_count,
            "accepted": self.accepted_count,
            "overdue": self.overdue_count,
            "critical": self.critical_count,
            "high": self.high_count,
            "medium": self.medium_count,
            "totalAbsoluteVariance": format(self.total_absolute_variance, ".2f"),
        }


@dataclass
class _CaseState:
    case_id: str
    alert_id: str
    batch_id: str
    transaction_id: str
    code: str
    priority: CasePriority
    severity: str
    variance: Decimal
    message: str
    status: CaseStatus
    reviewer_id: str | None
    disposition: CaseDisposition | None
    created_at: datetime
    due_at: datetime
    updated_at: datetime
    version: int
    evidence: tuple[EvidenceReference, ...]
    audit_events: tuple[CaseAuditEvent, ...]


class ReconciliationCaseQueue:
    DEFAULT_SLAS = {
        CasePriority.CRITICAL: timedelta(minutes=15),
        CasePriority.HIGH: timedelta(hours=1),
        CasePriority.MEDIUM: timedelta(hours=4),
    }
    _PRIORITY_ORDER = {
        CasePriority.CRITICAL: 0,
        CasePriority.HIGH: 1,
        CasePriority.MEDIUM: 2,
    }
    _ACTIVE_STATUSES = {
        CaseStatus.OPEN,
        CaseStatus.ASSIGNED,
        CaseStatus.INVESTIGATING,
        CaseStatus.ESCALATED,
    }
    _TRANSITIONS = {
        None: {CaseStatus.OPEN},
        CaseStatus.OPEN: {CaseStatus.ASSIGNED, CaseStatus.ESCALATED},
        CaseStatus.ASSIGNED: {
            CaseStatus.OPEN,
            CaseStatus.INVESTIGATING,
            CaseStatus.ASSIGNED,
            CaseStatus.ESCALATED,
        },
        CaseStatus.INVESTIGATING: {
            CaseStatus.OPEN,
            CaseStatus.ASSIGNED,
            CaseStatus.INVESTIGATING,
            CaseStatus.ESCALATED,
            CaseStatus.RESOLVED,
            CaseStatus.ACCEPTED,
        },
        CaseStatus.ESCALATED: {
            CaseStatus.ASSIGNED,
            CaseStatus.INVESTIGATING,
            CaseStatus.RESOLVED,
            CaseStatus.ACCEPTED,
        },
        CaseStatus.RESOLVED: {CaseStatus.OPEN},
        CaseStatus.ACCEPTED: {CaseStatus.OPEN},
    }

    def __init__(
        self,
        *,
        clock: Callable[[], datetime] | None = None,
        analyzer: DivergenceAnalyzer | None = None,
        supervisor_ids: Iterable[str] = (),
        slas: Mapping[CasePriority, timedelta] | None = None,
        max_cases: int = _MAXIMUM_CASES,
        max_active_per_reviewer: int = 100,
    ):
        self._clock = clock or (lambda: datetime.now(timezone.utc))
        self._analyzer = analyzer or DivergenceAnalyzer()
        if not isinstance(self._analyzer, DivergenceAnalyzer):
            raise TypeError("analyzer must be a DivergenceAnalyzer")
        self._supervisors = self._unique_ids(supervisor_ids, "supervisor_ids")
        self._slas = self._validate_slas(slas)
        self._max_cases = self._positive_integer(max_cases, "max_cases")
        if self._max_cases > _MAXIMUM_CASES:
            raise ValueError(f"max_cases cannot exceed {_MAXIMUM_CASES}")
        self._max_active_per_reviewer = self._positive_integer(
            max_active_per_reviewer,
            "max_active_per_reviewer",
        )
        self._cases: dict[str, _CaseState] = {}
        self._case_by_alert: dict[str, str] = {}
        self._lock = threading.RLock()

    def ingest(self, report: BatchReport) -> tuple[ReconciliationCase, ...]:
        if not isinstance(report, BatchReport):
            raise TypeError("report must be a BatchReport")
        batch_id = self._required_text(report.batch_id, "batch_id")
        reconciliation_id = report.reconciliation_id
        if reconciliation_id is not None:
            reconciliation_id = self._required_text(
                reconciliation_id,
                "reconciliation_id",
            )
        alerts = self._analyzer.analyze(report)
        normalized = tuple(
            self._normalize_alert(batch_id, alert, reconciliation_id)
            for alert in alerts
        )
        seen_ids = set()
        for item in normalized:
            if item["alert_id"] in seen_ids:
                raise CaseConflictError("report produced duplicate alert identifiers")
            seen_ids.add(item["alert_id"])

        with self._lock:
            new_items = []
            for item in normalized:
                existing_id = self._case_by_alert.get(item["alert_id"])
                if existing_id is None:
                    new_items.append(item)
                    continue
                existing = self._cases[existing_id]
                if self._fingerprint(existing) != item["fingerprint"]:
                    raise CaseConflictError(
                        f"alert {item['alert_id']} was ingested with another finding"
                    )
            if len(self._cases) + len(new_items) > self._max_cases:
                raise OverflowError("reconciliation case queue capacity exceeded")
            now = self._now()
            for item in new_items:
                state = self._new_state(item, now)
                self._cases[state.case_id] = state
                self._case_by_alert[state.alert_id] = state.case_id
            return tuple(
                self._snapshot(
                    self._cases[self._case_by_alert[item["alert_id"]]]
                )
                for item in normalized
            )

    def get_case(self, case_id: str) -> ReconciliationCase:
        normalized = self._required_text(case_id, "case_id")
        with self._lock:
            return self._snapshot(self._case(normalized))

    def find_alert(self, alert_id: str) -> ReconciliationCase | None:
        normalized = self._required_text(alert_id, "alert_id")
        with self._lock:
            case_id = self._case_by_alert.get(normalized)
            return None if case_id is None else self._snapshot(self._cases[case_id])

    def list_cases(
        self,
        *,
        statuses: Iterable[CaseStatus] | None = None,
        reviewer_id: str | None = None,
        priority: CasePriority | None = None,
        limit: int = _MAXIMUM_LIST_SIZE,
    ) -> tuple[ReconciliationCase, ...]:
        bounded_limit = self._bounded_limit(limit)
        selected_statuses = self._statuses(statuses)
        normalized_reviewer = (
            None
            if reviewer_id is None
            else self._required_text(reviewer_id, "reviewer_id")
        )
        if priority is not None and not isinstance(priority, CasePriority):
            raise TypeError("priority must be a CasePriority")
        with self._lock:
            states = [
                state
                for state in self._cases.values()
                if (selected_statuses is None or state.status in selected_statuses)
                and (
                    normalized_reviewer is None
                    or state.reviewer_id == normalized_reviewer
                )
                and (priority is None or state.priority is priority)
            ]
            states.sort(key=self._sort_key)
            return tuple(
                self._snapshot(state)
                for state in states[:bounded_limit]
            )

    def claim_next(self, reviewer_id: str) -> ReconciliationCase | None:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        with self._lock:
            self._assert_reviewer_capacity(reviewer)
            candidates = [
                state
                for state in self._cases.values()
                if state.status is CaseStatus.OPEN
            ]
            if not candidates:
                return None
            candidates.sort(key=self._sort_key)
            state = candidates[0]
            self._transition(
                state,
                CaseAction.ASSIGNED,
                CaseStatus.ASSIGNED,
                reviewer,
                reviewer,
                None,
                None,
                "",
            )
            return self._snapshot(state)

    def assign(
        self,
        case_id: str,
        reviewer_id: str,
        actor_id: str,
        *,
        expected_version: int | None = None,
    ) -> ReconciliationCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        actor = self._required_text(actor_id, "actor_id")
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {CaseStatus.OPEN})
            self._assert_reviewer_capacity(reviewer)
            self._transition(
                state,
                CaseAction.ASSIGNED,
                CaseStatus.ASSIGNED,
                actor,
                reviewer,
                None,
                None,
                "",
            )
            return self._snapshot(state)

    def start_investigation(
        self,
        case_id: str,
        reviewer_id: str,
        *,
        expected_version: int | None = None,
    ) -> ReconciliationCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {CaseStatus.ASSIGNED})
            self._require_owner(state, reviewer)
            self._transition(
                state,
                CaseAction.STARTED,
                CaseStatus.INVESTIGATING,
                reviewer,
                reviewer,
                None,
                None,
                "",
            )
            return self._snapshot(state)

    def add_evidence(
        self,
        case_id: str,
        actor_id: str,
        evidence_id: str,
        category: str,
        reference: str,
        note: str,
        *,
        expected_version: int | None = None,
    ) -> ReconciliationCase:
        actor = self._required_text(actor_id, "actor_id")
        normalized_evidence_id = self._required_text(evidence_id, "evidence_id")
        normalized_category = self._required_text(category, "category")
        normalized_reference = self._required_text(reference, "reference")
        normalized_note = self._required_note(note)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {CaseStatus.INVESTIGATING})
            self._require_owner_or_supervisor(state, actor)
            if len(state.evidence) >= _MAXIMUM_EVIDENCE_PER_CASE:
                raise OverflowError("case evidence capacity exceeded")
            if any(
                item.evidence_id == normalized_evidence_id
                for item in state.evidence
            ):
                raise CaseConflictError("evidence_id already exists on this case")
            evidence = EvidenceReference(
                normalized_evidence_id,
                normalized_category,
                normalized_reference,
                actor,
                self._now(),
                normalized_note,
            )
            state.evidence = state.evidence + (evidence,)
            self._transition(
                state,
                CaseAction.EVIDENCE_ADDED,
                CaseStatus.INVESTIGATING,
                actor,
                state.reviewer_id,
                None,
                self._evidence_fingerprint(evidence),
                normalized_note,
            )
            return self._snapshot(state)

    def release(
        self,
        case_id: str,
        reviewer_id: str,
        reason: str,
        *,
        expected_version: int | None = None,
    ) -> ReconciliationCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        note = self._required_note(reason)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(
                state,
                {CaseStatus.ASSIGNED, CaseStatus.INVESTIGATING},
            )
            self._require_owner(state, reviewer)
            self._transition(
                state,
                CaseAction.RELEASED,
                CaseStatus.OPEN,
                reviewer,
                None,
                None,
                None,
                note,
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
    ) -> ReconciliationCase:
        supervisor = self._require_supervisor(supervisor_id)
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        note = self._required_note(reason)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(
                state,
                {
                    CaseStatus.ASSIGNED,
                    CaseStatus.INVESTIGATING,
                    CaseStatus.ESCALATED,
                },
            )
            self._assert_reviewer_capacity(reviewer, state.case_id)
            self._transition(
                state,
                CaseAction.REASSIGNED,
                CaseStatus.ASSIGNED,
                supervisor,
                reviewer,
                None,
                None,
                note,
            )
            return self._snapshot(state)

    def resolve(
        self,
        case_id: str,
        reviewer_id: str,
        disposition: CaseDisposition,
        note: str,
        *,
        expected_version: int | None = None,
    ) -> ReconciliationCase:
        reviewer = self._required_text(reviewer_id, "reviewer_id")
        normalized_note = self._required_note(note)
        if not isinstance(disposition, CaseDisposition):
            raise TypeError("disposition must be a CaseDisposition")
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {CaseStatus.INVESTIGATING})
            self._require_owner(state, reviewer)
            if disposition is CaseDisposition.ACCEPTED_VARIANCE:
                raise ValueError(
                    "accepted variance must be recorded with accept_variance"
                )
            self._transition(
                state,
                CaseAction.RESOLVED,
                CaseStatus.RESOLVED,
                reviewer,
                state.reviewer_id,
                disposition,
                None,
                normalized_note,
            )
            state.disposition = disposition
            return self._snapshot(state)

    def accept_variance(
        self,
        case_id: str,
        supervisor_id: str,
        reason: str,
        *,
        expected_version: int | None = None,
    ) -> ReconciliationCase:
        supervisor = self._require_supervisor(supervisor_id)
        note = self._required_note(reason)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {CaseStatus.INVESTIGATING})
            self._require_owner_or_supervisor(state, supervisor)
            if not state.evidence:
                raise CaseConflictError(
                    "accepted variance requires supporting evidence"
                )
            self._transition(
                state,
                CaseAction.ACCEPTED,
                CaseStatus.ACCEPTED,
                supervisor,
                state.reviewer_id,
                CaseDisposition.ACCEPTED_VARIANCE,
                None,
                note,
            )
            state.disposition = CaseDisposition.ACCEPTED_VARIANCE
            return self._snapshot(state)

    def reopen(
        self,
        case_id: str,
        supervisor_id: str,
        reason: str,
        *,
        expected_version: int | None = None,
    ) -> ReconciliationCase:
        supervisor = self._require_supervisor(supervisor_id)
        note = self._required_note(reason)
        with self._lock:
            state = self._case(case_id)
            self._check_version(state, expected_version)
            self._require_status(state, {CaseStatus.RESOLVED, CaseStatus.ACCEPTED})
            self._transition(
                state,
                CaseAction.REOPENED,
                CaseStatus.OPEN,
                supervisor,
                None,
                None,
                None,
                note,
            )
            state.disposition = None
            return self._snapshot(state)

    def escalate_overdue(self) -> tuple[ReconciliationCase, ...]:
        with self._lock:
            now = self._now()
            overdue = [
                state
                for state in self._cases.values()
                if state.status in self._ACTIVE_STATUSES
                and state.status is not CaseStatus.ESCALATED
                and state.due_at <= now
            ]
            overdue.sort(key=self._sort_key)
            for state in overdue:
                self._transition(
                    state,
                    CaseAction.SLA_ESCALATED,
                    CaseStatus.ESCALATED,
                    "sla-monitor",
                    state.reviewer_id,
                    None,
                    None,
                    "RECONCILIATION_SLA_EXCEEDED",
                    occurred_at=now,
                )
            return tuple(self._snapshot(state) for state in overdue)

    def summary(self) -> CaseQueueSummary:
        with self._lock:
            now = self._now()
            status_counts = {status: 0 for status in CaseStatus}
            priority_counts = {priority: 0 for priority in CasePriority}
            overdue = 0
            variance = Decimal("0.00")
            for state in self._cases.values():
                status_counts[state.status] += 1
                priority_counts[state.priority] += 1
                overdue += (
                    state.status in self._ACTIVE_STATUSES and state.due_at <= now
                )
                variance += abs(state.variance)
            return CaseQueueSummary(
                len(self._cases),
                status_counts[CaseStatus.OPEN],
                status_counts[CaseStatus.ASSIGNED],
                status_counts[CaseStatus.INVESTIGATING],
                status_counts[CaseStatus.ESCALATED],
                status_counts[CaseStatus.RESOLVED],
                status_counts[CaseStatus.ACCEPTED],
                overdue,
                priority_counts[CasePriority.CRITICAL],
                priority_counts[CasePriority.HIGH],
                priority_counts[CasePriority.MEDIUM],
                variance.quantize(Decimal("0.01")),
            )

    def export_json(self) -> str:
        with self._lock:
            states = sorted(
                self._cases.values(),
                key=lambda state: state.case_id,
            )
            payload = {
                "schemaVersion": "1.0",
                "summary": self.summary().as_dict(),
                "cases": [self._snapshot(state).as_dict() for state in states],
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
            for expected_sequence, event in enumerate(
                state.audit_events,
                start=1,
            ):
                if event.sequence != expected_sequence:
                    raise AuditIntegrityError("audit event sequence does not match")
                if event.previous_digest != previous_digest:
                    raise AuditIntegrityError("audit previous digest does not match")
                if event.from_status is not previous_status:
                    raise AuditIntegrityError("audit transition origin does not match")
                if event.to_status not in self._TRANSITIONS[previous_status]:
                    raise AuditIntegrityError("audit transition is not allowed")
                expected_digest = self._event_digest(
                    event.sequence,
                    event.action,
                    event.actor_id,
                    event.occurred_at,
                    event.from_status,
                    event.to_status,
                    event.reviewer_id,
                    event.disposition,
                    event.reference_id,
                    event.note,
                    previous_digest,
                )
                if event.digest != expected_digest:
                    raise AuditIntegrityError("audit event digest does not match")
                previous_status = event.to_status
                previous_digest = event.digest
            if not state.audit_events or previous_status is not state.status:
                raise AuditIntegrityError("audit final status does not match case")
            if (
                state.version != len(state.audit_events)
                or state.updated_at != state.audit_events[-1].occurred_at
                or state.created_at != state.audit_events[0].occurred_at
            ):
                raise AuditIntegrityError("case metadata does not match audit")
            if state.audit_events[0].reference_id != self._opening_fingerprint(state):
                raise AuditIntegrityError("opening case data does not match audit")
            evidence_digests = {
                self._evidence_fingerprint(item)
                for item in state.evidence
            }
            audited_evidence_digests = {
                event.reference_id
                for event in state.audit_events
                if event.action is CaseAction.EVIDENCE_ADDED
            }
            if evidence_digests != audited_evidence_digests:
                raise AuditIntegrityError("audit evidence records do not match case")
            for event in state.audit_events:
                if event.action is not CaseAction.EVIDENCE_ADDED:
                    continue
                matching_evidence = next(
                    item
                    for item in state.evidence
                    if self._evidence_fingerprint(item) == event.reference_id
                )
                if (
                    matching_evidence.added_by != event.actor_id
                    or matching_evidence.added_at != event.occurred_at
                    or matching_evidence.note != event.note
                ):
                    raise AuditIntegrityError(
                        "audit evidence metadata does not match case"
                    )
            return True

    def _normalize_alert(
        self,
        batch_id: str,
        alert: ReconciliationAlert,
        reconciliation_id: str | None,
    ) -> dict[str, object]:
        if not isinstance(alert, ReconciliationAlert):
            raise TypeError("analyzer must return ReconciliationAlert values")
        alert_id = self._required_text(alert.alert_id, "alert_id")
        transaction_id = self._required_text(alert.transaction_id, "transaction_id")
        code = self._required_text(alert.code, "code")
        severity = self._required_text(alert.severity, "severity")
        if severity not in {"CRITICAL", "HIGH", "MEDIUM"}:
            raise ValueError("alert has an unsupported severity")
        expected_alert_id = f"{batch_id}:{transaction_id}:{code}"
        if reconciliation_id is not None:
            expected_alert_id += f":{reconciliation_id}"
        if alert_id != expected_alert_id or alert.batch_id != batch_id:
            raise ValueError("alert identity does not match its reconciliation report")
        if not isinstance(alert.variance, Decimal) or not alert.variance.is_finite():
            raise ValueError("alert variance must be a finite Decimal")
        message = self._required_text(alert.message, "message")
        priority = CasePriority[severity]
        case_id = "recon-" + sha256(alert_id.encode("utf-8")).hexdigest()
        fingerprint = self._fingerprint_values(
            batch_id,
            transaction_id,
            code,
            severity,
            alert.variance,
            message,
        )
        return {
            "case_id": case_id,
            "alert_id": alert_id,
            "batch_id": batch_id,
            "transaction_id": transaction_id,
            "code": code,
            "priority": priority,
            "severity": severity,
            "variance": alert.variance,
            "message": message,
            "fingerprint": fingerprint,
        }

    def _new_state(self, item: Mapping[str, object], now: datetime) -> _CaseState:
        state = _CaseState(
            item["case_id"],
            item["alert_id"],
            item["batch_id"],
            item["transaction_id"],
            item["code"],
            item["priority"],
            item["severity"],
            item["variance"],
            item["message"],
            CaseStatus.OPEN,
            None,
            None,
            now,
            now + self._slas[item["priority"]],
            now,
            0,
            (),
            (),
        )
        self._transition(
            state,
            CaseAction.OPENED,
            CaseStatus.OPEN,
            "reconciliation-engine",
            None,
            None,
            self._opening_fingerprint(state),
            "",
            from_status=None,
            occurred_at=now,
        )
        return state

    def _transition(
        self,
        state: _CaseState,
        action: CaseAction,
        target: CaseStatus,
        actor_id: str,
        reviewer_id: str | None,
        disposition: CaseDisposition | None,
        reference_id: str | None,
        note: str,
        *,
        from_status: CaseStatus | None | object = _UNSET,
        occurred_at: datetime | None = None,
    ) -> None:
        current = state.status if from_status is _UNSET else from_status
        if current is not None and not isinstance(current, CaseStatus):
            raise TypeError("from_status must be a CaseStatus or None")
        if target not in self._TRANSITIONS[current]:
            raise CaseConflictError(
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
            disposition,
            reference_id,
            normalized_note,
            previous_digest,
        )
        event = CaseAuditEvent(
            sequence,
            action,
            normalized_actor,
            moment,
            current,
            target,
            reviewer_id,
            disposition,
            reference_id,
            normalized_note,
            previous_digest,
            digest,
        )
        state.status = target
        state.reviewer_id = reviewer_id
        state.version += 1
        state.updated_at = moment
        state.audit_events = state.audit_events + (event,)

    def _event_digest(
        self,
        sequence: int,
        action: CaseAction,
        actor_id: str,
        occurred_at: datetime,
        from_status: CaseStatus | None,
        to_status: CaseStatus,
        reviewer_id: str | None,
        disposition: CaseDisposition | None,
        reference_id: str | None,
        note: str,
        previous_digest: str,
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
                "disposition": (
                    None if disposition is None else disposition.value
                ),
                "referenceId": reference_id,
                "note": note,
                "previousDigest": previous_digest,
            },
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return sha256(canonical).hexdigest()

    def _evidence_fingerprint(self, evidence: EvidenceReference) -> str:
        canonical = json.dumps(
            evidence.as_dict(),
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return sha256(canonical).hexdigest()

    def _opening_fingerprint(self, state: _CaseState) -> str:
        canonical = json.dumps(
            {
                "caseId": state.case_id,
                "alertId": state.alert_id,
                "batchId": state.batch_id,
                "transactionId": state.transaction_id,
                "code": state.code,
                "priority": state.priority.value,
                "severity": state.severity,
                "variance": format(state.variance, "f"),
                "message": state.message,
                "createdAt": state.created_at.astimezone(timezone.utc).isoformat(),
                "dueAt": state.due_at.astimezone(timezone.utc).isoformat(),
            },
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return sha256(canonical).hexdigest()

    def _fingerprint(self, state: _CaseState) -> str:
        return self._fingerprint_values(
            state.batch_id,
            state.transaction_id,
            state.code,
            state.severity,
            state.variance,
            state.message,
        )

    def _fingerprint_values(
        self,
        batch_id: str,
        transaction_id: str,
        code: str,
        severity: str,
        variance: Decimal,
        message: str,
    ) -> str:
        canonical = json.dumps(
            {
                "batchId": batch_id,
                "transactionId": transaction_id,
                "code": code,
                "severity": severity,
                "variance": format(variance, "f"),
                "message": message,
            },
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return sha256(canonical).hexdigest()

    def _snapshot(self, state: _CaseState) -> ReconciliationCase:
        return ReconciliationCase(
            state.case_id,
            state.alert_id,
            state.batch_id,
            state.transaction_id,
            state.code,
            state.priority,
            state.severity,
            state.variance,
            state.message,
            state.status,
            state.reviewer_id,
            state.disposition,
            state.created_at,
            state.due_at,
            state.updated_at,
            state.version,
            tuple(state.evidence),
            tuple(state.audit_events),
        )

    def _case(self, case_id: str) -> _CaseState:
        normalized = self._required_text(case_id, "case_id")
        state = self._cases.get(normalized)
        if state is None:
            raise LookupError(f"reconciliation case {normalized} was not found")
        return state

    def _sort_key(self, state: _CaseState) -> tuple[int, datetime, str]:
        return (
            self._PRIORITY_ORDER[state.priority],
            state.due_at,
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
            and state.status in {CaseStatus.ASSIGNED, CaseStatus.INVESTIGATING}
            for state in self._cases.values()
        )
        if active >= self._max_active_per_reviewer:
            raise CaseConflictError(
                f"reviewer {reviewer_id} has reached the active case limit"
            )

    def _require_owner(self, state: _CaseState, reviewer_id: str) -> None:
        if state.reviewer_id != reviewer_id:
            raise PermissionError("only the assigned reviewer can perform this action")

    def _require_owner_or_supervisor(
        self,
        state: _CaseState,
        actor_id: str,
    ) -> None:
        if state.reviewer_id != actor_id and actor_id not in self._supervisors:
            raise PermissionError(
                "only the assigned reviewer or a supervisor can perform this action"
            )

    def _require_supervisor(self, value: str) -> str:
        supervisor = self._required_text(value, "supervisor_id")
        if supervisor not in self._supervisors:
            raise PermissionError("supervisor authorization is required")
        return supervisor

    def _require_status(
        self,
        state: _CaseState,
        allowed: set[CaseStatus],
    ) -> None:
        if state.status not in allowed:
            raise CaseConflictError(
                f"case {state.case_id} is {state.status.value}"
            )

    def _check_version(
        self,
        state: _CaseState,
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
            raise CaseConflictError(
                f"case version changed from {expected_version} to {state.version}"
            )

    def _statuses(
        self,
        values: Iterable[CaseStatus] | None,
    ) -> set[CaseStatus] | None:
        if values is None:
            return None
        if isinstance(values, (str, bytes, bytearray)):
            raise TypeError("statuses must be an iterable of CaseStatus values")
        try:
            statuses = tuple(values)
        except TypeError:
            raise TypeError("statuses must be iterable") from None
        if any(not isinstance(status, CaseStatus) for status in statuses):
            raise TypeError("statuses must contain CaseStatus values")
        if len(statuses) != len(set(statuses)):
            raise ValueError("statuses must not contain duplicates")
        return set(statuses)

    def _validate_slas(
        self,
        slas: Mapping[CasePriority, timedelta] | None,
    ) -> dict[CasePriority, timedelta]:
        result = dict(self.DEFAULT_SLAS)
        if slas is None:
            return result
        if not isinstance(slas, Mapping):
            raise TypeError("slas must be a mapping")
        for priority, duration in slas.items():
            if not isinstance(priority, CasePriority):
                raise TypeError("sla keys must be CasePriority values")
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
        normalized = [
            self._required_text(value, field)
            for value in iterator
        ]
        if len(normalized) != len(set(normalized)):
            raise ValueError(f"{field} must be unique")
        return frozenset(normalized)

    def _positive_integer(self, value: int, field: str) -> int:
        if isinstance(value, bool) or not isinstance(value, int) or value < 1:
            raise ValueError(f"{field} must be a positive integer")
        return value

    def _bounded_limit(self, value: int) -> int:
        if (
            isinstance(value, bool)
            or not isinstance(value, int)
            or value < 1
            or value > _MAXIMUM_LIST_SIZE
        ):
            raise ValueError(
                f"limit must be between one and {_MAXIMUM_LIST_SIZE}"
            )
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
            raise ValueError("case event time must be timezone-aware")
        return value.astimezone(timezone.utc)

    def _now(self) -> datetime:
        return self._normalize_time(self._clock())

