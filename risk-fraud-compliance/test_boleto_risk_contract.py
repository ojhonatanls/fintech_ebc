# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import copy
import unittest
from datetime import date, datetime, timezone
from decimal import Decimal

from aml_compliance_scanner import Payment, RestrictedParty
from boleto_risk_contract import BoletoRiskContractAdapter
from fraud_scoring_engine import CustomerProfile, TransactionContext
from risk_compliance_orchestrator import RiskCase


class BoletoRiskContractTest(unittest.TestCase):
    def setUp(self):
        self.adapter = BoletoRiskContractAdapter(
            clock=lambda: datetime(
                2026,
                12,
                7,
                14,
                15,
                30,
                tzinfo=timezone.utc,
            ),
        )

    def test_builds_java_compatible_contract_and_verifies_it(self):
        contract = self.adapter.assess(
            self.case(),
            date(2026, 12, 22),
        )
        payload = contract.as_dict()

        self.assertEqual("BOLETO", payload["paymentRail"])
        self.assertEqual("boleto-tx-001", payload["transactionId"])
        self.assertEqual("50.00", payload["amount"])
        self.assertEqual("2026-12-22", payload["dueDate"])
        self.assertEqual("APPROVE", payload["decision"])
        self.assertEqual(0, payload["score"])
        self.assertEqual(1_796_652_930_000, payload["assessedAtEpochMillis"])
        self.assertEqual(
            "70a76131d195cb879d0378a5f94ae6d52674046adaf391628f39a242fe5d6d59",
            payload["assessmentDigest"],
        )

        verified = self.adapter.verify(
            payload,
            "boleto-tx-001",
            Decimal("50.00"),
            date(2026, 12, 22),
        )
        self.assertEqual(contract, verified)

    def test_binds_transaction_amount_and_due_date(self):
        payload = self.adapter.assess(
            self.case(),
            date(2026, 12, 22),
        ).as_dict()
        checks = (
            ("boleto-tx-other", Decimal("50.00"), date(2026, 12, 22)),
            ("boleto-tx-001", Decimal("51.00"), date(2026, 12, 22)),
            ("boleto-tx-001", Decimal("50.00"), date(2026, 12, 23)),
        )

        for transaction_id, amount, due_date in checks:
            with self.subTest(transaction_id=transaction_id, amount=amount):
                with self.assertRaises(ValueError):
                    self.adapter.verify(
                        payload,
                        transaction_id,
                        amount,
                        due_date,
                    )

    def test_rejects_tampered_digest_and_inconsistent_approval(self):
        payload = self.adapter.assess(
            self.case(),
            date(2026, 12, 22),
        ).as_dict()
        tampered_amount = copy.deepcopy(payload)
        tampered_amount["amount"] = "51.00"
        with self.assertRaisesRegex(ValueError, "amount does not match"):
            self.adapter.verify(
                tampered_amount,
                "boleto-tx-001",
                Decimal("50.00"),
                date(2026, 12, 22),
            )

        inconsistent = copy.deepcopy(payload)
        inconsistent["score"] = 300
        inconsistent["assessmentDigest"] = payload["assessmentDigest"]
        with self.assertRaisesRegex(ValueError, "approved risk assessment"):
            self.adapter.verify(
                inconsistent,
                "boleto-tx-001",
                Decimal("50.00"),
                date(2026, 12, 22),
            )

    def test_emits_stable_contracts_for_volume_batch(self):
        contracts = [
            self.adapter.assess(
                self.case(f"boleto-volume-{index:04d}"),
                date(2026, 12, 22),
            )
            for index in range(1000)
        ]

        self.assertEqual(1000, len(contracts))
        self.assertEqual(
            1000,
            len({item.assessment_digest for item in contracts}),
        )
        self.assertTrue(all(item.decision == "APPROVE" for item in contracts))

    def test_includes_restricted_party_alert_in_boleto_decision(self):
        payment = Payment(
            "boleto-tx-001",
            "customer-1",
            "Cliente Um",
            "restricted-1",
            "Parte Restrita",
            Decimal("50.00"),
            datetime(2026, 12, 7, 13, 0, tzinfo=timezone.utc),
        )
        contract = self.adapter.assess(
            self.case(),
            date(2026, 12, 22),
            [payment],
            [RestrictedParty("restricted-1", "Parte Restrita")],
        )

        self.assertEqual("DECLINE", contract.decision)
        self.assertEqual("RESTRICTED_PARTY", contract.reason)
        self.assertEqual(("RESTRICTED_PARTY_MATCH",), contract.alert_types)
        self.assertEqual(
            1000,
            self.adapter.verify(
                contract.as_dict(),
                "boleto-tx-001",
                Decimal("50.00"),
                date(2026, 12, 22),
            ).score,
        )

    def case(self, transaction_id="boleto-tx-001"):
        profile = CustomerProfile(
            average_transaction_amount=Decimal("100.00"),
            account_age_days=365,
            chargeback_rate=Decimal("0"),
            home_latitude=-23.55,
            home_longitude=-46.63,
            timezone="America/Sao_Paulo",
        )
        transaction = TransactionContext(
            transaction_id,
            Decimal("50.00"),
            datetime(2026, 12, 7, 14, 0, tzinfo=timezone.utc),
            -23.55,
            -46.63,
        )
        return RiskCase("customer-1", transaction, profile)


if __name__ == "__main__":
    unittest.main()
