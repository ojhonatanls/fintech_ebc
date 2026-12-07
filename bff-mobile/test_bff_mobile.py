import copy
import hashlib
import unittest
from decimal import Decimal

from mobile_home_aggregator import MobileHomeAggregator
from sdui_payload_builder import ComponentSpec, FeatureFlag, SduiPayloadBuilder


def _refund_event(
    refund_id="refund-2026-001",
    recipient_id="customer-77",
    amount="200.00",
    status="ACCEPTED",
    reason="OPERATIONAL_FAILURE",
    processed_at="2026-12-07T10:15:30Z",
):
    channels = ["push"]
    if status != "PROCESSING" or reason == "FRAUD":
        channels.append("email")
    if (
        reason == "FRAUD"
        or status == "REJECTED"
        or Decimal(amount) >= Decimal("5000.00")
    ):
        channels.append("sms")
    if status == "REJECTED":
        channels.append("webhook")
    priority = (
        "CRITICAL"
        if (
            reason == "FRAUD"
            or status == "REJECTED"
            or Decimal(amount) >= Decimal("5000.00")
        )
        else "NORMAL"
    )
    payload = {
        "event": "PIX_MED_REFUND_STATUS",
        "transactionId": "E2E-2026-001",
        "refundId": refund_id,
        "amount": amount,
        "status": status,
        "reason": reason,
        "protocol": "MED-001",
        "processedAt": processed_at,
    }
    event = {
        "schemaVersion": "1.0",
        "eventType": "PIX_MED_REFUND_STATUS_V1",
        "notificationId": f"pix-med-refund:{refund_id}",
        "recipientId": recipient_id,
        "channels": channels,
        "priority": priority,
        "payload": payload,
    }
    values = (
        event["schemaVersion"],
        event["eventType"],
        event["notificationId"],
        event["recipientId"],
        ",".join(channels),
        priority,
        payload["event"],
        payload["transactionId"],
        payload["refundId"],
        payload["amount"],
        payload["status"],
        payload["reason"],
        payload["protocol"],
        payload["processedAt"],
    )
    canonical = "".join(
        f"{len(value.encode('utf-8'))}:{value}\n"
        for value in values
    )
    event["sourceDigest"] = hashlib.sha256(
        canonical.encode("utf-8")
    ).hexdigest()
    return event


class HomeSource:
    def get_balance(self, customer_id):
        return {"amount": "1520.5", "currency": "BRL", "asOf": "2026-12-04T10:00:00-03:00"}

    def get_open_invoice(self, customer_id):
        return {
            "invoiceId": "invoice-840",
            "amount": "348.90",
            "dueDate": "2026-12-15",
            "status": "OPEN",
        }

    def get_pix_limit(self, customer_id):
        return {
            "available": "5000.00",
            "dailyRemaining": "1800.00",
            "currency": "BRL",
            "resetsAt": "2026-12-05T00:00:00-03:00",
        }


class RiskSource:
    def __init__(self, assessment):
        self.assessment = assessment

    def get_latest_risk_assessment(self, customer_id):
        return self.assessment


class PixRefundSource:
    def __init__(self, events):
        self.events = events

    def get_recent_refund_events(self, customer_id):
        return self.events


class BffMobileTest(unittest.TestCase):
    def test_aggregates_home_balance_invoice_and_pix_limit(self):
        home = MobileHomeAggregator(HomeSource()).aggregate(" customer-77 ")

        self.assertFalse(home.partial)
        self.assertEqual("customer-77", home.customer_id)
        self.assertEqual("1520.50", home.sections["balance"].data["amount"])
        self.assertEqual("invoice-840", home.sections["openInvoice"].data["invoiceId"])
        self.assertEqual("1800.00", home.sections["pixLimit"].data["dailyRemaining"])

    def test_includes_risk_domain_assessment_in_mobile_home(self):
        source = RiskSource({
            "transactionId": "PIX-9001",
            "decision": "REVIEW",
            "score": 420,
            "reason": "AML_ALERT",
            "factors": ["AML_SUSPICIOUS_STRUCTURING"],
            "alertTypes": ["SUSPICIOUS_STRUCTURING"],
            "requiresManualReview": True,
        })

        home = MobileHomeAggregator(HomeSource(), risk_source=source).aggregate(
            "customer-77"
        )

        self.assertFalse(home.partial)
        risk = home.sections["riskAssessment"].data
        self.assertEqual("REVIEW", risk["decision"])
        self.assertEqual(420, risk["score"])
        self.assertEqual(["SUSPICIOUS_STRUCTURING"], risk["alertTypes"])
        self.assertTrue(risk["requiresManualReview"])
        self.assertNotIn("transactionId", risk)

    def test_marks_inconsistent_risk_contract_unavailable(self):
        source = RiskSource({
            "decision": "REVIEW",
            "score": 420,
            "reason": "AML_ALERT",
            "factors": [],
            "alertTypes": [],
            "requiresManualReview": False,
        })

        home = MobileHomeAggregator(HomeSource(), risk_source=source).aggregate(
            "customer-77"
        )

        self.assertTrue(home.partial)
        self.assertEqual("unavailable", home.sections["riskAssessment"].status)
        self.assertEqual("UPSTREAM_ERROR", home.sections["riskAssessment"].error_code)

    def test_includes_verified_pix_med_refunds_in_mobile_home(self):
        source = PixRefundSource([_refund_event()])

        home = MobileHomeAggregator(
            HomeSource(),
            pix_refund_source=source,
        ).aggregate("customer-77")

        self.assertFalse(home.partial)
        section = home.sections["pixRefunds"]
        self.assertEqual("available", section.status)
        self.assertEqual(1, section.data["totalCount"])
        self.assertEqual(1, section.data["pendingCount"])
        self.assertEqual("200.00", section.data["totalAmount"])
        self.assertEqual("refund-2026-001", section.data["items"][0]["refundId"])
        self.assertNotIn("transactionId", section.data["items"][0])
        self.assertNotIn("recipientId", section.data["items"][0])

    def test_java_pix_med_event_matches_golden_digest_and_rejects_tampering(self):
        event = _refund_event()
        self.assertEqual(
            "792be3354fdc35bf6345ae35a75c3fbb999105d45d91e068cefd55567e93d1cf",
            event["sourceDigest"],
        )
        changed = copy.deepcopy(event)
        changed["payload"]["amount"] = "900.00"

        home = MobileHomeAggregator(
            HomeSource(),
            pix_refund_source=PixRefundSource([changed]),
        ).aggregate("customer-77")

        self.assertTrue(home.partial)
        self.assertEqual("unavailable", home.sections["pixRefunds"].status)
        self.assertEqual("UPSTREAM_ERROR", home.sections["pixRefunds"].error_code)

    def test_deduplicates_refunds_and_rejects_cross_customer_events(self):
        event = _refund_event()
        duplicate_home = MobileHomeAggregator(
            HomeSource(),
            pix_refund_source=PixRefundSource([event, copy.deepcopy(event)]),
        ).aggregate("customer-77")
        self.assertEqual(
            1,
            duplicate_home.sections["pixRefunds"].data["totalCount"],
        )

        foreign_home = MobileHomeAggregator(
            HomeSource(),
            pix_refund_source=PixRefundSource([
                _refund_event(recipient_id="customer-88"),
            ]),
        ).aggregate("customer-77")
        self.assertEqual("unavailable", foreign_home.sections["pixRefunds"].status)

    def test_limits_mobile_items_while_aggregating_a_thousand_refunds(self):
        events = [
            _refund_event(
                refund_id=f"refund-volume-{index:04d}",
                amount="20.00",
            )
            for index in range(1000)
        ]

        home = MobileHomeAggregator(
            HomeSource(),
            pix_refund_source=PixRefundSource(events),
        ).aggregate("customer-77")

        section = home.sections["pixRefunds"].data
        self.assertEqual(1000, section["totalCount"])
        self.assertEqual(100, len(section["items"]))
        self.assertEqual("20000.00", section["totalAmount"])

    def test_builds_version_aware_sdui_payload_with_enabled_flags(self):
        builder = SduiPayloadBuilder()
        payload = builder.build(
            "4.2.0",
            [
                ComponentSpec("welcome", "text", {"value": "Olá"}),
                ComponentSpec(
                    "pix-shortcut",
                    "action",
                    {"label": "Fazer Pix", "destination": {"screen": "pix"}},
                    feature_flag="pix_shortcut",
                    minimum_version="4.0.0",
                ),
                ComponentSpec(
                    "new-card",
                    "card",
                    {"title": "Novidade"},
                    feature_flag="new_card",
                    minimum_version="5.0.0",
                ),
            ],
            [
                FeatureFlag("pix_shortcut", True, minimum_version="4.1.0"),
                FeatureFlag("new_card", True),
            ],
        )

        self.assertEqual("home", payload["screen"])
        self.assertEqual(["welcome", "pix-shortcut"], [
            component["id"] for component in payload["components"]
        ])
        self.assertEqual("pix", payload["components"][1]["properties"]["destination"]["screen"])


if __name__ == "__main__":
    unittest.main()
