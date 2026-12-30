# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import unittest
from pathlib import Path

from datomic.validate_schema import (
    SchemaValidationError,
    parse_schema,
    validate_schema,
)


SCHEMA_FILE = Path(__file__).resolve().parents[1] / "schema" / "transactions.dtm"


def attribute(ident, value_type=":db.type/string", cardinality=":db.cardinality/one", extra=""):
    return (
        "{:db/ident " + ident
        + " :db/valueType " + value_type
        + " :db/cardinality " + cardinality
        + " :db.install/_attribute :db.part/db" + extra + "}"
    )


def valid_schema():
    return "\n".join([
        attribute(":account/id", ":db.type/long", extra=" :db/unique :db.unique/identity"),
        attribute(":account/saldo", ":db.type/bigdec"),
        attribute(
            ":transaction/id",
            extra=" :db/unique :db.unique/identity"),
        attribute(
            ":transaction/core-id",
            ":db.type/long",
            extra=" :db/unique :db.unique/value"),
        attribute(":transaction/valor", ":db.type/bigdec"),
        attribute(
            ":transaction/chave-idempotencia",
            ":db.type/uuid",
            extra=" :db/unique :db.unique/value"),
        attribute(":transaction/conta-origem", ":db.type/ref", extra=" :db/index true"),
        attribute(":transaction/conta-destino", ":db.type/ref", extra=" :db/index true"),
        attribute(":event/transaction-id"),
        attribute(":event/amount", ":db.type/bigdec"),
        attribute(":event/settled-at"),
    ])


class DatomicSchemaValidationTests(unittest.TestCase):
    def test_validates_the_repository_schema_and_contract_counts(self):
        result = validate_schema(SCHEMA_FILE.read_text(encoding="utf-8"))

        self.assertEqual(51, result["attributeCount"])
        self.assertGreater(result["indexedCount"], 10)
        self.assertEqual(5, result["referenceCount"])
        self.assertEqual(7, result["uniqueCount"])
        self.assertIn(":outbox/available-at", result["identities"])

    def test_rejects_duplicate_attribute_identities(self):
        source = valid_schema() + "\n" + attribute(":transaction/id")

        with self.assertRaisesRegex(SchemaValidationError, "Duplicate attribute identity"):
            validate_schema(source)

    def test_rejects_duplicate_map_keys(self):
        source = valid_schema().replace(
            ":db/valueType :db.type/string",
            ":db/valueType :db.type/string :db/valueType :db.type/long",
            1,
        )

        with self.assertRaisesRegex(SchemaValidationError, "Duplicate key"):
            validate_schema(source)

    def test_requires_database_installation_metadata(self):
        source = valid_schema().replace(
            " :db.install/_attribute :db.part/db",
            "",
            1,
        )

        with self.assertRaisesRegex(SchemaValidationError, "not installed"):
            validate_schema(source)

    def test_rejects_unknown_value_types_and_cardinalities(self):
        source = valid_schema().replace(":db.type/bigdec", ":db.type/money", 1)
        with self.assertRaisesRegex(SchemaValidationError, "Unsupported value type"):
            validate_schema(source)

        source = valid_schema().replace(
            ":db.cardinality/one",
            ":db.cardinality/optional",
            1,
        )
        with self.assertRaisesRegex(SchemaValidationError, "Unsupported cardinality"):
            validate_schema(source)

    def test_rejects_unique_multi_value_attributes_and_non_boolean_indexes(self):
        source = valid_schema().replace(
            ":db/cardinality :db.cardinality/one",
            ":db/cardinality :db.cardinality/many",
            1,
        )
        with self.assertRaisesRegex(SchemaValidationError, "Unique attribute"):
            validate_schema(source)

        source = valid_schema().replace(":db/index true", ":db/index yes", 1)
        with self.assertRaisesRegex(SchemaValidationError, "unsupported EDN"):
            validate_schema(source)

    def test_rejects_incomplete_or_unexpected_schema_forms(self):
        with self.assertRaisesRegex(SchemaValidationError, "incomplete"):
            validate_schema(valid_schema() + "\n{")

        source = valid_schema() + "\n:transaction/extra"
        with self.assertRaisesRegex(SchemaValidationError, "only attribute maps"):
            validate_schema(source)

    def test_preserves_ledger_identity_and_idempotency_types(self):
        source = SCHEMA_FILE.read_text(encoding="utf-8")
        result = validate_schema(source)

        self.assertEqual(51, result["attributeCount"])
        self.assertIn(":transaction/chave-idempotencia", result["identities"])
        self.assertIn(":transaction/reversal-of", result["identities"])
        self.assertIn(":event/source-digest", result["identities"])
        self.assertIn(":transaction/card-authorization-status", result["identities"])
        self.assertIn(":transaction/risk-assessment-digest", result["identities"])

    def test_card_risk_provenance_fields_are_indexed_strings(self):
        attributes = {
            item[":db/ident"]: item
            for item in parse_schema(SCHEMA_FILE.read_text(encoding="utf-8"))
        }

        for ident in (
            ":transaction/card-authorization-status",
            ":transaction/risk-assessment-digest",
        ):
            self.assertEqual(":db.type/string", attributes[ident][":db/valueType"])
            self.assertTrue(attributes[ident][":db/index"])

    def test_handles_large_schema_batches(self):
        source = valid_schema()
        source += "\n".join(
            attribute(f":load/field-{index}")
            for index in range(5000)
        )

        result = validate_schema(source)

        self.assertEqual(5011, result["attributeCount"])
        self.assertIn(":load/field-4999", result["identities"])


if __name__ == "__main__":
    unittest.main()
