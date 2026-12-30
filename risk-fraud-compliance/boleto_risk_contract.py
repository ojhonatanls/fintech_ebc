# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass, replace
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation
import hashlib
import hmac
import re
import struct
from typing import Callable, Iterable

from aml_compliance_scanner import Payment, RestrictedParty
from fraud_scoring_engine import CustomerProfile, TransactionContext
from risk_compliance_orchestrator import (
    RiskCase,
    RiskComplianceOrchestrator,
)


_SCHEMA_VERSION = "1.0"
_PAYMENT_RAIL = "BOLETO"
_MAXIMUM_FACTORS = 64
_MAXIMUM_TEXT_LENGTH = 128


@dataclass(frozen=True)
class BoletoRiskAssessmentContract:
    transaction_id: str
    amount: Decimal
    due_date: date
    decision: str
    score: int
    reason: str
    factors: tuple[str, ...]
    alert_types: tuple[str, ...]
    requires_manual_review: bool
    assessed_at_epoch_millis: int
    assessment_digest: str

    def as_dict(self) -> dict[str, object]:
        return {
            "schemaVersion": _SCHEMA_VERSION,
            "paymentRail": _PAYMENT_RAIL,
            "transactionId": self.transaction_id,
            "amount": format(self.amount, ".2f"),
            "dueDate": self.due_date.isoformat(),
            "decision": self.decision,
            "score": self.score,
            "reason": self.reason,
            "factors": list(self.factors),
            "alertTypes": list(self.alert_types),
            "requiresManualReview": self.requires_manual_review,
            "assessedAtEpochMillis": self.assessed_at_epoch_millis,
            "assessmentDigest": self.assessment_digest,
        }


class BoletoRiskContractAdapter:
    def __init__(
        self,
        orchestrator: RiskComplianceOrchestrator | None = None,
        clock: Callable[[], datetime] | None = None,
    ):
        self._orchestrator = orchestrator or RiskComplianceOrchestrator()
        self._clock = clock or (lambda: datetime.now(timezone.utc))

    def assess(
        self,
        case: RiskCase,
        due_date: date,
        payment_history: Iterable[Payment] = (),
        restricted_parties: Iterable[RestrictedParty] = (),
    ) -> BoletoRiskAssessmentContract:
        normalized_case = self._validate_case(case, due_date)
        assessment = self._orchestrator.evaluate_one(
            normalized_case,
            payment_history,
            restricted_parties,
        )
        assessed_at = self._assessed_at()
        amount = self._amount(normalized_case.transaction.amount)
        canonical_due_date = due_date
        contract = BoletoRiskAssessmentContract(
            transaction_id=assessment.transaction_id,
            amount=amount,
            due_date=canonical_due_date,
            decision=assessment.decision.value,
            score=assessment.score,
            reason=assessment.reason.value,
            factors=assessment.factors,
            alert_types=assessment.alert_types,
            requires_manual_review=assessment.requires_manual_review,
            assessed_at_epoch_millis=int(assessed_at.timestamp() * 1000),
            assessment_digest="",
        )
        return replace(
            contract,
            assessment_digest=self._digest(contract),
        )

    def verify(
        self,
        payload: object,
        expected_transaction_id: str,
        expected_amount: Decimal,
        expected_due_date: date,
    ) -> BoletoRiskAssessmentContract:
        expected = {
            "schemaVersion",
            "paymentRail",
            "transactionId",
            "amount",
            "dueDate",
            "decision",
            "score",
            "reason",
            "factors",
            "alertTypes",
            "requiresManualReview",
            "assessedAtEpochMillis",
            "assessmentDigest",
        }
        if not isinstance(payload, dict) or set(payload) != expected:
            raise ValueError("boleto risk assessment has an unsupported shape")
        if payload.get("schemaVersion") != _SCHEMA_VERSION:
            raise ValueError("boleto risk assessment schema is unsupported")
        if payload.get("paymentRail") != _PAYMENT_RAIL:
            raise ValueError("risk assessment belongs to another payment rail")
        transaction_id = self._text(
            payload.get("transactionId"),
            "transactionId",
        )
        if transaction_id != expected_transaction_id:
            raise ValueError("risk assessment belongs to another transaction")
        amount = self._parse_amount(payload.get("amount"))
        if amount != self._amount(expected_amount):
            raise ValueError("risk assessment amount does not match the boleto")
        due_date_value = payload.get("dueDate")
        if not isinstance(due_date_value, str):
            raise ValueError("dueDate must be an ISO calendar date")
        try:
            due_date = date.fromisoformat(due_date_value)
        except ValueError:
            raise ValueError("dueDate must be an ISO calendar date") from None
        if due_date.isoformat() != due_date_value or due_date != expected_due_date:
            raise ValueError("risk assessment due date does not match the boleto")
        decision = payload.get("decision")
        if not isinstance(decision, str) or decision not in {
            "APPROVE",
            "REVIEW",
            "DECLINE",
        }:
            raise ValueError("risk decision is unsupported")
        score = payload.get("score")
        if (
            isinstance(score, bool)
            or not isinstance(score, int)
            or score < 0
            or score > 1000
        ):
            raise ValueError("risk score must be an integer between zero and one thousand")
        reason = self._text(payload.get("reason"), "reason")
        factors = self._text_list(payload.get("factors"), "factors")
        alert_types = self._text_list(payload.get("alertTypes"), "alertTypes")
        manual_review = payload.get("requiresManualReview")
        if not isinstance(manual_review, bool):
            raise ValueError("requiresManualReview must be boolean")
        if manual_review != (decision == "REVIEW"):
            raise ValueError("risk decision and review flag do not match")
        if decision == "APPROVE" and (
            score >= 300
            or reason != "CLEAR"
            or alert_types
        ):
            raise ValueError("approved risk assessment has inconsistent signals")
        if decision == "REVIEW":
            if (
                reason not in {"FRAUD_REVIEW", "AML_ALERT"}
                or not 300 <= score < 600
                or (reason == "AML_ALERT") != bool(alert_types)
            ):
                raise ValueError("review assessment has inconsistent signals")
        if decision == "DECLINE":
            if (
                reason not in {"FRAUD_DECLINE", "RESTRICTED_PARTY"}
                or score < 600
                or (reason == "RESTRICTED_PARTY")
                != ("RESTRICTED_PARTY_MATCH" in alert_types)
            ):
                raise ValueError("declined assessment has inconsistent signals")
        assessed_at = payload.get("assessedAtEpochMillis")
        if (
            isinstance(assessed_at, bool)
            or not isinstance(assessed_at, int)
            or assessed_at < 0
        ):
            raise ValueError("assessedAtEpochMillis must be a non-negative integer")
        digest = payload.get("assessmentDigest")
        if not isinstance(digest, str) or re.fullmatch(r"[a-f0-9]{64}", digest) is None:
            raise ValueError("assessmentDigest is invalid")
        contract = BoletoRiskAssessmentContract(
            transaction_id,
            amount,
            due_date,
            decision,
            score,
            reason,
            factors,
            alert_types,
            manual_review,
            assessed_at,
            digest,
        )
        if not hmac.compare_digest(digest, self._digest(contract)):
            raise ValueError("assessmentDigest does not match the contract")
        return contract

    def _validate_case(self, case: RiskCase, due_date: date) -> RiskCase:
        if not isinstance(case, RiskCase):
            raise TypeError("case must be a RiskCase")
        if not isinstance(due_date, date) or isinstance(due_date, datetime):
            raise ValueError("due_date must be a calendar date")
        if not isinstance(case.transaction, TransactionContext):
            raise TypeError("case transaction must be a TransactionContext")
        if not isinstance(case.profile, CustomerProfile):
            raise TypeError("case profile must be a CustomerProfile")
        transaction = case.transaction
        if transaction.transaction_id != transaction.transaction_id.strip():
            raise ValueError("transaction_id must be canonical")
        self._text(transaction.transaction_id, "transaction_id")
        amount = self._amount(transaction.amount)
        if amount <= 0:
            raise ValueError("boleto amount must be positive")
        return case

    def _assessed_at(self) -> datetime:
        value = self._clock()
        if not isinstance(value, datetime) or value.tzinfo is None:
            raise ValueError("clock must return a timezone-aware datetime")
        return value.astimezone(timezone.utc)

    def _digest(self, contract: BoletoRiskAssessmentContract) -> str:
        digest = hashlib.sha256()
        scalar_values = (
            _SCHEMA_VERSION,
            _PAYMENT_RAIL,
            contract.transaction_id,
            format(contract.amount, ".2f"),
            contract.due_date.isoformat(),
            contract.decision,
            str(contract.score),
            contract.reason,
            "true" if contract.requires_manual_review else "false",
            str(contract.assessed_at_epoch_millis),
        )
        for value in scalar_values:
            self._update_text(digest, value)
        self._update_list(digest, contract.factors)
        self._update_list(digest, contract.alert_types)
        return digest.hexdigest()

    def _update_list(self, digest, values: tuple[str, ...]) -> None:
        digest.update(struct.pack(">I", len(values)))
        for value in values:
            self._update_text(digest, value)

    def _update_text(self, digest, value: str) -> None:
        encoded = value.encode("utf-8")
        digest.update(struct.pack(">I", len(encoded)))
        digest.update(encoded)

    def _parse_amount(self, value: object) -> Decimal:
        if not isinstance(value, str):
            raise ValueError("amount must be a decimal string")
        amount = self._amount(Decimal(value))
        if format(amount, ".2f") != value:
            raise ValueError("amount must use canonical two-decimal format")
        return amount

    def _amount(self, value: object) -> Decimal:
        try:
            amount = Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError("amount must be a finite decimal") from None
        if not amount.is_finite() or amount.as_tuple().exponent < -2:
            raise ValueError("amount must be a finite decimal with at most two places")
        return amount.quantize(Decimal("0.01"))

    def _text_list(self, value: object, field: str) -> tuple[str, ...]:
        if not isinstance(value, list) or len(value) > _MAXIMUM_FACTORS:
            raise ValueError(f"{field} must be a bounded list")
        result = []
        for item in value:
            text = self._text(item, field)
            if len(text) > _MAXIMUM_TEXT_LENGTH:
                raise ValueError(f"{field} contains an oversized value")
            result.append(text)
        if len(result) != len(set(result)):
            raise ValueError(f"{field} must not contain duplicates")
        if result != sorted(result):
            raise ValueError(f"{field} must be sorted")
        return tuple(result)

    def _text(self, value: object, field: str) -> str:
        if (
            not isinstance(value, str)
            or not value
            or value != value.strip()
            or len(value) > _MAXIMUM_TEXT_LENGTH
        ):
            raise ValueError(f"{field} must be canonical non-empty text")
        return value
