# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parent
DEFAULT_SCHEMA = ROOT / "schema" / "transactions.dtm"
MAP_PATTERN = re.compile(r"\{([^{}]*)\}", re.DOTALL)
TOKEN_PATTERN = re.compile(r'"(?:\\.|[^"\\])*"|:[A-Za-z0-9._/_-]+|true|false|-?[0-9]+')
VALUE_TYPES = {
    ":db.type/bigdec",
    ":db.type/boolean",
    ":db.type/bytes",
    ":db.type/double",
    ":db.type/float",
    ":db.type/instant",
    ":db.type/keyword",
    ":db.type/long",
    ":db.type/ref",
    ":db.type/string",
    ":db.type/uuid",
}
CARDINALITIES = {":db.cardinality/one", ":db.cardinality/many"}
UNIQUENESS = {":db.unique/identity", ":db.unique/value"}
REQUIRED_ATTRIBUTES = {
    ":account/id",
    ":account/saldo",
    ":event/amount",
    ":event/settled-at",
    ":event/transaction-id",
    ":transaction/chave-idempotencia",
    ":transaction/core-id",
    ":transaction/id",
    ":transaction/valor",
}


class SchemaValidationError(ValueError):
    pass


def parse_schema(source: str) -> list[dict[str, Any]]:
    definitions = []
    position = 0
    for match in MAP_PATTERN.finditer(source):
        if source[position:match.start()].strip():
            raise SchemaValidationError("Schema must contain only attribute maps")
        definitions.append(_parse_attribute_map(match.group(1)))
        position = match.end()
    trailing = source[position:].strip()
    if trailing:
        message = (
            "Schema ends with an incomplete attribute map"
            if trailing.startswith("{")
            else "Schema must contain only attribute maps"
        )
        raise SchemaValidationError(message)
    if not definitions:
        raise SchemaValidationError("Schema contains no attributes")
    return definitions


def validate_schema(source: str) -> dict[str, Any]:
    attributes = parse_schema(source)
    identities = []
    seen = set()
    unique_count = 0
    indexed_count = 0
    reference_count = 0

    for attribute in attributes:
        ident = attribute.get(":db/ident")
        if not isinstance(ident, str) or not re.fullmatch(
                r":[a-z][a-z0-9-]*/[a-z][a-z0-9-]*", ident):
            raise SchemaValidationError("Every attribute requires a qualified keyword identity")
        if ident in seen:
            raise SchemaValidationError(f"Duplicate attribute identity: {ident}")
        seen.add(ident)

        value_type = attribute.get(":db/valueType")
        if value_type not in VALUE_TYPES:
            raise SchemaValidationError(f"Unsupported value type for {ident}")
        if attribute.get(":db/cardinality") not in CARDINALITIES:
            raise SchemaValidationError(f"Unsupported cardinality for {ident}")
        if attribute.get(":db.install/_attribute") != ":db.part/db":
            raise SchemaValidationError(f"Attribute is not installed in the database: {ident}")

        uniqueness = attribute.get(":db/unique")
        if uniqueness is not None:
            if uniqueness not in UNIQUENESS:
                raise SchemaValidationError(f"Unsupported uniqueness mode for {ident}")
            if attribute[":db/cardinality"] != ":db.cardinality/one":
                raise SchemaValidationError(f"Unique attribute must have one cardinality: {ident}")
            unique_count += 1

        indexed = attribute.get(":db/index", False)
        if not isinstance(indexed, bool):
            raise SchemaValidationError(f"Index setting must be boolean for {ident}")
        indexed_count += int(indexed)
        reference_count += int(value_type == ":db.type/ref")
        identities.append(ident)

    missing = REQUIRED_ATTRIBUTES.difference(seen)
    if missing:
        raise SchemaValidationError(
            "Required ledger attributes are missing: " + ", ".join(sorted(missing)))

    by_ident = {attribute[":db/ident"]: attribute for attribute in attributes}
    _require_attribute_contract(
        by_ident,
        ":transaction/id",
        ":db.type/string",
        ":db.unique/identity",
    )
    _require_attribute_contract(
        by_ident,
        ":transaction/core-id",
        ":db.type/long",
        ":db.unique/value",
    )
    _require_attribute_contract(
        by_ident,
        ":transaction/chave-idempotencia",
        ":db.type/uuid",
        ":db.unique/value",
    )
    for ident in (":transaction/conta-origem", ":transaction/conta-destino"):
        _require_attribute_contract(by_ident, ident, ":db.type/ref")
    _require_attribute_contract(by_ident, ":event/transaction-id", ":db.type/string")
    _require_attribute_contract(by_ident, ":event/amount", ":db.type/bigdec")
    _require_attribute_contract(by_ident, ":event/settled-at", ":db.type/string")

    return {
        "attributeCount": len(attributes),
        "indexedCount": indexed_count,
        "referenceCount": reference_count,
        "uniqueCount": unique_count,
        "identities": identities,
    }


def _parse_attribute_map(source: str) -> dict[str, Any]:
    tokens = _tokenize(source)
    if len(tokens) % 2:
        raise SchemaValidationError("Attribute map has a key without a value")
    attribute = {}
    for index in range(0, len(tokens), 2):
        key = tokens[index]
        if not key.startswith(":"):
            raise SchemaValidationError("Attribute map keys must be EDN keywords")
        if key in attribute:
            raise SchemaValidationError(f"Duplicate key in attribute map: {key}")
        attribute[key] = _parse_value(tokens[index + 1])
    return attribute


def _tokenize(source: str) -> list[str]:
    tokens = []
    position = 0
    while position < len(source):
        if source[position].isspace() or source[position] == ",":
            position += 1
            continue
        match = TOKEN_PATTERN.match(source, position)
        if match is None:
            raise SchemaValidationError("Attribute map contains an unsupported EDN value")
        tokens.append(match.group(0))
        position = match.end()
    return tokens


def _parse_value(token: str) -> Any:
    if token.startswith('"'):
        try:
            return json.loads(token)
        except json.JSONDecodeError as error:
            raise SchemaValidationError("Attribute map contains invalid string data") from error
    if token == "true":
        return True
    if token == "false":
        return False
    if token.startswith(":"):
        return token
    return int(token)


def _require_attribute_contract(
    attributes: dict[str, dict[str, Any]],
    ident: str,
    value_type: str,
    uniqueness: str | None = None,
) -> None:
    attribute = attributes.get(ident)
    if attribute is None or attribute.get(":db/valueType") != value_type:
        raise SchemaValidationError(f"Unexpected value type for {ident}")
    if uniqueness is not None and attribute.get(":db/unique") != uniqueness:
        raise SchemaValidationError(f"Unexpected uniqueness contract for {ident}")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("schema", nargs="?", type=Path, default=DEFAULT_SCHEMA)
    arguments = parser.parse_args()
    try:
        source = arguments.schema.read_text(encoding="utf-8")
        result = validate_schema(source)
    except OSError as error:
        print(f"Unable to read schema: {error}", file=sys.stderr)
        return 1
    except SchemaValidationError as error:
        print(str(error), file=sys.stderr)
        return 1
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
