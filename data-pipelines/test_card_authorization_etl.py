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


if __name__ == "__main__":
    unittest.main()
