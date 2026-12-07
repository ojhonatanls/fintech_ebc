import unittest

from mobile_home_aggregator import MobileHomeAggregator
from sdui_payload_builder import ComponentSpec, FeatureFlag, SduiPayloadBuilder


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
