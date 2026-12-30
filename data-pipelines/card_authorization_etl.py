# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
import csv
import hashlib
import hmac
import io
import json
import math
import re
import struct
from typing import Iterable, Mapping


_CENT = Decimal("0.01")
_SCORE_SCALE = Decimal("0.000001")
_EXPECTED_FIELDS = frozenset({
    "schemaVersion",
    "eventType",
    "eventId",
    "transactionId",
    "occurredAt",
    "amount",
    "currency",
    "merchantCategory",
    "decision",
    "reason",
    "riskDecision",
    "riskScore",
    "requiresManualReview",
    "finalStage",
    "stagePath",
    "riskFactors",
    "alertTypes",
    "sourceDigest",
})
_SCALAR_DIGEST_FIELDS = (
    "schemaVersion",
    "eventType",
    "eventId",
    "transactionId",
    "occurredAt",
    "amount",
    "currency",
    "merchantCategory",
    "decision",
    "reason",
    "riskDecision",
    "riskScore",
    "requiresManualReview",
    "finalStage",
)
_LIST_DIGEST_FIELDS = ("stagePath", "riskFactors", "alertTypes")
_DECISIONS = frozenset({"AUTHORIZED", "MANUAL_REVIEW", "DECLINED"})
_RISK_DECISIONS = frozenset({"APPROVE", "REVIEW", "DECLINE"})
_STAGE_TRANSITIONS = {
    "RECEIVED": frozenset({"CONTRACT_VALIDATED"}),
    "CONTRACT_VALIDATED": frozenset({
        "RISK_APPROVED",
        "RISK_REVIEW",
        "RISK_DECLINED",
    }),
    "RISK_APPROVED": frozenset({"LOCAL_APPROVED", "LOCAL_DECLINED"}),
    "LOCAL_APPROVED": frozenset({"NETWORK_PENDING"}),
    "NETWORK_PENDING": frozenset({"NETWORK_DECLINED", "AUTHORIZED"}),
}
_SENSITIVE_FIELDS = frozenset({
    "authorizationCode",
    "cardToken",
    "pan",
    "primaryAccountNumber",
})


@dataclass(frozen=True)
class CardAuthorizationRecord:
    event_id: str
    transaction_id: str
    occurred_at: datetime
    amount: Decimal
    merchant_category: str
    decision: str
    reason: str
    risk_decision: str
    risk_score: Decimal
    requires_manual_review: bool
    final_stage: str
    stage_path: tuple[str, ...]
    risk_factors: tuple[str, ...]
    alert_types: tuple[str, ...]
    source_digest: str


@dataclass(frozen=True)
class MerchantCategoryAggregate:
    merchant_category: str
    transaction_count: int
    authorized_count: int
    manual_review_count: int
    declined_count: int
    attempted_volume: Decimal
    authorized_volume: Decimal
    declined_volume: Decimal


@dataclass(frozen=True)
class NamedCount:
    name: str
    count: int


@dataclass(frozen=True)
class HourAggregate:
    hour: int
    transaction_count: int
    authorized_count: int
    authorized_volume: Decimal


@dataclass(frozen=True)
class RiskScoreBandAggregate:
    band: str
    transaction_count: int
    authorized_count: int
    manual_review_count: int
    declined_count: int
    attempted_volume: Decimal
    average_risk_score: Decimal
    maximum_risk_score: Decimal


@dataclass(frozen=True)
class RiskDimensionAggregate:
    name: str
    transaction_count: int
    authorized_count: int
    manual_review_count: int
    declined_count: int
    attempted_volume: Decimal


@dataclass(frozen=True)
class RiskHourAggregate:
    hour: int
    transaction_count: int
    approve_count: int
    review_count: int
    decline_count: int
    average_risk_score: Decimal
    maximum_risk_score: Decimal


@dataclass(frozen=True)
class CardAuthorizationRiskReport:
    institution_code: str
    reference_date: date
    generated_at: datetime
    transaction_count: int
    authorized_count: int
    manual_review_count: int
    declined_count: int
    risk_decisions: tuple[NamedCount, ...]
    score_bands: tuple[RiskScoreBandAggregate, ...]
    alert_types: tuple[RiskDimensionAggregate, ...]
    risk_factors: tuple[RiskDimensionAggregate, ...]
    hours: tuple[RiskHourAggregate, ...]
    source_digest: str

    def as_dict(self) -> dict[str, object]:
        return {
            "schemaVersion": "1.0",
            "institutionCode": self.institution_code,
            "referenceDate": self.reference_date.isoformat(),
            "generatedAt": self.generated_at.astimezone(timezone.utc).isoformat(),
            "transactionCount": self.transaction_count,
            "authorizedCount": self.authorized_count,
            "manualReviewCount": self.manual_review_count,
            "declinedCount": self.declined_count,
            "riskDecisions": [
                {"name": value.name, "count": value.count}
                for value in self.risk_decisions
            ],
            "scoreBands": [
                {
                    "band": value.band,
                    "transactionCount": value.transaction_count,
                    "authorizedCount": value.authorized_count,
                    "manualReviewCount": value.manual_review_count,
                    "declinedCount": value.declined_count,
                    "attemptedVolume": format(value.attempted_volume, ".2f"),
                    "averageRiskScore": format(value.average_risk_score, ".6f"),
                    "maximumRiskScore": format(value.maximum_risk_score, ".6f"),
                }
                for value in self.score_bands
            ],
            "alertTypes": [
                self._dimension_dict(value)
                for value in self.alert_types
            ],
            "riskFactors": [
                self._dimension_dict(value)
                for value in self.risk_factors
            ],
            "hours": [
                {
                    "hour": value.hour,
                    "transactionCount": value.transaction_count,
                    "approveCount": value.approve_count,
                    "reviewCount": value.review_count,
                    "declineCount": value.decline_count,
                    "averageRiskScore": format(value.average_risk_score, ".6f"),
                    "maximumRiskScore": format(value.maximum_risk_score, ".6f"),
                }
                for value in self.hours
            ],
            "sourceDigest": self.source_digest,
        }

    def to_json(self) -> str:
        return json.dumps(
            self.as_dict(),
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        )

    def _dimension_dict(
        self,
        value: RiskDimensionAggregate,
    ) -> dict[str, object]:
        return {
            "name": value.name,
            "transactionCount": value.transaction_count,
            "authorizedCount": value.authorized_count,
            "manualReviewCount": value.manual_review_count,
            "declinedCount": value.declined_count,
            "attemptedVolume": format(value.attempted_volume, ".2f"),
        }


@dataclass(frozen=True)
class CardAuthorizationAnalyticsReport:
    institution_code: str
    reference_date: date
    generated_at: datetime
    transaction_count: int
    authorized_count: int
    manual_review_count: int
    declined_count: int
    attempted_volume: Decimal
    authorized_volume: Decimal
    declined_volume: Decimal
    average_risk_score: Decimal
    p95_risk_score: Decimal
    maximum_risk_score: Decimal
    merchant_categories: tuple[MerchantCategoryAggregate, ...]
    risk_decisions: tuple[NamedCount, ...]
    reasons: tuple[NamedCount, ...]
    risk_factors: tuple[NamedCount, ...]
    alert_types: tuple[NamedCount, ...]
    hours: tuple[HourAggregate, ...]
    source_digest: str

    def as_dict(self) -> dict[str, object]:
        return {
            "schemaVersion": "1.0",
            "institutionCode": self.institution_code,
            "referenceDate": self.reference_date.isoformat(),
            "generatedAt": self.generated_at.astimezone(timezone.utc).isoformat(),
            "transactionCount": self.transaction_count,
            "authorizedCount": self.authorized_count,
            "manualReviewCount": self.manual_review_count,
            "declinedCount": self.declined_count,
            "attemptedVolume": format(self.attempted_volume, ".2f"),
            "authorizedVolume": format(self.authorized_volume, ".2f"),
            "declinedVolume": format(self.declined_volume, ".2f"),
            "averageRiskScore": format(self.average_risk_score, ".6f"),
            "p95RiskScore": format(self.p95_risk_score, ".6f"),
            "maximumRiskScore": format(self.maximum_risk_score, ".6f"),
            "riskDecisions": self._named_counts(self.risk_decisions),
            "reasons": self._named_counts(self.reasons),
            "riskFactors": self._named_counts(self.risk_factors),
            "alertTypes": self._named_counts(self.alert_types),
            "merchantCategories": [
                {
                    "merchantCategory": aggregate.merchant_category,
                    "transactionCount": aggregate.transaction_count,
                    "authorizedCount": aggregate.authorized_count,
                    "manualReviewCount": aggregate.manual_review_count,
                    "declinedCount": aggregate.declined_count,
                    "attemptedVolume": format(aggregate.attempted_volume, ".2f"),
                    "authorizedVolume": format(aggregate.authorized_volume, ".2f"),
                    "declinedVolume": format(aggregate.declined_volume, ".2f"),
                }
                for aggregate in self.merchant_categories
            ],
            "hours": [
                {
                    "hour": aggregate.hour,
                    "transactionCount": aggregate.transaction_count,
                    "authorizedCount": aggregate.authorized_count,
                    "authorizedVolume": format(aggregate.authorized_volume, ".2f"),
                }
                for aggregate in self.hours
            ],
            "sourceDigest": self.source_digest,
        }

    def to_json(self) -> str:
        return json.dumps(
            self.as_dict(),
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        )

    def to_csv(self) -> str:
        output = io.StringIO(newline="")
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow((
            "institution_code",
            "reference_date",
            "merchant_category",
            "transaction_count",
            "authorized_count",
            "manual_review_count",
            "declined_count",
            "attempted_volume",
            "authorized_volume",
            "declined_volume",
            "source_digest",
        ))
        for aggregate in self.merchant_categories:
            writer.writerow((
                self.institution_code,
                self.reference_date.isoformat(),
                aggregate.merchant_category,
                aggregate.transaction_count,
                aggregate.authorized_count,
                aggregate.manual_review_count,
                aggregate.declined_count,
                format(aggregate.attempted_volume, ".2f"),
                format(aggregate.authorized_volume, ".2f"),
                format(aggregate.declined_volume, ".2f"),
                self.source_digest,
            ))
        return output.getvalue()

    def _named_counts(self, values: tuple[NamedCount, ...]) -> list[dict[str, object]]:
        return [
            {"name": value.name, "count": value.count}
            for value in values
        ]


class CardAuthorizationAnalyticsETL:
    _RISK_SCORE_BANDS = (
        ("0.00-0.20", Decimal("0.00"), Decimal("0.20")),
        ("0.20-0.40", Decimal("0.20"), Decimal("0.40")),
        ("0.40-0.60", Decimal("0.40"), Decimal("0.60")),
        ("0.60-0.80", Decimal("0.60"), Decimal("0.80")),
        ("0.80-1.00", Decimal("0.80"), Decimal("1.00")),
    )

    def build_report(
        self,
        institution_code: str,
        reference_date: date,
        source_events: Iterable[Mapping[str, object]],
        generated_at: datetime | None = None,
    ) -> CardAuthorizationAnalyticsReport:
        institution, generated = self._report_scope(
            institution_code,
            reference_date,
            generated_at,
        )
        records, source_digest = self._extract(source_events, reference_date)
        return self._aggregate(
            institution,
            reference_date,
            generated.astimezone(timezone.utc),
            records,
            source_digest,
        )

    def build_risk_report(
        self,
        institution_code: str,
        reference_date: date,
        source_events: Iterable[Mapping[str, object]],
        generated_at: datetime | None = None,
    ) -> CardAuthorizationRiskReport:
        institution, generated = self._report_scope(
            institution_code,
            reference_date,
            generated_at,
        )
        records, source_digest = self._extract(source_events, reference_date)
        return self._aggregate_risk(
            institution,
            reference_date,
            generated,
            records,
            source_digest,
        )

    def _report_scope(
        self,
        institution_code: str,
        reference_date: date,
        generated_at: datetime | None,
    ) -> tuple[str, datetime]:
        institution = self._required_text(institution_code, "institution_code")
        if not institution.isdigit() or len(institution) != 8:
            raise ValueError("institution_code must contain eight digits")
        if not isinstance(reference_date, date) or isinstance(reference_date, datetime):
            raise ValueError("reference_date must be a calendar date")
        generated = generated_at or datetime.now(timezone.utc)
        if not isinstance(generated, datetime) or generated.tzinfo is None:
            raise ValueError("generated_at must be timezone-aware")
        return institution, generated.astimezone(timezone.utc)

    def _extract(
        self,
        source_events: Iterable[Mapping[str, object]],
        reference_date: date,
    ) -> tuple[tuple[CardAuthorizationRecord, ...], str]:
        if source_events is None:
            raise ValueError("source_events are required")
        records = []
        seen_event_digests: dict[str, str] = {}
        seen_transactions = set()
        for event_number, event in enumerate(source_events, start=1):
            record = self._validate_event(event, event_number, reference_date)
            existing_digest = seen_event_digests.get(record.event_id)
            if existing_digest is not None:
                if existing_digest != record.source_digest:
                    raise ValueError(
                        f"event {event_number} reuses an eventId with different content"
                    )
                continue
            if record.transaction_id in seen_transactions:
                raise ValueError(
                    f"event {event_number} duplicates a transactionId"
                )
            seen_event_digests[record.event_id] = record.source_digest
            seen_transactions.add(record.transaction_id)
            records.append(record)
        ordered = tuple(sorted(records, key=lambda item: item.event_id))
        digest = hashlib.sha256()
        for record in ordered:
            self._update_text(digest, record.event_id)
            self._update_text(digest, record.source_digest)
        return ordered, digest.hexdigest()

    def _validate_event(
        self,
        event: Mapping[str, object],
        event_number: int,
        reference_date: date,
    ) -> CardAuthorizationRecord:
        if not isinstance(event, Mapping):
            raise ValueError(f"event {event_number} must be a mapping")
        event_fields = set(event)
        if event_fields & _SENSITIVE_FIELDS:
            raise ValueError(f"event {event_number} contains a sensitive field")
        if event_fields != _EXPECTED_FIELDS:
            raise ValueError(f"event {event_number} has an unsupported shape")
        if event.get("schemaVersion") != "1.0":
            raise ValueError(f"event {event_number} has an unsupported schemaVersion")
        if event.get("eventType") != "CARD_AUTHORIZATION_DECIDED":
            raise ValueError(f"event {event_number} has an unsupported eventType")
        event_id = self._required_text(event.get("eventId"), "eventId")
        transaction_id = self._required_text(
            event.get("transactionId"),
            "transactionId",
        )
        occurred_at = self._parse_timestamp(
            event.get("occurredAt"),
            event_number,
        )
        if occurred_at.date() != reference_date:
            raise ValueError(f"event {event_number} is outside the reference date")
        amount = self._amount(event.get("amount"), event_number)
        if event.get("currency") != "BRL":
            raise ValueError(f"event {event_number} has an unsupported currency")
        merchant_category = self._required_text(
            event.get("merchantCategory"),
            "merchantCategory",
        )
        if re.fullmatch(r"\d{4}", merchant_category) is None:
            raise ValueError(f"event {event_number} has an invalid merchantCategory")
        decision = self._required_text(event.get("decision"), "decision")
        if decision not in _DECISIONS:
            raise ValueError(f"event {event_number} has an unsupported decision")
        reason = self._required_text(event.get("reason"), "reason")
        risk_decision = self._required_text(
            event.get("riskDecision"),
            "riskDecision",
        )
        if risk_decision not in _RISK_DECISIONS:
            raise ValueError(f"event {event_number} has an unsupported riskDecision")
        risk_score = self._risk_score(event.get("riskScore"), event_number)
        requires_manual_review = event.get("requiresManualReview")
        if not isinstance(requires_manual_review, bool):
            raise ValueError(
                f"event {event_number} requiresManualReview must be boolean"
            )
        final_stage = self._required_text(event.get("finalStage"), "finalStage")
        stage_path = self._text_list(
            event.get("stagePath"),
            "stagePath",
            event_number,
            maximum=8,
        )
        risk_factors = self._text_list(
            event.get("riskFactors"),
            "riskFactors",
            event_number,
            maximum=64,
        )
        alert_types = self._text_list(
            event.get("alertTypes"),
            "alertTypes",
            event_number,
            maximum=64,
        )
        source_digest = self._required_text(
            event.get("sourceDigest"),
            "sourceDigest",
        )
        if re.fullmatch(r"[a-f0-9]{64}", source_digest) is None:
            raise ValueError(f"event {event_number} has an invalid sourceDigest")
        if not stage_path or stage_path[0] != "RECEIVED":
            raise ValueError(f"event {event_number} has an invalid stagePath")
        for previous, current in zip(stage_path, stage_path[1:]):
            if current not in _STAGE_TRANSITIONS.get(previous, frozenset()):
                raise ValueError(f"event {event_number} has an invalid stage transition")
        if final_stage != stage_path[-1]:
            raise ValueError(f"event {event_number} finalStage does not match stagePath")
        self._validate_outcome(
            event_number,
            decision,
            risk_decision,
            requires_manual_review,
            final_stage,
        )
        digest = self._event_digest(event)
        if not hmac.compare_digest(source_digest, digest):
            raise ValueError(f"event {event_number} sourceDigest does not match")
        return CardAuthorizationRecord(
            event_id,
            transaction_id,
            occurred_at,
            amount,
            merchant_category,
            decision,
            reason,
            risk_decision,
            risk_score,
            requires_manual_review,
            final_stage,
            stage_path,
            risk_factors,
            alert_types,
            source_digest,
        )

    def _validate_outcome(
        self,
        event_number: int,
        decision: str,
        risk_decision: str,
        requires_manual_review: bool,
        final_stage: str,
    ) -> None:
        if decision == "MANUAL_REVIEW":
            valid = (
                risk_decision == "REVIEW"
                and requires_manual_review
                and final_stage == "RISK_REVIEW"
            )
        elif decision == "AUTHORIZED":
            valid = (
                risk_decision == "APPROVE"
                and not requires_manual_review
                and final_stage == "AUTHORIZED"
            )
        else:
            valid = (
                not requires_manual_review
                and final_stage not in {"AUTHORIZED", "RISK_REVIEW"}
                and risk_decision != "REVIEW"
                and (risk_decision != "DECLINE" or final_stage == "RISK_DECLINED")
                and final_stage in {
                    "RISK_DECLINED",
                    "LOCAL_DECLINED",
                    "NETWORK_DECLINED",
                }
            )
        if not valid:
            raise ValueError(f"event {event_number} has inconsistent decisions")

    def _aggregate(
        self,
        institution_code: str,
        reference_date: date,
        generated_at: datetime,
        records: tuple[CardAuthorizationRecord, ...],
        source_digest: str,
    ) -> CardAuthorizationAnalyticsReport:
        mcc_values = defaultdict(lambda: {
            "transaction_count": 0,
            "authorized_count": 0,
            "manual_review_count": 0,
            "declined_count": 0,
            "attempted_volume": Decimal("0.00"),
            "authorized_volume": Decimal("0.00"),
            "declined_volume": Decimal("0.00"),
        })
        hour_values = defaultdict(lambda: {
            "transaction_count": 0,
            "authorized_count": 0,
            "authorized_volume": Decimal("0.00"),
        })
        decisions = Counter()
        reasons = Counter()
        risk_decisions = Counter()
        risk_factors = Counter()
        alert_types = Counter()
        attempted_volume = Decimal("0.00")
        authorized_volume = Decimal("0.00")
        declined_volume = Decimal("0.00")
        risk_scores = []
        authorized_count = 0
        manual_review_count = 0
        declined_count = 0
        for record in records:
            mcc = mcc_values[record.merchant_category]
            hour = hour_values[record.occurred_at.hour]
            mcc["transaction_count"] += 1
            mcc["attempted_volume"] += record.amount
            hour["transaction_count"] += 1
            attempted_volume += record.amount
            decisions[record.decision] += 1
            reasons[record.reason] += 1
            risk_decisions[record.risk_decision] += 1
            risk_factors.update(record.risk_factors)
            alert_types.update(record.alert_types)
            risk_scores.append(record.risk_score)
            if record.decision == "AUTHORIZED":
                authorized_count += 1
                mcc["authorized_count"] += 1
                mcc["authorized_volume"] += record.amount
                hour["authorized_count"] += 1
                hour["authorized_volume"] += record.amount
                authorized_volume += record.amount
            elif record.decision == "MANUAL_REVIEW":
                manual_review_count += 1
                mcc["manual_review_count"] += 1
            else:
                declined_count += 1
                mcc["declined_count"] += 1
                mcc["declined_volume"] += record.amount
                declined_volume += record.amount
        risk_scores.sort()
        average_score = (
            sum(risk_scores, Decimal("0"))
            / Decimal(len(risk_scores))
            if risk_scores else Decimal("0")
        ).quantize(_SCORE_SCALE, rounding=ROUND_HALF_UP)
        p95_score = self._percentile(risk_scores, 0.95)
        maximum_score = risk_scores[-1] if risk_scores else Decimal("0")
        merchant_categories = tuple(
            MerchantCategoryAggregate(
                category,
                values["transaction_count"],
                values["authorized_count"],
                values["manual_review_count"],
                values["declined_count"],
                values["attempted_volume"].quantize(_CENT),
                values["authorized_volume"].quantize(_CENT),
                values["declined_volume"].quantize(_CENT),
            )
            for category, values in sorted(mcc_values.items())
        )
        hours = tuple(
            HourAggregate(
                hour,
                values["transaction_count"],
                values["authorized_count"],
                values["authorized_volume"].quantize(_CENT),
            )
            for hour, values in sorted(hour_values.items())
        )
        return CardAuthorizationAnalyticsReport(
            institution_code,
            reference_date,
            generated_at,
            len(records),
            authorized_count,
            manual_review_count,
            declined_count,
            attempted_volume.quantize(_CENT),
            authorized_volume.quantize(_CENT),
            declined_volume.quantize(_CENT),
            average_score,
            p95_score,
            maximum_score,
            merchant_categories,
            self._counts(risk_decisions),
            self._counts(reasons),
            self._counts(risk_factors),
            self._counts(alert_types),
            hours,
            source_digest,
        )

    def _aggregate_risk(
        self,
        institution_code: str,
        reference_date: date,
        generated_at: datetime,
        records: tuple[CardAuthorizationRecord, ...],
        source_digest: str,
    ) -> CardAuthorizationRiskReport:
        decisions = Counter(record.risk_decision for record in records)
        bands = {
            label: {
                "records": [],
                "authorized_count": 0,
                "manual_review_count": 0,
                "declined_count": 0,
                "attempted_volume": Decimal("0.00"),
            }
            for label, _, _ in self._RISK_SCORE_BANDS
        }
        hours = {
            hour: {
                "records": [],
                "approve_count": 0,
                "review_count": 0,
                "decline_count": 0,
            }
            for hour in range(24)
        }
        outcome_counts = Counter()
        for record in records:
            band = self._risk_score_band(record.risk_score)
            band_values = bands[band]
            band_values["records"].append(record)
            band_values["attempted_volume"] += record.amount
            band_values[f"{record.decision.lower()}_count"] += 1
            hour_values = hours[record.occurred_at.hour]
            hour_values["records"].append(record)
            hour_values[f"{record.risk_decision.lower()}_count"] += 1
            outcome_counts[record.decision] += 1
        score_bands = tuple(
            RiskScoreBandAggregate(
                label,
                len(values["records"]),
                values["authorized_count"],
                values["manual_review_count"],
                values["declined_count"],
                values["attempted_volume"].quantize(_CENT),
                self._mean_risk_score(values["records"]),
                self._maximum_risk_score(values["records"]),
            )
            for label, _, _ in self._RISK_SCORE_BANDS
            for values in (bands[label],)
        )
        risk_hours = tuple(
            RiskHourAggregate(
                hour,
                len(values["records"]),
                values["approve_count"],
                values["review_count"],
                values["decline_count"],
                self._mean_risk_score(values["records"]),
                self._maximum_risk_score(values["records"]),
            )
            for hour, values in sorted(hours.items())
        )
        return CardAuthorizationRiskReport(
            institution_code,
            reference_date,
            generated_at,
            len(records),
            outcome_counts["AUTHORIZED"],
            outcome_counts["MANUAL_REVIEW"],
            outcome_counts["DECLINED"],
            self._counts(decisions),
            score_bands,
            self._risk_dimensions(records, "alert_types"),
            self._risk_dimensions(records, "risk_factors"),
            risk_hours,
            source_digest,
        )

    def _risk_dimensions(
        self,
        records: tuple[CardAuthorizationRecord, ...],
        field: str,
    ) -> tuple[RiskDimensionAggregate, ...]:
        values = defaultdict(lambda: {
            "transaction_ids": set(),
            "authorized_count": 0,
            "manual_review_count": 0,
            "declined_count": 0,
            "attempted_volume": Decimal("0.00"),
        })
        for record in records:
            for name in set(getattr(record, field)):
                aggregate = values[name]
                if record.transaction_id in aggregate["transaction_ids"]:
                    continue
                aggregate["transaction_ids"].add(record.transaction_id)
                aggregate[f"{record.decision.lower()}_count"] += 1
                aggregate["attempted_volume"] += record.amount
        return tuple(
            RiskDimensionAggregate(
                name,
                len(aggregate["transaction_ids"]),
                aggregate["authorized_count"],
                aggregate["manual_review_count"],
                aggregate["declined_count"],
                aggregate["attempted_volume"].quantize(_CENT),
            )
            for name, aggregate in sorted(values.items())
        )

    def _risk_score_band(self, score: Decimal) -> str:
        for index, (label, lower, upper) in enumerate(self._RISK_SCORE_BANDS):
            if lower <= score < upper or (
                index == len(self._RISK_SCORE_BANDS) - 1
                and score == upper
            ):
                return label
        raise ValueError("risk score is outside supported bands")

    def _mean_risk_score(
        self,
        records: list[CardAuthorizationRecord],
    ) -> Decimal:
        if not records:
            return Decimal("0").quantize(_SCORE_SCALE)
        return (
            sum((record.risk_score for record in records), Decimal("0"))
            / Decimal(len(records))
        ).quantize(_SCORE_SCALE, rounding=ROUND_HALF_UP)

    def _maximum_risk_score(
        self,
        records: list[CardAuthorizationRecord],
    ) -> Decimal:
        if not records:
            return Decimal("0").quantize(_SCORE_SCALE)
        return max(record.risk_score for record in records).quantize(
            _SCORE_SCALE,
            rounding=ROUND_HALF_UP,
        )

    def _percentile(
        self,
        ordered_values: list[Decimal],
        percentile: float,
    ) -> Decimal:
        if not ordered_values:
            return Decimal("0")
        index = max(0, math.ceil(len(ordered_values) * percentile) - 1)
        return ordered_values[index].quantize(
            _SCORE_SCALE,
            rounding=ROUND_HALF_UP,
        )

    def _counts(self, counts: Counter) -> tuple[NamedCount, ...]:
        return tuple(
            NamedCount(name, count)
            for name, count in sorted(counts.items())
        )

    def _event_digest(self, event: Mapping[str, object]) -> str:
        digest = hashlib.sha256()
        for field in _SCALAR_DIGEST_FIELDS:
            value = event[field]
            if field == "requiresManualReview":
                value = "true" if value else "false"
            self._update_text(digest, str(value))
        for field in _LIST_DIGEST_FIELDS:
            values = event[field]
            digest.update(struct.pack(">I", len(values)))
            for value in values:
                self._update_text(digest, value)
        return digest.hexdigest()

    def _update_text(self, digest, value: str) -> None:
        encoded = value.encode("utf-8")
        digest.update(struct.pack(">I", len(encoded)))
        digest.update(encoded)

    def _amount(self, value: object, event_number: int) -> Decimal:
        if not isinstance(value, str):
            raise ValueError(f"event {event_number} amount must be a string")
        try:
            amount = Decimal(value)
            canonical = format(
                amount.quantize(_CENT, rounding=ROUND_HALF_UP),
                ".2f",
            )
        except (InvalidOperation, ValueError):
            raise ValueError(f"event {event_number} has an invalid amount") from None
        if (
            not amount.is_finite()
            or amount <= 0
            or amount.as_tuple().exponent < -2
            or canonical != value
        ):
            raise ValueError(f"event {event_number} has an invalid amount")
        return amount.quantize(_CENT)

    def _risk_score(self, value: object, event_number: int) -> Decimal:
        if not isinstance(value, str) or len(value) > 32:
            raise ValueError(f"event {event_number} riskScore must be a string")
        try:
            score = Decimal(value)
        except (InvalidOperation, ValueError):
            raise ValueError(f"event {event_number} has an invalid riskScore") from None
        if (
            not score.is_finite()
            or score < 0
            or score > 1
            or format(score.normalize(), "f") != value
        ):
            raise ValueError(f"event {event_number} has an invalid riskScore")
        return score

    def _parse_timestamp(self, value: object, event_number: int) -> datetime:
        if not isinstance(value, str) or len(value) > 64:
            raise ValueError(f"event {event_number} occurredAt must be a string")
        try:
            timestamp = datetime.fromisoformat(value.replace("Z", "+00:00"))
        except ValueError:
            raise ValueError(f"event {event_number} has an invalid occurredAt") from None
        if timestamp.tzinfo is None:
            raise ValueError(f"event {event_number} occurredAt must include a timezone")
        return timestamp.astimezone(timezone.utc)

    def _text_list(
        self,
        value: object,
        field: str,
        event_number: int,
        maximum: int,
    ) -> tuple[str, ...]:
        if not isinstance(value, list) or len(value) > maximum:
            raise ValueError(f"event {event_number} {field} must be a bounded list")
        result = []
        for item in value:
            text = self._required_text(item, field)
            if len(text) > 128:
                raise ValueError(f"event {event_number} {field} contains a long value")
            result.append(text)
        return tuple(result)

    def _required_text(self, value: object, field: str) -> str:
        if (
            not isinstance(value, str)
            or not value
            or not value.strip()
            or value != value.strip()
            or len(value) > 256
        ):
            raise ValueError(f"{field} must be canonical non-empty text")
        return value
