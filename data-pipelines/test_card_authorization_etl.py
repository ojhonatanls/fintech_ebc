# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import copy
import hashlib
import json
import struct
import unittest
from datetime import date, datetime, timezone
from decimal import Decimal

from card_authorization_etl import CardAuthorizationAnalyticsETL


_SCALARS = (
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
_LISTS = ("stagePath", "riskFactors", "alertTypes")


def _update_text(digest, value):
    encoded = value.encode("utf-8")
    digest.update(struct.pack(">I", len(encoded)))
    digest.update(encoded)


def _signed_event(
    event_id,
    transaction_id,
    decision="AUTHORIZED",
    risk_decision="APPROVE",
    risk_score="0.1",
    amount="125.50",
    merchant_category="5411",
    reason="AUTORIZACAO_APROVADA",
    manual_review=False,
    final_stage="AUTHORIZED",
    stage_path=None,
    risk_factors=None,
    alert_types=None,
    occurred_at="2026-12-07T10:15:30Z",
):
    if stage_path is None:
        if decision == "AUTHORIZED":
            stage_path = [
                "RECEIVED",
                "CONTRACT_VALIDATED",
                "RISK_APPROVED",
                "LOCAL_APPROVED",
                "NETWORK_PENDING",
                "AUTHORIZED",
            ]
        elif decision == "MANUAL_REVIEW":
            stage_path = [
                "RECEIVED",
                "CONTRACT_VALIDATED",
                "RISK_REVIEW",
            ]
        elif risk_decision == "DECLINE":
            stage_path = [
                "RECEIVED",
                "CONTRACT_VALIDATED",
                "RISK_DECLINED",
            ]
        elif final_stage == "LOCAL_DECLINED":
            stage_path = [
                "RECEIVED",
                "CONTRACT_VALIDATED",
                "RISK_APPROVED",
                "LOCAL_DECLINED",
            ]
        else:
            stage_path = [
                "RECEIVED",
                "CONTRACT_VALIDATED",
                "RISK_APPROVED",
                "LOCAL_APPROVED",
                "NETWORK_PENDING",
                "NETWORK_DECLINED",
            ]
    event = {
        "schemaVersion": "1.0",
        "eventType": "CARD_AUTHORIZATION_DECIDED",
        "eventId": event_id,
        "transactionId": transaction_id,
        "occurredAt": occurred_at,
        "amount": amount,
        "currency": "BRL",
        "merchantCategory": merchant_category,
        "decision": decision,
        "reason": reason,
        "riskDecision": risk_decision,
        "riskScore": risk_score,
        "requiresManualReview": manual_review,
        "finalStage": final_stage,
        "stagePath": stage_path,
        "riskFactors": risk_factors or [],
        "alertTypes": alert_types or [],
    }
    digest = hashlib.sha256()
    for field in _SCALARS:
        value = event[field]
        if field == "requiresManualReview":
            value = "true" if value else "false"
        _update_text(digest, str(value))
    for field in _LISTS:
        digest.update(struct.pack(">I", len(event[field])))
        for value in event[field]:
            _update_text(digest, value)
    event["sourceDigest"] = digest.hexdigest()
    return event


class CardAuthorizationAnalyticsEtlTest(unittest.TestCase):
    def test_java_event_contract_matches_golden_digest(self):
        event = _signed_event(
            "evt-card-0001",
            "card-tx-0001",
            risk_factors=["LOW_AMOUNT", "KNOWN_MERCHANT"],
        )
        self.assertEqual(
            "4364fcd0de1d2445d0cf0e9b7b20c2aca1d90d7fb4c6d81fc5a51cb4f7adcc10",
            event["sourceDigest"],
        )
        report = CardAuthorizationAnalyticsETL().build_report(
            "12345678",
            date(2026, 12, 7),
            [event],
        )
        self.assertEqual(1, report.authorized_count)

    def test_builds_mcc_hour_and_decision_aggregates(self):
        events = [
            _signed_event(
                "evt-001",
                "card-tx-001",
                risk_factors=["LOW_AMOUNT"],
            ),
            _signed_event(
                "evt-002",
                "card-tx-002",
                decision="MANUAL_REVIEW",
                risk_decision="REVIEW",
                risk_score="0.35",
                amount="200.00",
                reason="FRAUD_REVIEW",
                manual_review=True,
                final_stage="RISK_REVIEW",
                risk_factors=["DEVICE_CHANGE"],
                alert_types=["VELOCITY"],
                occurred_at="2026-12-07T10:45:00Z",
            ),
            _signed_event(
                "evt-003",
                "card-tx-003",
                decision="DECLINED",
                risk_decision="DECLINE",
                risk_score="0.9",
                amount="75.25",
                reason="FRAUD_DECLINE",
                final_stage="RISK_DECLINED",
            ),
        ]

        report = CardAuthorizationAnalyticsETL().build_report(
            "12345678",
            date(2026, 12, 7),
            events,
            datetime(2026, 12, 8, 0, 0, tzinfo=timezone.utc),
        )

        self.assertEqual(3, report.transaction_count)
        self.assertEqual(1, report.authorized_count)
        self.assertEqual(1, report.manual_review_count)
        self.assertEqual(1, report.declined_count)
        self.assertEqual(Decimal("400.75"), report.attempted_volume)
        self.assertEqual(Decimal("125.50"), report.authorized_volume)
        self.assertEqual(Decimal("75.25"), report.declined_volume)
        self.assertEqual(Decimal("0.450000"), report.average_risk_score)
        self.assertEqual(Decimal("0.900000"), report.p95_risk_score)
        self.assertEqual(3, report.merchant_categories[0].transaction_count)
        self.assertEqual(3, report.hours[0].transaction_count)
        payload = json.loads(report.to_json())
        self.assertEqual("12345678", payload["institutionCode"])
        self.assertEqual("400.75", payload["attemptedVolume"])
        self.assertIn("merchant_category", report.to_csv())

    def test_accepts_identical_delivery_once_and_rejects_conflicting_reuse(self):
        event = _signed_event("evt-repeat", "card-tx-repeat")
        repeated = CardAuthorizationAnalyticsETL().build_report(
            "12345678",
            date(2026, 12, 7),
            [event, copy.deepcopy(event)],
        )
        self.assertEqual(1, repeated.transaction_count)

        conflicting = _signed_event(
            "evt-repeat",
            "card-tx-repeat",
            amount="126.50",
        )
        with self.assertRaisesRegex(ValueError, "reuses an eventId"):
            CardAuthorizationAnalyticsETL().build_report(
                "12345678",
                date(2026, 12, 7),
                [event, conflicting],
            )

    def test_rejects_tampering_sensitive_fields_and_invalid_stage_paths(self):
        tampered = _signed_event("evt-tampered", "card-tx-tampered")
        tampered["amount"] = "999.00"
        with self.assertRaisesRegex(ValueError, "sourceDigest"):
            CardAuthorizationAnalyticsETL().build_report(
                "12345678",
                date(2026, 12, 7),
                [tampered],
            )

        sensitive = _signed_event("evt-sensitive", "card-tx-sensitive")
        sensitive["cardToken"] = "not-allowed"
        with self.assertRaisesRegex(ValueError, "sensitive"):
            CardAuthorizationAnalyticsETL().build_report(
                "12345678",
                date(2026, 12, 7),
                [sensitive],
            )

        invalid_path = _signed_event("evt-path", "card-tx-path")
        invalid_path["stagePath"] = ["RECEIVED", "AUTHORIZED"]
        with self.assertRaisesRegex(ValueError, "stage transition"):
            CardAuthorizationAnalyticsETL().build_report(
                "12345678",
                date(2026, 12, 7),
                [invalid_path],
            )

    def test_aggregates_ten_thousand_authorizations(self):
        events = [
            _signed_event(
                f"evt-volume-{index:05d}",
                f"card-tx-volume-{index:05d}",
                amount="10.00",
                merchant_category=f"{5411 + (index % 3):04d}",
                risk_score=(
                    "0" if index % 10 == 0 else f"0.{index % 10}"
                ),
                occurred_at=(
                    f"2026-12-07T{index % 24:02d}:00:00Z"
                ),
            )
            for index in range(10_000)
        ]

        report = CardAuthorizationAnalyticsETL().build_report(
            "12345678",
            date(2026, 12, 7),
            events,
        )

        self.assertEqual(10_000, report.transaction_count)
        self.assertEqual(10_000, report.authorized_count)
        self.assertEqual(Decimal("100000.00"), report.authorized_volume)
        self.assertEqual(3, len(report.merchant_categories))


class CardAuthorizationRiskReportTest(unittest.TestCase):
    def setUp(self):
        self.etl = CardAuthorizationAnalyticsETL()
        self.reference_date = date(2026, 12, 7)

    def _report(self, events, generated_at=None):
        return self.etl.build_risk_report(
            "12345678",
            self.reference_date,
            events,
            generated_at,
        )

    def test_builds_closed_open_risk_score_bands(self):
        events = [
            _signed_event(
                f"evt-band-{index}",
                f"card-tx-band-{index}",
                risk_score=score,
            )
            for index, score in enumerate(
                ("0", "0.199999", "0.2", "0.4", "0.6", "0.8", "1")
            )
        ]

        report = self._report(events)

        self.assertEqual(
            [
                "0.00-0.20",
                "0.20-0.40",
                "0.40-0.60",
                "0.60-0.80",
                "0.80-1.00",
            ],
            [band.band for band in report.score_bands],
        )
        self.assertEqual([2, 1, 1, 1, 2], [
            band.transaction_count for band in report.score_bands
        ])
        self.assertEqual(Decimal("0.100000"), report.score_bands[0].average_risk_score)
        self.assertEqual(Decimal("1.000000"), report.score_bands[-1].maximum_risk_score)

    def test_score_band_sums_match_report_outcome_totals_and_amounts(self):
        events = [
            _signed_event("evt-a", "tx-a", amount="100.00", risk_score="0.1"),
            _signed_event(
                "evt-b",
                "tx-b",
                decision="MANUAL_REVIEW",
                risk_decision="REVIEW",
                risk_score="0.35",
                amount="200.00",
                reason="FRAUD_REVIEW",
                manual_review=True,
                final_stage="RISK_REVIEW",
            ),
            _signed_event(
                "evt-c",
                "tx-c",
                decision="DECLINED",
                risk_decision="DECLINE",
                risk_score="0.9",
                amount="50.00",
                reason="FRAUD_DECLINE",
                final_stage="RISK_DECLINED",
            ),
        ]

        report = self._report(events)

        self.assertEqual(3, sum(row.transaction_count for row in report.score_bands))
        self.assertEqual(1, sum(row.authorized_count for row in report.score_bands))
        self.assertEqual(1, sum(row.manual_review_count for row in report.score_bands))
        self.assertEqual(1, sum(row.declined_count for row in report.score_bands))
        self.assertEqual(
            Decimal("350.00"),
            sum((row.attempted_volume for row in report.score_bands), Decimal("0.00")),
        )
        self.assertEqual(3, report.transaction_count)
        self.assertEqual(1, report.authorized_count)
        self.assertEqual(1, report.manual_review_count)
        self.assertEqual(1, report.declined_count)

    def test_hourly_report_has_all_hours_and_uses_utc(self):
        events = [
            _signed_event(
                "evt-hour-1",
                "tx-hour-1",
                risk_score="0.2",
                occurred_at="2026-12-07T01:15:00-03:00",
            ),
            _signed_event(
                "evt-hour-2",
                "tx-hour-2",
                decision="MANUAL_REVIEW",
                risk_decision="REVIEW",
                risk_score="0.8",
                reason="FRAUD_REVIEW",
                manual_review=True,
                final_stage="RISK_REVIEW",
                occurred_at="2026-12-07T01:45:00-03:00",
            ),
            _signed_event(
                "evt-hour-3",
                "tx-hour-3",
                decision="DECLINED",
                risk_decision="DECLINE",
                risk_score="0.9",
                reason="FRAUD_DECLINE",
                final_stage="RISK_DECLINED",
                occurred_at="2026-12-07T23:30:00Z",
            ),
        ]

        report = self._report(events)
        hour_four = report.hours[4]
        hour_twenty_three = report.hours[23]

        self.assertEqual(list(range(24)), [item.hour for item in report.hours])
        self.assertEqual(2, hour_four.transaction_count)
        self.assertEqual(1, hour_four.approve_count)
        self.assertEqual(1, hour_four.review_count)
        self.assertEqual(0, hour_four.decline_count)
        self.assertEqual(Decimal("0.500000"), hour_four.average_risk_score)
        self.assertEqual(1, hour_twenty_three.transaction_count)
        self.assertEqual(1, hour_twenty_three.decline_count)
        self.assertEqual(0, report.hours[3].transaction_count)

    def test_alert_and_factor_counts_measure_unique_transactions(self):
        events = [
            _signed_event(
                "evt-alert-a",
                "tx-alert-a",
                alert_types=["VELOCITY", "VELOCITY"],
                risk_factors=["DEVICE_CHANGE", "DEVICE_CHANGE"],
            ),
            _signed_event(
                "evt-alert-b",
                "tx-alert-b",
                decision="MANUAL_REVIEW",
                risk_decision="REVIEW",
                reason="FRAUD_REVIEW",
                manual_review=True,
                final_stage="RISK_REVIEW",
                alert_types=["VELOCITY", "GEO_MISMATCH"],
                risk_factors=["DEVICE_CHANGE", "NEW_DEVICE"],
            ),
            _signed_event(
                "evt-alert-c",
                "tx-alert-c",
                decision="DECLINED",
                risk_decision="DECLINE",
                reason="FRAUD_DECLINE",
                final_stage="RISK_DECLINED",
                alert_types=["GEO_MISMATCH"],
                risk_factors=["NEW_DEVICE"],
            ),
        ]

        report = self._report(events)
        alerts = {item.name: item for item in report.alert_types}
        factors = {item.name: item for item in report.risk_factors}

        self.assertEqual(2, alerts["VELOCITY"].transaction_count)
        self.assertEqual(1, alerts["VELOCITY"].authorized_count)
        self.assertEqual(1, alerts["VELOCITY"].manual_review_count)
        self.assertEqual(2, alerts["GEO_MISMATCH"].transaction_count)
        self.assertEqual(1, alerts["GEO_MISMATCH"].manual_review_count)
        self.assertEqual(1, alerts["GEO_MISMATCH"].declined_count)
        self.assertEqual(2, factors["DEVICE_CHANGE"].transaction_count)
        self.assertEqual(2, factors["NEW_DEVICE"].transaction_count)
        self.assertEqual(
            Decimal("251.00"),
            alerts["VELOCITY"].attempted_volume,
        )

    def test_report_serialization_is_stable_and_contains_no_event_identifiers(self):
        events = [
            _signed_event(
                "evt-private-a",
                "transaction-private-a",
                risk_factors=["LOW_AMOUNT"],
                alert_types=["VELOCITY"],
            ),
            _signed_event(
                "evt-private-b",
                "transaction-private-b",
                decision="MANUAL_REVIEW",
                risk_decision="REVIEW",
                reason="FRAUD_REVIEW",
                manual_review=True,
                final_stage="RISK_REVIEW",
                alert_types=["DEVICE_CHANGE"],
            ),
        ]
        generated_at = datetime(2026, 12, 8, 3, 0, tzinfo=timezone.utc)

        first = self._report(events, generated_at)
        second = self._report(list(reversed(events)), generated_at)
        payload = first.to_json()
        decoded = json.loads(payload)

        self.assertEqual(first.to_json(), second.to_json())
        self.assertEqual("1.0", decoded["schemaVersion"])
        self.assertEqual("12345678", decoded["institutionCode"])
        self.assertEqual("2026-12-07", decoded["referenceDate"])
        self.assertEqual(24, len(decoded["hours"]))
        self.assertEqual(5, len(decoded["scoreBands"]))
        self.assertEqual(64, len(decoded["sourceDigest"]))
        self.assertNotIn("evt-private-a", payload)
        self.assertNotIn("transaction-private-a", payload)
        self.assertNotIn("sourceDigest", payload.split('"riskDecisions"', 1)[0])

    def test_empty_input_produces_complete_zero_filled_dimensions(self):
        report = self._report([])

        self.assertEqual(0, report.transaction_count)
        self.assertEqual((), report.risk_decisions)
        self.assertEqual(5, len(report.score_bands))
        self.assertTrue(all(row.transaction_count == 0 for row in report.score_bands))
        self.assertTrue(all(row.average_risk_score == Decimal("0.000000") for row in report.score_bands))
        self.assertEqual(24, len(report.hours))
        self.assertTrue(all(row.transaction_count == 0 for row in report.hours))
        self.assertEqual((), report.alert_types)
        self.assertEqual((), report.risk_factors)

    def test_rejects_invalid_report_scope(self):
        with self.assertRaisesRegex(ValueError, "eight digits"):
            self.etl.build_risk_report("123", self.reference_date, [])

        with self.assertRaisesRegex(ValueError, "calendar date"):
            self.etl.build_risk_report(
                "12345678",
                datetime(2026, 12, 7, tzinfo=timezone.utc),
                [],
            )

        with self.assertRaisesRegex(ValueError, "timezone-aware"):
            self._report([], datetime(2026, 12, 7))

    def test_reuses_event_validation_for_sensitive_and_tampered_data(self):
        tampered = _signed_event("evt-tampered-risk", "tx-tampered-risk")
        tampered["riskScore"] = "0.9"
        with self.assertRaisesRegex(ValueError, "sourceDigest"):
            self._report([tampered])

        sensitive = _signed_event("evt-sensitive-risk", "tx-sensitive-risk")
        sensitive["pan"] = "4111111111111111"
        with self.assertRaisesRegex(ValueError, "sensitive"):
            self._report([sensitive])

        with self.assertRaisesRegex(ValueError, "outside the reference date"):
            self._report([
                _signed_event(
                    "evt-wrong-date",
                    "tx-wrong-date",
                    occurred_at="2026-12-06T23:59:59Z",
                )
            ])

    def test_risk_decision_counts_are_sorted_and_distinct_from_outcomes(self):
        events = [
            _signed_event("evt-approved", "tx-approved", risk_score="0.1"),
            _signed_event(
                "evt-reviewed",
                "tx-reviewed",
                decision="MANUAL_REVIEW",
                risk_decision="REVIEW",
                reason="FRAUD_REVIEW",
                manual_review=True,
                final_stage="RISK_REVIEW",
            ),
            _signed_event(
                "evt-declined",
                "tx-declined",
                decision="DECLINED",
                risk_decision="DECLINE",
                reason="FRAUD_DECLINE",
                final_stage="RISK_DECLINED",
            ),
        ]

        report = self._report(events)

        self.assertEqual(
            [("APPROVE", 1), ("DECLINE", 1), ("REVIEW", 1)],
            [(item.name, item.count) for item in report.risk_decisions],
        )
        self.assertEqual(1, report.authorized_count)
        self.assertEqual(1, report.manual_review_count)
        self.assertEqual(1, report.declined_count)
        serialized = report.as_dict()
        self.assertEqual(
            [{"name": "APPROVE", "count": 1},
             {"name": "DECLINE", "count": 1},
             {"name": "REVIEW", "count": 1}],
            serialized["riskDecisions"],
        )

    def test_handles_duplicate_event_delivery_without_double_counting(self):
        event = _signed_event(
            "evt-risk-replayed",
            "tx-risk-replayed",
            risk_factors=["DEVICE_CHANGE"],
            alert_types=["VELOCITY"],
        )

        report = self._report([event, copy.deepcopy(event)])

        self.assertEqual(1, report.transaction_count)
        self.assertEqual(1, report.score_bands[0].transaction_count)
        self.assertEqual(1, report.alert_types[0].transaction_count)
        self.assertEqual(1, report.risk_factors[0].transaction_count)

    def test_aggregates_ten_thousand_risk_events(self):
        events = [
            _signed_event(
                f"evt-risk-volume-{index:05d}",
                f"tx-risk-volume-{index:05d}",
                risk_score=(
                    "0" if index % 10 == 0 else f"0.{index % 10}"
                ),
                amount="2.50",
                risk_factors=[f"FACTOR_{index % 4}"],
                alert_types=[f"ALERT_{index % 3}"],
                occurred_at=f"2026-12-07T{index % 24:02d}:00:00Z",
            )
            for index in range(10_000)
        ]

        report = self._report(events)

        self.assertEqual(10_000, report.transaction_count)
        self.assertEqual(10_000, sum(row.transaction_count for row in report.score_bands))
        self.assertEqual(10_000, sum(row.transaction_count for row in report.hours))
        self.assertEqual(4, len(report.risk_factors))
        self.assertEqual(3, len(report.alert_types))
        self.assertEqual(
            Decimal("25000.00"),
            sum((row.attempted_volume for row in report.score_bands), Decimal("0.00")),
        )


if __name__ == "__main__":
    unittest.main()
