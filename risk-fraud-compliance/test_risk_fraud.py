# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import unittest
from datetime import datetime, timezone
from decimal import Decimal

from aml_compliance_scanner import (
    AMLComplianceScanner,
    Payment,
    RestrictedParty,
)
from fraud_scoring_engine import (
    CustomerProfile,
    FraudDecision,
    FraudScoringEngine,
    TransactionContext,
)


class FraudScoringEngineTest(unittest.TestCase):
    def test_scores_new_account_night_transaction_from_distant_location(self):
        profile = CustomerProfile(
            average_transaction_amount=Decimal("100.00"),
            account_age_days=4,
            chargeback_rate=Decimal("0.06"),
            home_latitude=-23.55,
            home_longitude=-46.63,
            timezone="America/Sao_Paulo",
        )
        transaction = TransactionContext(
            transaction_id="PIX-9001",
            amount=Decimal("1000.00"),
            occurred_at=datetime(2026, 12, 4, 2, 15, tzinfo=timezone.utc),
            latitude=40.71,
            longitude=-74.00,
        )

        result = FraudScoringEngine().evaluate(transaction, profile)

        self.assertEqual("PIX-9001", result.transaction_id)
        self.assertGreaterEqual(result.score, 600)
        self.assertEqual(FraudDecision.DECLINE, result.decision)
        self.assertIn("NEW_ACCOUNT", result.factors)
        self.assertIn("UNUSUAL_LOCAL_HOUR", result.factors)
        self.assertIn("DISTANT_LOCATION", result.factors)


class AMLComplianceScannerTest(unittest.TestCase):
    def test_detects_smurfing_pattern_and_restricted_beneficiary(self):
        base = datetime(2026, 12, 4, 1, 0, tzinfo=timezone.utc)
        payments = [
            Payment(
                f"TED-{index}",
                "customer-77",
                "Cliente Exemplo",
                "restricted-9",
                "Companhia Restrita",
                Decimal(amount),
                base.replace(minute=index * 10),
            )
            for index, amount in enumerate(("4000.00", "3500.00", "3000.00"), start=1)
        ]
        restricted_parties = [
            RestrictedParty("restricted-9", "Companhia Restrita")
        ]

        alerts = AMLComplianceScanner().scan(payments, restricted_parties)

        by_type = {alert.alert_type: alert for alert in alerts}
        self.assertIn("SUSPICIOUS_STRUCTURING", by_type)
        self.assertIn("RESTRICTED_PARTY_MATCH", by_type)
        self.assertEqual(3, len(by_type["SUSPICIOUS_STRUCTURING"].transaction_ids))
        self.assertEqual(Decimal("10500.00"), by_type["SUSPICIOUS_STRUCTURING"].total_amount)
        self.assertEqual("CRITICAL", by_type["RESTRICTED_PARTY_MATCH"].severity)
        self.assertEqual("restricted-9", by_type["RESTRICTED_PARTY_MATCH"].matched_party)


if __name__ == "__main__":
    unittest.main()
