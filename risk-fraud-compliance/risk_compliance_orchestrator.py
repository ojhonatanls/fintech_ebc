# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import datetime, timezone
from decimal import Decimal
from enum import Enum
import hashlib
import json
from typing import Callable, Iterable

from aml_compliance_scanner import (
    AMLComplianceScanner,
    ComplianceAlert,
    Payment,
    RestrictedParty,
)
from fraud_scoring_engine import (
    CustomerProfile,
    FraudAssessment,
    FraudDecision,
    FraudScoringEngine,
    TransactionContext,
)


class FinalDecision(Enum):
    APPROVE = "APPROVE"
    REVIEW = "REVIEW"
    DECLINE = "DECLINE"


class DecisionReason(Enum):
    CLEAR = "CLEAR"
    FRAUD_REVIEW = "FRAUD_REVIEW"
    FRAUD_DECLINE = "FRAUD_DECLINE"
    AML_ALERT = "AML_ALERT"
    RESTRICTED_PARTY = "RESTRICTED_PARTY"


@dataclass(frozen=True)
class RiskCase:
    customer_id: str
    transaction: TransactionContext
    profile: CustomerProfile


@dataclass(frozen=True)
class RiskAssessment:
    transaction_id: str
    decision: FinalDecision
    score: int
    reason: DecisionReason
    factors: tuple[str, ...]
    alert_types: tuple[str, ...]
    assessment_digest: str | None = None
    assessment_amount: Decimal | None = None

    @property
    def requires_manual_review(self) -> bool:
        return self.decision is FinalDecision.REVIEW

    @property
    def is_blocked(self) -> bool:
        return self.decision is FinalDecision.DECLINE

    def as_dict(self) -> dict[str, object]:
        result = {
            "transactionId": self.transaction_id,
            "decision": self.decision.value,
            "score": self.score,
            "reason": self.reason.value,
            "factors": list(self.factors),
            "alertTypes": list(self.alert_types),
            "requiresManualReview": self.requires_manual_review,
        }
        if self.assessment_digest is not None:
            result["assessmentDigest"] = self.assessment_digest
        if self.assessment_amount is not None:
            result["assessmentAmount"] = format(self.assessment_amount, ".2f")
        return result


@dataclass(frozen=True)
class RiskBatchReport:
    generated_at: datetime
    assessments: tuple[RiskAssessment, ...]
    assessment_digest: str

    @property
    def total_count(self) -> int:
        return len(self.assessments)

    @property
    def approved_count(self) -> int:
        return self._count(FinalDecision.APPROVE)

    @property
    def review_count(self) -> int:
        return self._count(FinalDecision.REVIEW)

    @property
    def declined_count(self) -> int:
        return self._count(FinalDecision.DECLINE)

    @property
    def alert_count(self) -> int:
        return sum(len(assessment.alert_types) for assessment in self.assessments)

    @property
    def manual_review_transaction_ids(self) -> tuple[str, ...]:
        return tuple(
            assessment.transaction_id
            for assessment in self.assessments
            if assessment.requires_manual_review
        )

    @property
    def declined_transaction_ids(self) -> tuple[str, ...]:
        return tuple(
            assessment.transaction_id
            for assessment in self.assessments
            if assessment.is_blocked
        )

    def find(self, transaction_id: str) -> RiskAssessment | None:
        normalized = transaction_id.strip() if isinstance(transaction_id, str) else ""
        return next(
            (
                assessment
                for assessment in self.assessments
                if assessment.transaction_id == normalized
            ),
            None,
        )

    def counts_by_reason(self) -> dict[str, int]:
        counts = Counter(assessment.reason.value for assessment in self.assessments)
        return {
            reason.value: counts.get(reason.value, 0)
            for reason in DecisionReason
            if counts.get(reason.value, 0)
        }

    def counts_by_alert_type(self) -> dict[str, int]:
        counts = Counter(
            alert_type
            for assessment in self.assessments
            for alert_type in assessment.alert_types
        )
        return dict(sorted(counts.items()))

    def as_dict(self) -> dict[str, object]:
        return {
            "schemaVersion": "1.0",
            "generatedAt": self.generated_at.astimezone(timezone.utc).isoformat(),
            "assessmentDigest": self.assessment_digest,
            "summary": {
                "total": self.total_count,
                "approved": self.approved_count,
                "review": self.review_count,
                "declined": self.declined_count,
                "alerts": self.alert_count,
            },
            "countsByReason": self.counts_by_reason(),
            "countsByAlertType": self.counts_by_alert_type(),
            "assessments": [assessment.as_dict() for assessment in self.assessments],
        }

    def to_json(self) -> str:
        return json.dumps(
            self.as_dict(),
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        )

    def _count(self, decision: FinalDecision) -> int:
        return sum(
            assessment.decision is decision
            for assessment in self.assessments
        )


class RiskComplianceOrchestrator:
    def __init__(
        self,
        fraud_engine: FraudScoringEngine | None = None,
        compliance_scanner: AMLComplianceScanner | None = None,
        clock: Callable[[], datetime] | None = None,
    ):
        self._fraud_engine = fraud_engine or FraudScoringEngine()
        self._compliance_scanner = compliance_scanner or AMLComplianceScanner()
        self._clock = clock or (lambda: datetime.now(timezone.utc))

    def evaluate_batch(
        self,
        cases: Iterable[RiskCase],
        payment_history: Iterable[Payment] = (),
        restricted_parties: Iterable[RestrictedParty] = (),
    ) -> RiskBatchReport:
        normalized_cases = self._cases(cases)
        payments = self._items(payment_history, "payment_history")
        parties = self._items(restricted_parties, "restricted_parties")
        alerts = self._compliance_scanner.scan(payments, parties)
        alerts_by_transaction = self._index_alerts(alerts)
        assessments = tuple(
            self._evaluate_case(case, alerts_by_transaction.get(
                case.transaction.transaction_id.strip(), ()))
            for case in normalized_cases
        )
        generated_at = self._generated_at()
        return RiskBatchReport(
            generated_at,
            assessments,
            self._digest(assessments),
        )

    def evaluate_one(
        self,
        case: RiskCase,
        payment_history: Iterable[Payment] = (),
        restricted_parties: Iterable[RestrictedParty] = (),
    ) -> RiskAssessment:
        report = self.evaluate_batch((case,), payment_history, restricted_parties)
        return report.assessments[0]

    def _cases(self, cases: Iterable[RiskCase]) -> tuple[RiskCase, ...]:
        if cases is None:
            raise ValueError("cases are required")
        normalized = []
        seen_transaction_ids = set()
        try:
            case_iterator = iter(cases)
        except TypeError:
            raise TypeError("cases must be iterable") from None
        for row_number, case in enumerate(case_iterator, start=1):
            if not isinstance(case, RiskCase):
                raise TypeError(f"case {row_number} must be a RiskCase")
            customer_id = self._required_text(case.customer_id, "customer_id")
            if not isinstance(case.transaction, TransactionContext):
                raise TypeError(f"case {row_number} transaction must be a TransactionContext")
            if not isinstance(case.profile, CustomerProfile):
                raise TypeError(f"case {row_number} profile must be a CustomerProfile")
            transaction_id = self._required_text(
                case.transaction.transaction_id, "transaction_id"
            )
            if transaction_id in seen_transaction_ids:
                raise ValueError(f"duplicate transaction_id in cases: {transaction_id}")
            seen_transaction_ids.add(transaction_id)
            normalized.append(RiskCase(customer_id, case.transaction, case.profile))
        return tuple(normalized)

    def _items(self, values: Iterable[object], field: str) -> tuple[object, ...]:
        if values is None:
            raise ValueError(f"{field} are required")
        try:
            iterator = iter(values)
        except TypeError:
            raise TypeError(f"{field} must be iterable") from None
        return tuple(iterator)

    def _index_alerts(
        self, alerts: Iterable[ComplianceAlert]
    ) -> dict[str, tuple[ComplianceAlert, ...]]:
        indexed: dict[str, list[ComplianceAlert]] = defaultdict(list)
        for alert in alerts:
            for transaction_id in alert.transaction_ids:
                indexed[transaction_id].append(alert)
        return {
            transaction_id: tuple(sorted(
                transaction_alerts,
                key=lambda item: (item.alert_type, item.alert_id),
            ))
            for transaction_id, transaction_alerts in indexed.items()
        }

    def _evaluate_case(
        self,
        case: RiskCase,
        alerts: tuple[ComplianceAlert, ...],
    ) -> RiskAssessment:
        fraud_result: FraudAssessment = self._fraud_engine.evaluate(
            case.transaction, case.profile
        )
        alert_types = tuple(sorted({alert.alert_type for alert in alerts}))
        decision, reason, score = self._decision(fraud_result, alert_types)
        factors = tuple(sorted(set(fraud_result.factors) | {
            f"AML_{alert_type}" for alert_type in alert_types
        }))
        assessment = {
            "transactionId": fraud_result.transaction_id,
            "assessmentAmount": format(case.transaction.amount, ".2f"),
            "decision": decision.value,
            "score": score,
            "reason": reason.value,
            "factors": factors,
            "alertTypes": alert_types,
        }
        assessment_digest = hashlib.sha256(
            json.dumps(
                assessment,
                ensure_ascii=False,
                sort_keys=True,
                separators=(",", ":"),
            ).encode("utf-8")
        ).hexdigest()
        return RiskAssessment(
            fraud_result.transaction_id,
            decision,
            score,
            reason,
            factors,
            alert_types,
            assessment_digest,
            case.transaction.amount,
        )

    def _decision(
        self,
        fraud_result: FraudAssessment,
        alert_types: tuple[str, ...],
    ) -> tuple[FinalDecision, DecisionReason, int]:
        if "RESTRICTED_PARTY_MATCH" in alert_types:
            return FinalDecision.DECLINE, DecisionReason.RESTRICTED_PARTY, 1000
        if fraud_result.decision is FraudDecision.DECLINE:
            return (
                FinalDecision.DECLINE,
                DecisionReason.FRAUD_DECLINE,
                fraud_result.score,
            )
        if alert_types:
            return (
                FinalDecision.REVIEW,
                DecisionReason.AML_ALERT,
                max(fraud_result.score, 300),
            )
        if fraud_result.decision is FraudDecision.REVIEW:
            return (
                FinalDecision.REVIEW,
                DecisionReason.FRAUD_REVIEW,
                fraud_result.score,
            )
        return FinalDecision.APPROVE, DecisionReason.CLEAR, fraud_result.score

    def _generated_at(self) -> datetime:
        generated_at = self._clock()
        if not isinstance(generated_at, datetime) or generated_at.tzinfo is None:
            raise ValueError("clock must return a timezone-aware datetime")
        return generated_at.astimezone(timezone.utc)

    def _digest(self, assessments: tuple[RiskAssessment, ...]) -> str:
        canonical = [
            {
                "transaction_id": assessment.transaction_id,
                "decision": assessment.decision.value,
                "score": assessment.score,
                "reason": assessment.reason.value,
                "factors": assessment.factors,
                "alert_types": assessment.alert_types,
                "assessment_digest": assessment.assessment_digest,
            }
            for assessment in assessments
        ]
        encoded = json.dumps(
            canonical,
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return hashlib.sha256(encoded).hexdigest()

    def _required_text(self, value: object, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        return value.strip()
