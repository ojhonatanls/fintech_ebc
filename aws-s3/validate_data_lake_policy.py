# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import argparse
import json
import re
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any


_POLICY_DIRECTORY = Path(__file__).parent
_DEFAULT_IDENTITY_POLICY_PATH = (
    _POLICY_DIRECTORY / "iam" / "data-lake-writer-policy.json"
)
_DEFAULT_BUCKET_POLICY_PATH = (
    _POLICY_DIRECTORY / "buckets" / "data-lake-policy.json"
)
_BUCKET_ARN = "arn:aws:s3:::ebc-data-lake"
_SETTLEMENTS_ARN = f"{_BUCKET_ARN}/settlements/*"
_BUCKET_RESOURCE = re.compile(
    r"^arn:aws:s3:::([a-z0-9][a-z0-9.-]{1,61}[a-z0-9])/"
    r"([A-Za-z0-9!_.'()-]+(?:/[A-Za-z0-9!_.'()-]+)*)/\*$"
)
_ALLOWED_ACTIONS = frozenset({"s3:PutObject"})
_REQUIRED_BOOL_CONDITION = ("Bool", "aws:SecureTransport", "true")
_REQUIRED_ENCRYPTION_CONDITION = (
    "StringEquals",
    "s3:x-amz-server-side-encryption",
    "AES256",
)


class PolicyValidationError(ValueError):
    pass


@dataclass(frozen=True)
class PolicyValidationReport:
    statement_count: int
    actions: tuple[str, ...]
    resources: tuple[str, ...]
    effects: tuple[str, ...]


def _as_string_list(value: Any, field: str) -> tuple[str, ...]:
    if isinstance(value, str):
        values = (value,)
    elif isinstance(value, list) and value and all(
        isinstance(item, str) and item for item in value
    ):
        values = tuple(value)
    else:
        raise PolicyValidationError(f"{field} must be a non-empty string or string list")
    if any(not item for item in values):
        raise PolicyValidationError(f"{field} contains an empty value")
    return values


def _validate_resource(resource: str) -> None:
    match = _BUCKET_RESOURCE.fullmatch(resource)
    if match is None:
        raise PolicyValidationError(
            "S3 resources must target an object prefix and end with /*"
        )
    bucket, prefix = match.groups()
    if ".." in bucket or bucket.startswith("xn--") or bucket.endswith("-s3alias"):
        raise PolicyValidationError("S3 bucket name is not allowed")
    if any(segment in {".", ".."} for segment in prefix.split("/")):
        raise PolicyValidationError("S3 resource prefix contains an unsafe path segment")
    if prefix != "settlements" and not prefix.startswith("settlements/"):
        raise PolicyValidationError("S3 resource must stay under settlements/")


def _validate_conditions(statement: dict[str, Any]) -> None:
    conditions = statement.get("Condition")
    if not isinstance(conditions, dict):
        raise PolicyValidationError("Each statement must require transport and encryption")
    bool_conditions = conditions.get(_REQUIRED_BOOL_CONDITION[0])
    encryption_conditions = conditions.get(_REQUIRED_ENCRYPTION_CONDITION[0])
    if not isinstance(bool_conditions, dict) or (
        bool_conditions.get(_REQUIRED_BOOL_CONDITION[1])
        != _REQUIRED_BOOL_CONDITION[2]
    ):
        raise PolicyValidationError("Each statement must require aws:SecureTransport")
    if not isinstance(encryption_conditions, dict) or (
        encryption_conditions.get(_REQUIRED_ENCRYPTION_CONDITION[1])
        != _REQUIRED_ENCRYPTION_CONDITION[2]
    ):
        raise PolicyValidationError("Each statement must require AES256 encryption")


def validate_policy(document: Any) -> PolicyValidationReport:
    if not isinstance(document, dict):
        raise PolicyValidationError("Policy document must be an object")
    if document.get("Version") != "2012-10-17":
        raise PolicyValidationError("Unsupported IAM policy version")
    statements = document.get("Statement")
    if not isinstance(statements, list) or not statements or len(statements) > 100:
        raise PolicyValidationError("Statement must contain between 1 and 100 entries")

    actions: set[str] = set()
    resources: set[str] = set()
    for statement in statements:
        if not isinstance(statement, dict):
            raise PolicyValidationError("Each statement must be an object")
        if statement.get("Effect") != "Allow":
            raise PolicyValidationError("Only Allow statements are supported")
        if "Principal" in statement or "NotPrincipal" in statement:
            raise PolicyValidationError(
                "Identity policies must not contain a Principal"
            )
        if "NotAction" in statement or "NotResource" in statement:
            raise PolicyValidationError("NotAction and NotResource are not supported")

        statement_actions = _as_string_list(statement.get("Action"), "Action")
        if any(action not in _ALLOWED_ACTIONS for action in statement_actions):
            raise PolicyValidationError("Policy contains an unsupported S3 action")
        statement_resources = _as_string_list(statement.get("Resource"), "Resource")
        for resource in statement_resources:
            _validate_resource(resource)
        _validate_conditions(statement)
        actions.update(statement_actions)
        resources.update(statement_resources)

    return PolicyValidationReport(
        statement_count=len(statements),
        actions=tuple(sorted(actions)),
        resources=tuple(sorted(resources)),
        effects=("Allow",),
    )


def validate_bucket_policy(document: Any) -> PolicyValidationReport:
    if not isinstance(document, dict):
        raise PolicyValidationError("Bucket policy document must be an object")
    if document.get("Version") != "2012-10-17":
        raise PolicyValidationError("Unsupported bucket policy version")
    statements = document.get("Statement")
    if not isinstance(statements, list) or len(statements) != 2:
        raise PolicyValidationError("Bucket policy must contain exactly two guard statements")
    statements_by_sid = {
        statement.get("Sid"): statement
        for statement in statements
        if isinstance(statement, dict) and isinstance(statement.get("Sid"), str)
    }
    if set(statements_by_sid) != {
        "DenyInsecureTransport",
        "DenyUnencryptedSettlementUploads",
    }:
        raise PolicyValidationError("Bucket policy guard statements are incomplete")

    transport = statements_by_sid["DenyInsecureTransport"]
    encryption = statements_by_sid["DenyUnencryptedSettlementUploads"]
    expected_transport_resources = {_BUCKET_ARN, f"{_BUCKET_ARN}/*"}
    transport_actions = _as_string_list(transport.get("Action"), "Action")
    transport_resources = _as_string_list(transport.get("Resource"), "Resource")
    transport_condition = transport.get("Condition")
    if (
        transport.get("Effect") != "Deny"
        or transport.get("Principal") != "*"
        or "NotPrincipal" in transport
        or "NotAction" in transport
        or "NotResource" in transport
        or transport_actions != ("s3:*",)
        or set(transport_resources) != expected_transport_resources
        or transport_condition != {"Bool": {"aws:SecureTransport": "false"}}
    ):
        raise PolicyValidationError("Insecure transport guard is not restrictive")

    encryption_actions = _as_string_list(encryption.get("Action"), "Action")
    encryption_resources = _as_string_list(encryption.get("Resource"), "Resource")
    encryption_condition = encryption.get("Condition")
    if (
        encryption.get("Effect") != "Deny"
        or encryption.get("Principal") != "*"
        or "NotPrincipal" in encryption
        or "NotAction" in encryption
        or "NotResource" in encryption
        or encryption_actions != ("s3:PutObject",)
        or encryption_resources != (_SETTLEMENTS_ARN,)
        or encryption_condition
        != {
            "StringNotEqualsIfExists": {
                "s3:x-amz-server-side-encryption": "AES256"
            }
        }
    ):
        raise PolicyValidationError("Settlement encryption guard is not restrictive")

    actions = tuple(sorted(set(transport_actions + encryption_actions)))
    resources = tuple(sorted(expected_transport_resources | {_SETTLEMENTS_ARN}))
    return PolicyValidationReport(
        statement_count=len(statements),
        actions=actions,
        resources=resources,
        effects=("Deny",),
    )


def load_policy(path: Path) -> PolicyValidationReport:
    try:
        document = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        raise PolicyValidationError(f"Unable to read a valid policy from {path}") from error
    return validate_policy(document)


def load_bucket_policy(path: Path) -> PolicyValidationReport:
    try:
        document = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        raise PolicyValidationError(
            f"Unable to read a valid bucket policy from {path}"
        ) from error
    return validate_bucket_policy(document)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--kind", choices=("identity", "bucket"), default="identity")
    parser.add_argument("policy", nargs="?", type=Path)
    arguments = parser.parse_args(argv)
    policy_path = arguments.policy
    if policy_path is None:
        policy_path = (
            _DEFAULT_BUCKET_POLICY_PATH
            if arguments.kind == "bucket"
            else _DEFAULT_IDENTITY_POLICY_PATH
        )
    try:
        report = (
            load_bucket_policy(policy_path)
            if arguments.kind == "bucket"
            else load_policy(policy_path)
        )
    except PolicyValidationError as error:
        parser.error(str(error))
    print(json.dumps(asdict(report), sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
