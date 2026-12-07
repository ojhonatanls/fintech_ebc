import copy
import hashlib
import json
import unittest
from decimal import Decimal

from mobile_home_aggregator import MobileHomeAggregator
from sdui_audience_engine import (
    AudienceCondition,
    AudienceContext,
    AudienceRule,
    ComponentAudiencePolicy,
    Experiment,
    ExperimentVariant,
    FeatureFlagPolicy,
    SduiAudienceEngine,
)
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
    def test_builds_sdui_for_nested_audience_rules_and_required_consent(self):
        context = self._audience_context(
            customer_id="customer-premium",
            platform="ios",
            segment="premium",
            attributes={"loyaltyTier": "gold", "monthlyPixCount": 12},
            consents=("personalization",),
        )
        rule = AudienceRule(
            "ios-premium",
            AudienceCondition.all_of(
                AudienceCondition.predicate("platform", "eq", "ios"),
                AudienceCondition.any_of(
                    AudienceCondition.predicate(
                        "attributes.loyaltyTier",
                        "in",
                        ("gold", "platinum"),
                    ),
                    AudienceCondition.predicate("segment", "eq", "premium"),
                ),
                AudienceCondition.negate(
                    AudienceCondition.predicate("country", "eq", "US")
                ),
            ),
        )
        components = [
            ComponentSpec("welcome", "text", {"value": "Olá"}),
            ComponentSpec(
                "premium-pix",
                "action",
                {"destination": {"screen": "pix"}},
            ),
        ]

        payload = SduiAudienceEngine().build(
            "4.2.0",
            components,
            [],
            context,
            rules=[rule],
            component_policies=[
                ComponentAudiencePolicy(
                    "premium-pix",
                    rule_id="ios-premium",
                    required_consents=("personalization",),
                )
            ],
        )

        self.assertEqual(["welcome", "premium-pix"], [
            component["id"] for component in payload["components"]
        ])
        self.assertEqual(64, len(payload["decisionDigest"]))
        self.assertNotIn("customer-premium", json.dumps(payload))
        self.assertNotIn("loyaltyTier", json.dumps(payload))

    def test_component_audience_requires_all_consents_and_matching_rule(self):
        policy = ComponentAudiencePolicy(
            "personalized-offer",
            rule_id="eligible-segment",
            required_consents=("marketing", "personalization"),
        )
        rule = AudienceRule(
            "eligible-segment",
            AudienceCondition.predicate("segment", "eq", "standard"),
        )
        component = ComponentSpec(
            "personalized-offer",
            "card",
            {"title": "Oferta"},
        )
        engine = SduiAudienceEngine()
        included = engine.build(
            "4.2.0",
            [component],
            [],
            self._audience_context(
                consent_categories=("marketing", "personalization"),
            ),
            rules=[rule],
            component_policies=[policy],
        )
        missing_consent = engine.build(
            "4.2.0",
            [component],
            [],
            self._audience_context(consents=("marketing",)),
            rules=[rule],
            component_policies=[policy],
        )
        wrong_segment = engine.build(
            "4.2.0",
            [component],
            [],
            self._audience_context(
                segment="premium",
                consent_categories=("marketing", "personalization"),
            ),
            rules=[rule],
            component_policies=[policy],
        )

        self.assertEqual(
            ["personalized-offer"],
            [item["id"] for item in included["components"]],
        )
        self.assertEqual([], missing_consent["components"])
        self.assertEqual([], wrong_segment["components"])

    def test_feature_flag_rollout_is_stable_and_allows_explicit_inclusion(self):
        engine = SduiAudienceEngine(cohort_salt="mobile-release-2026")
        flags = [FeatureFlag("pixShortcut", True)]
        components = [
            ComponentSpec(
                "pix-shortcut",
                "action",
                {"destination": "pix"},
                feature_flag="pixShortcut",
            )
        ]
        policy = FeatureFlagPolicy(
            "pixShortcut",
            rollout_basis_points=0,
            included_customer_ids=("customer-vip",),
        )

        first = engine.build(
            "4.2.0",
            components,
            flags,
            self._audience_context(customer_id="customer-vip"),
            flag_policies=[policy],
        )
        repeated = engine.build(
            "4.2.0",
            components,
            flags,
            self._audience_context(customer_id="customer-vip"),
            flag_policies=[policy],
        )
        excluded_by_rollout = engine.build(
            "4.2.0",
            components,
            flags,
            self._audience_context(customer_id="customer-standard"),
            flag_policies=[policy],
        )

        self.assertEqual(["pix-shortcut"], [
            item["id"] for item in first["components"]
        ])
        self.assertEqual(first["decisionDigest"], repeated["decisionDigest"])
        self.assertEqual([], excluded_by_rollout["components"])

    def test_feature_flag_rollout_distributes_a_large_customer_cohort(self):
        engine = SduiAudienceEngine(cohort_salt="mobile-release-volume")
        flag = FeatureFlag("newTimeline", True)
        component = ComponentSpec(
            "timeline-v2",
            "feed",
            {"layout": "compact"},
            feature_flag="newTimeline",
        )
        policy = FeatureFlagPolicy(
            "newTimeline",
            rollout_basis_points=5000,
        )
        assigned = 0

        for index in range(1000):
            payload = engine.build(
                "4.2.0",
                [component],
                [flag],
                self._audience_context(customer_id=f"customer-{index}"),
                flag_policies=[policy],
            )
            assigned += bool(payload["components"])

        self.assertGreater(assigned, 400)
        self.assertLess(assigned, 600)

    def test_assigns_stable_experiment_variants_by_configured_weights(self):
        engine = SduiAudienceEngine(cohort_salt="home-experiment-v1")
        experiment = Experiment(
            "home-layout",
            (
                ExperimentVariant("compact", 2500),
                ExperimentVariant("expanded", 7500),
            ),
        )
        assignments = {}

        for index in range(1000):
            context = self._audience_context(customer_id=f"customer-{index}")
            first = engine.build(
                "4.2.0",
                [],
                [],
                context,
                experiments=[experiment],
            )
            repeated = engine.build(
                "4.2.0",
                [],
                [],
                context,
                experiments=[experiment],
            )
            assignment = first["experiments"]["home-layout"]
            self.assertEqual(
                assignment,
                repeated["experiments"]["home-layout"],
            )
            assignments[assignment] = assignments.get(assignment, 0) + 1

        self.assertEqual({"compact", "expanded"}, set(assignments))
        self.assertGreater(assignments["compact"], 200)
        self.assertLess(assignments["compact"], 300)
        self.assertGreater(assignments["expanded"], 700)
        self.assertLess(assignments["expanded"], 800)

    def test_experiment_versions_rules_and_consent_gate_assignments(self):
        experiment = Experiment(
            "invoice-nudge",
            (
                ExperimentVariant("control", 5000),
                ExperimentVariant("reminder", 5000),
            ),
            rule_id="invoice-customer",
            minimum_version="4.1.0",
            maximum_version="4.9.9",
            required_consent="personalization",
        )
        rule = AudienceRule(
            "invoice-customer",
            AudienceCondition.predicate(
                "attributes.hasOpenInvoice",
                "eq",
                True,
            ),
        )
        engine = SduiAudienceEngine()
        eligible = self._audience_context(
            attributes={"hasOpenInvoice": True},
            consents=("personalization",),
        )

        assigned = engine.build(
            "4.2.0",
            [],
            [],
            eligible,
            rules=[rule],
            experiments=[experiment],
        )
        missing_consent = engine.build(
            "4.2.0",
            [],
            [],
            self._audience_context(attributes={"hasOpenInvoice": True}),
            rules=[rule],
            experiments=[experiment],
        )
        old_client = engine.build(
            "4.0.9",
            [],
            [],
            eligible,
            rules=[rule],
            experiments=[experiment],
        )

        self.assertIn("invoice-nudge", assigned["experiments"])
        self.assertEqual({}, missing_consent["experiments"])
        self.assertEqual({}, old_client["experiments"])

    def test_zero_rollout_and_disabled_experiments_remain_unassigned(self):
        engine = SduiAudienceEngine()
        variants = (
            ExperimentVariant("control", 5000),
            ExperimentVariant("treatment", 5000),
        )
        payload = engine.build(
            "4.2.0",
            [],
            [],
            self._audience_context(),
            experiments=[
                Experiment("zero-rollout", variants, rollout_basis_points=0),
                Experiment("disabled", variants, enabled=False),
            ],
        )

        self.assertEqual({}, payload["experiments"])

    def test_decision_digest_changes_when_rendered_decision_changes(self):
        engine = SduiAudienceEngine()
        component = ComponentSpec("welcome", "text", {"value": "Olá"})
        all_customers = engine.build(
            "4.2.0",
            [component],
            [],
            self._audience_context(customer_id="customer-a"),
        )
        one_customer = engine.build(
            "4.2.0",
            [component],
            [],
            self._audience_context(customer_id="customer-a"),
            component_policies=[
                ComponentAudiencePolicy(
                    "welcome",
                    included_customer_ids=("customer-b",),
                )
            ],
        )

        self.assertNotEqual(
            all_customers["decisionDigest"],
            one_customer["decisionDigest"],
        )
        self.assertEqual([], one_customer["components"])

    def test_decision_digest_covers_rendered_component_properties(self):
        engine = SduiAudienceEngine()
        context = self._audience_context()
        original = engine.build(
            "4.2.0",
            [ComponentSpec("balance", "summary", {"amount": "125.00"})],
            [],
            context,
        )
        updated = engine.build(
            "4.2.0",
            [ComponentSpec("balance", "summary", {"amount": "126.00"})],
            [],
            context,
        )

        self.assertNotEqual(original["decisionDigest"], updated["decisionDigest"])

    def test_rejects_invalid_rules_policies_variants_and_context_fields(self):
        engine = SduiAudienceEngine()
        context = self._audience_context()
        component = ComponentSpec("home", "text", {"value": "Home"})
        flag = FeatureFlag("homeFlag", True)

        invalid_inputs = (
            {
                "flag_policies": [
                    FeatureFlagPolicy("homeFlag", rollout_basis_points=True)
                ],
            },
            {
                "flag_policies": [
                    FeatureFlagPolicy(
                        "homeFlag",
                        included_customer_ids=("same",),
                        excluded_customer_ids=("same",),
                    )
                ],
            },
            {
                "component_policies": [
                    ComponentAudiencePolicy("missing-component")
                ],
            },
            {
                "rules": [
                    AudienceRule(
                        "invalid-rule",
                        AudienceCondition.negate(
                            AudienceCondition.all_of()
                        ),
                    )
                ],
            },
            {
                "experiments": [
                    Experiment(
                        "broken-weights",
                        (
                            ExperimentVariant("control", 4000),
                            ExperimentVariant("treatment", 4000),
                        ),
                    )
                ],
            },
        )
        for options in invalid_inputs:
            with self.subTest(options=options):
                with self.assertRaises((TypeError, ValueError)):
                    engine.build(
                        "4.2.0",
                        [component],
                        [flag],
                        context,
                        **options,
                    )

        with self.assertRaisesRegex(ValueError, "platform"):
            engine.build(
                "4.2.0",
                [component],
                [flag],
                self._audience_context(platform="desktop"),
            )
        with self.assertRaisesRegex(ValueError, "finite"):
            engine.build(
                "4.2.0",
                [component],
                [flag],
                self._audience_context(attributes={"riskScore": float("nan")}),
            )

    def test_rejects_unknown_rules_and_duplicate_policy_records(self):
        engine = SduiAudienceEngine()
        component = ComponentSpec("home", "text", {"value": "Home"})
        flag = FeatureFlag("homeFlag", True)

        with self.assertRaisesRegex(ValueError, "unknown audience rule"):
            engine.build(
                "4.2.0",
                [component],
                [flag],
                self._audience_context(),
                flag_policies=[
                    FeatureFlagPolicy("homeFlag", rule_id="missing-rule")
                ],
            )
        with self.assertRaisesRegex(ValueError, "duplicate feature flag policy"):
            engine.build(
                "4.2.0",
                [component],
                [flag],
                self._audience_context(),
                flag_policies=[
                    FeatureFlagPolicy("homeFlag"),
                    FeatureFlagPolicy("homeFlag", rollout_basis_points=5000),
                ],
            )
        with self.assertRaisesRegex(ValueError, "duplicate audience rule"):
            engine.build(
                "4.2.0",
                [component],
                [flag],
                self._audience_context(),
                rules=[
                    AudienceRule(
                        "same-rule",
                        AudienceCondition.predicate("platform", "eq", "ios"),
                    ),
                    AudienceRule(
                        "same-rule",
                        AudienceCondition.predicate("platform", "eq", "android"),
                    ),
                ],
            )

    def test_rejects_unbounded_component_and_condition_inputs(self):
        engine = SduiAudienceEngine()
        context = self._audience_context()
        too_many_components = [
            ComponentSpec(f"item-{index}", "text", {"value": str(index)})
            for index in range(501)
        ]

        with self.assertRaisesRegex(ValueError, "maximum supported count"):
            engine.build("4.2.0", too_many_components, [], context)

        condition = AudienceCondition.predicate("platform", "eq", "ios")
        for _ in range(SduiAudienceEngine.MAXIMUM_CONDITION_DEPTH):
            condition = AudienceCondition.negate(condition)
        with self.assertRaisesRegex(ValueError, "maximum depth"):
            engine.build(
                "4.2.0",
                [],
                [],
                context,
                rules=[AudienceRule("deep-rule", condition)],
            )

    def test_contextual_sdui_decisions_are_json_serializable_and_private(self):
        payload = SduiAudienceEngine().build(
            "4.2.0",
            [ComponentSpec("balance", "summary", {"amount": "125.00"})],
            [],
            self._audience_context(
                customer_id="customer-private-991",
                attributes={"internalSegment": "priority"},
            ),
        )
        encoded = json.dumps(payload, sort_keys=True)

        self.assertIn("decisionDigest", payload)
        self.assertEqual(64, len(payload["decisionDigest"]))
        self.assertNotIn("customer-private-991", encoded)
        self.assertNotIn("internalSegment", encoded)
        self.assertEqual("balance", payload["components"][0]["id"])

    def _audience_context(
        self,
        customer_id="customer-77",
        platform="ios",
        locale="pt-BR",
        country="BR",
        segment="standard",
        authenticated=True,
        attributes=None,
        consents=(),
        consent_categories=None,
    ):
        return AudienceContext(
            customer_id=customer_id,
            platform=platform,
            locale=locale,
            country=country,
            segment=segment,
            authenticated=authenticated,
            attributes=attributes or {},
            consent_categories=(
                consents if consent_categories is None else consent_categories
            ),
        )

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
