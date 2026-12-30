# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import hashlib
import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from decimal import Decimal
from pathlib import Path

from data_lake_batch import (
    MAXIMUM_BATCH_SIZE,
    SettlementBatchError,
    main as build_batch_main,
    prepare_pix_med_evidence_batch,
    prepare_settlement_batch,
)
from validate_data_lake_policy import (
    PolicyValidationError,
    load_bucket_policy,
    load_policy,
    validate_bucket_policy,
    validate_policy,
)


POLICY_DIRECTORY = Path(__file__).parent
BUCKET_POLICY_PATH = POLICY_DIRECTORY / "buckets" / "data-lake-policy.json"
IDENTITY_POLICY_PATH = POLICY_DIRECTORY / "iam" / "data-lake-writer-policy.json"
REFERENCE_DATE = "2026-12-07"


def settlement_event(
    transaction_id: int,
    amount: str = "10.25",
    rail: str = "PIX",
    settled_at: str = "2026-12-07T10:15:30",
    risk_assessment_digest: str | None = None,
) -> dict[str, str]:
    canonical = f"{transaction_id}|{rail}|{amount}|{settled_at}"
    if risk_assessment_digest is not None:
        canonical += f"|{risk_assessment_digest}"
    return {
        "schemaVersion": "1.0",
        "eventType": "LEDGER_SETTLEMENT_V1",
        "transaction_id": str(transaction_id),
        "rail": rail,
        "amount": amount,
        "settled_at": settled_at,
        "reference_date": REFERENCE_DATE,
        "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
        **(
            {"riskAssessmentDigest": risk_assessment_digest}
            if risk_assessment_digest is not None
            else {}
        ),
    }


def event_line(event: dict[str, str]) -> str:
    return json.dumps(event, separators=(",", ":"))


def med_event(
    refund_id: str,
    status: str,
    processed_at: str,
    *,
    amount: str = "0.01",
    include_sequence: bool = True,
) -> dict:
    channels = ["push"]
    if status != "PROCESSING":
        channels.append("email")
    if status == "REJECTED":
        channels.extend(["sms", "webhook"])
    priority = "CRITICAL" if status == "REJECTED" else "NORMAL"
    payload = {
        "event": "PIX_MED_REFUND_STATUS",
        "transactionId": "E2E-MED-1",
        "refundId": refund_id,
        "amount": amount,
        "status": status,
        "reason": "OPERATIONAL_FAILURE",
        "protocol": "MED-001",
        "processedAt": processed_at,
    }
    event = {
        "schemaVersion": "1.0",
        "eventType": "PIX_MED_REFUND_STATUS_V1",
        "notificationId": f"pix-med-refund:{refund_id}",
        "recipientId": "customer-7",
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
    event["sourceDigest"] = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
    if include_sequence:
        event["statusSequence"] = {
            "ACCEPTED": 1,
            "PROCESSING": 2,
            "REJECTED": 3,
            "COMPLETED": 3,
        }[status]
    return event


class DataLakePolicyTests(unittest.TestCase):
    def test_checked_in_policy_is_narrow_and_transport_protected(self) -> None:
        report = load_policy(IDENTITY_POLICY_PATH)

        self.assertEqual(report.statement_count, 1)
        self.assertEqual(report.effects, ("Allow",))
        self.assertEqual(report.actions, ("s3:PutObject",))
        self.assertEqual(
            report.resources,
            ("arn:aws:s3:::ebc-data-lake/settlements/*",),
        )

    def test_bucket_policy_only_contains_explicit_transport_and_encryption_denies(self) -> None:
        report = load_bucket_policy(BUCKET_POLICY_PATH)

        self.assertEqual(report.statement_count, 2)
        self.assertEqual(report.effects, ("Deny",))
        self.assertEqual(report.actions, ("s3:*", "s3:PutObject"))
        self.assertEqual(
            report.resources,
            (
                "arn:aws:s3:::ebc-data-lake",
                "arn:aws:s3:::ebc-data-lake/*",
                "arn:aws:s3:::ebc-data-lake/settlements/*",
            ),
        )

    def test_rejects_allow_statements_in_bucket_policy(self) -> None:
        policy = json.loads(BUCKET_POLICY_PATH.read_text(encoding="utf-8"))
        policy["Statement"][0]["Effect"] = "Allow"

        with self.assertRaisesRegex(PolicyValidationError, "not restrictive"):
            validate_bucket_policy(policy)

    def test_rejects_resource_policy_principal_in_identity_policy(self) -> None:
        policy = json.loads(IDENTITY_POLICY_PATH.read_text(encoding="utf-8"))
        policy["Statement"][0]["Principal"] = {"AWS": "*"}

        with self.assertRaisesRegex(PolicyValidationError, "must not contain a Principal"):
            validate_policy(policy)

    def test_rejects_bucket_wide_resources_and_wildcard_actions(self) -> None:
        policy = json.loads(IDENTITY_POLICY_PATH.read_text(encoding="utf-8"))
        policy["Statement"][0]["Resource"] = "arn:aws:s3:::ebc-data-lake/*"
        with self.assertRaisesRegex(PolicyValidationError, "object prefix"):
            validate_policy(policy)

        policy["Statement"][0]["Resource"] = (
            "arn:aws:s3:::ebc-data-lake/settlements/*"
        )
        policy["Statement"][0]["Action"] = "s3:*"
        with self.assertRaisesRegex(PolicyValidationError, "unsupported S3 action"):
            validate_policy(policy)

    def test_rejects_missing_transport_and_encryption_conditions(self) -> None:
        policy = json.loads(IDENTITY_POLICY_PATH.read_text(encoding="utf-8"))
        del policy["Statement"][0]["Condition"]["Bool"]["aws:SecureTransport"]

        with self.assertRaisesRegex(PolicyValidationError, "SecureTransport"):
            validate_policy(policy)

        policy = json.loads(IDENTITY_POLICY_PATH.read_text(encoding="utf-8"))
        del policy["Statement"][0]["Condition"]["StringEquals"][
            "s3:x-amz-server-side-encryption"
        ]
        with self.assertRaisesRegex(PolicyValidationError, "AES256"):
            validate_policy(policy)

    def test_validates_large_statement_sets_without_changing_scope(self) -> None:
        policy = json.loads(IDENTITY_POLICY_PATH.read_text(encoding="utf-8"))
        policy["Statement"] = [policy["Statement"][0].copy() for _ in range(100)]

        self.assertEqual(validate_policy(policy).statement_count, 100)

        policy["Statement"].append(policy["Statement"][0].copy())
        with self.assertRaisesRegex(PolicyValidationError, "between 1 and 100"):
            validate_policy(policy)


class SettlementBatchTests(unittest.TestCase):
    def test_builds_deterministic_manifest_from_core_settlement_events(self) -> None:
        event_two = settlement_event(2, "7.50", "TED")
        event_one = settlement_event(1, "10.25", "PIX")
        lines = [event_line(event_two), event_line(event_one)]
        expected_digest = hashlib.sha256(
            b"1|PIX|10.25|2026-12-07T10:15:30\n"
            b"2|TED|7.50|2026-12-07T10:15:30"
        ).hexdigest()

        batch = prepare_settlement_batch(
            lines,
            batch_id="settlement-20261207",
            reference_date=REFERENCE_DATE,
            expected_source_digest=expected_digest,
        )
        manifest = batch.manifest()

        self.assertEqual(
            [entry.transaction_id for entry in batch.transactions],
            ["1", "2"],
        )
        self.assertEqual(batch.settled_volume, "17.75")
        self.assertEqual(
            [(rail.rail, rail.transaction_count, rail.settled_volume) for rail in batch.rails],
            [("PIX", 1, "10.25"), ("TED", 1, "7.50")],
        )
        self.assertNotIn("retentionScope", manifest["rails"][0])
        self.assertEqual(manifest["sourceDigest"], expected_digest)
        self.assertEqual(
            batch.object_key,
            f"settlements/reference_date={REFERENCE_DATE}/"
            f"batch=settlement-20261207/{batch.object_sha256}.jsonl",
        )
        self.assertEqual(hashlib.sha256(batch.content).hexdigest(), batch.object_sha256)
        self.assertTrue(batch.content.endswith(b"\n"))

    def test_rejects_malformed_financial_records_and_duplicate_ids(self) -> None:
        invalid_amount = settlement_event(1, "10.251")
        duplicate = [
            event_line(settlement_event(1)),
            event_line(settlement_event(1, "11.00")),
        ]
        bad_digest = settlement_event(2)
        bad_digest["sourceDigest"] = "0" * 64

        cases = (
            ([event_line(invalid_amount)], "scale 2"),
            (duplicate, "duplicate transaction_id"),
            ([event_line(bad_digest)], "sourceDigest mismatch"),
            ([event_line(settlement_event(3, settled_at="2026-12-08T00:00:00"))],
             "outside reference_date"),
            ([event_line(settlement_event(4, settled_at="2026-12-07T10:15:30Z"))],
             "invalid settled_at"),
            ([" " * 16_385 + event_line(settlement_event(5))], "size limit"),
            (["{invalid"], "invalid JSON"),
        )
        for lines, expected_message in cases:
            with self.subTest(expected_message=expected_message):
                with self.assertRaisesRegex(SettlementBatchError, expected_message):
                    prepare_settlement_batch(lines, "batch-1", REFERENCE_DATE)

    def test_rejects_unknown_schema_fields_unsupported_rails_and_empty_batches(self) -> None:
        extra_field = settlement_event(1)
        extra_field["newField"] = "unexpected"
        unknown_rail = settlement_event(2, rail="CASH")

        for lines, expected_message in (
            ([event_line(extra_field)], "fields do not match"),
            ([event_line(unknown_rail)], "unsupported rail"),
            ([], "at least one settlement"),
        ):
            with self.subTest(expected_message=expected_message):
                with self.assertRaisesRegex(SettlementBatchError, expected_message):
                    prepare_settlement_batch(lines, "batch-1", REFERENCE_DATE)

    def test_partitions_card_evidence_and_binds_risk_digest(self) -> None:
        risk_digest = "a" * 64
        batch = prepare_settlement_batch(
            [
                event_line(settlement_event(
                    42,
                    amount="0.01",
                    rail="CARD",
                    risk_assessment_digest=risk_digest,
                ))
            ],
            batch_id="card-evidence-20261207",
            reference_date=REFERENCE_DATE,
        )
        event = json.loads(batch.content)

        self.assertEqual(risk_digest, event["riskAssessmentDigest"])
        self.assertEqual(
            "CARD_DISPUTE_EVIDENCE",
            batch.rails[0].as_dict()["retentionScope"],
        )
        self.assertTrue(batch.object_key.startswith("settlements/card/"))
        self.assertEqual(
            event["sourceDigest"],
            hashlib.sha256(batch.transactions[0].canonical_value().encode("utf-8")).hexdigest(),
        )

    def test_keeps_legacy_card_evidence_without_a_risk_digest(self) -> None:
        event = json.loads(event_line(settlement_event(
            43,
            amount="0.01",
            rail="CARD",
        )))
        event["riskAssessmentDigest"] = None

        batch = prepare_settlement_batch(
            [json.dumps(event)],
            batch_id="card-legacy-20261207",
            reference_date=REFERENCE_DATE,
        )
        stored_event = json.loads(batch.content)

        self.assertEqual("0.01", batch.settled_volume)
        self.assertEqual(
            "CARD_DISPUTE_EVIDENCE",
            batch.rails[0].as_dict()["retentionScope"],
        )
        self.assertNotIn("riskAssessmentDigest", stored_event)
        self.assertTrue(batch.object_key.startswith("settlements/card/"))

    def test_rejects_malformed_card_risk_digest_before_storage(self) -> None:
        event = settlement_event(
            44,
            rail="CARD",
            risk_assessment_digest="A" * 64,
        )

        with self.assertRaisesRegex(
            SettlementBatchError,
            "invalid riskAssessmentDigest",
        ):
            prepare_settlement_batch(
                [event_line(event)],
                batch_id="card-bad-digest-20261207",
                reference_date=REFERENCE_DATE,
            )

    def test_keeps_card_settlements_out_of_mixed_retention_batches(self) -> None:
        card = settlement_event(1, "1.00", "CARD")
        pix = settlement_event(2, "1.00", "PIX")

        with self.assertRaisesRegex(SettlementBatchError, "isolated for retention"):
            prepare_settlement_batch(
                [event_line(card), event_line(pix)],
                "mixed-card-batch",
                REFERENCE_DATE,
            )

    def test_validates_batch_date_id_and_publisher_digest(self) -> None:
        line = event_line(settlement_event(1))
        with self.assertRaisesRegex(SettlementBatchError, "batch_id"):
            prepare_settlement_batch([line], "../batch", REFERENCE_DATE)
        with self.assertRaisesRegex(SettlementBatchError, "reference_date"):
            prepare_settlement_batch([line], "batch-1", "20261207")
        with self.assertRaisesRegex(SettlementBatchError, "Batch sourceDigest mismatch"):
            prepare_settlement_batch(
                [line],
                "batch-1",
                REFERENCE_DATE,
                expected_source_digest="f" * 64,
            )

    def test_processes_ten_thousand_settlements_in_numeric_order(self) -> None:
        lines = (
            event_line(settlement_event(transaction_id, "0.01"))
            for transaction_id in range(10_000, 0, -1)
        )

        batch = prepare_settlement_batch(
            lines,
            batch_id="volume-20261207",
            reference_date=REFERENCE_DATE,
        )

        self.assertEqual(len(batch.transactions), 10_000)
        self.assertEqual(batch.transactions[0].transaction_id, "1")
        self.assertEqual(batch.transactions[-1].transaction_id, "10000")
        self.assertEqual(batch.settled_volume, "100.00")
        self.assertEqual(batch.rails[0].transaction_count, 10_000)
        self.assertGreater(len(batch.content), 2_000_000)
        self.assertEqual(MAXIMUM_BATCH_SIZE, 50_000)
        self.assertEqual(sum((entry.amount for entry in batch.transactions), Decimal("0")),
                         Decimal("100.00"))

    def test_cli_writes_content_addressed_object_and_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as temporary_directory:
            root = Path(temporary_directory)
            source = root / "settlements.jsonl"
            source.write_text(event_line(settlement_event(42)) + "\n", encoding="utf-8")
            output = root / "prepared"
            standard_output = io.StringIO()

            with redirect_stdout(standard_output):
                result = build_batch_main(
                    [
                        "--batch-id",
                        "cli-batch",
                        "--reference-date",
                        REFERENCE_DATE,
                        "--output-dir",
                        str(output),
                        str(source),
                    ]
                )

            command_result = json.loads(standard_output.getvalue())
            object_path = Path(command_result["objectPath"])
            manifest_path = Path(command_result["manifestPath"])
            self.assertEqual(result, 0)
            self.assertTrue(object_path.is_file())
            self.assertTrue(manifest_path.is_file())
            self.assertEqual(
                json.loads(manifest_path.read_text(encoding="utf-8"))["transactionCount"],
                1,
            )
            self.assertEqual(command_result["manifest"]["batch_id"], "cli-batch")

            med_source = root / "pix-med.jsonl"
            med_source.write_text(
                event_line(med_event(
                    "MED-106",
                    "COMPLETED",
                    "2026-12-07T15:00:00Z",
                )) + "\n",
                encoding="utf-8",
            )
            standard_output = io.StringIO()
            with redirect_stdout(standard_output):
                med_result = build_batch_main([
                    "--event-family",
                    "pix-med",
                    "--batch-id",
                    "med-cli",
                    "--reference-date",
                    REFERENCE_DATE,
                    "--output-dir",
                    str(output),
                    str(med_source),
                ])
            med_manifest = json.loads(standard_output.getvalue())["manifest"]
            self.assertEqual(0, med_result)
            self.assertEqual(
                "PIX_MED_REFUND_EVIDENCE_BATCH_V1",
                med_manifest["eventType"],
            )


class PixMedEvidenceBatchTests(unittest.TestCase):
    def test_archives_replayed_status_history_once_without_losing_cent_value(self):
        completed = med_event("MED-100", "COMPLETED", "2026-12-07T15:19:00Z")
        completed["legacyField"] = None
        completed["payload"]["compatField"] = None
        accepted = med_event(
            "MED-100",
            "ACCEPTED",
            "2026-12-07T15:15:00Z",
            include_sequence=False,
        )
        processing = med_event("MED-100", "PROCESSING", "2026-12-07T15:17:00Z")

        batch = prepare_pix_med_evidence_batch(
            [
                event_line(completed),
                event_line(accepted),
                event_line(processing),
                event_line(completed),
            ],
            "med-20261207",
            REFERENCE_DATE,
        )
        manifest = batch.manifest()
        stored = [json.loads(line) for line in batch.content.decode().splitlines()]

        self.assertEqual(3, manifest["statusEventCount"])
        self.assertEqual(1, manifest["refundCount"])
        self.assertEqual(
            ["ACCEPTED", "PROCESSING", "COMPLETED"],
            [event["payload"]["status"] for event in stored],
        )
        self.assertEqual(3, stored[-1]["statusSequence"])
        self.assertIsNone(stored[-1]["payload"]["compatField"])
        self.assertEqual("PIX_MED_CASE_EVIDENCE", manifest["retentionScope"])
        self.assertTrue(batch.object_key.startswith("settlements/pix-med/"))
        self.assertEqual(hashlib.sha256(batch.content).hexdigest(), manifest["objectSha256"])

    def test_rejects_evidence_digest_and_business_date_mismatches(self):
        bad_digest = med_event("MED-104", "COMPLETED", "2026-12-07T15:00:00Z")
        bad_digest["sourceDigest"] = "f" * 64
        next_day = med_event("MED-105", "COMPLETED", "2026-12-08T03:00:00Z")

        for event, message in (
            (bad_digest, "sourceDigest mismatch"),
            (next_day, "outside reference_date"),
        ):
            with self.subTest(message=message):
                with self.assertRaisesRegex(SettlementBatchError, message):
                    prepare_pix_med_evidence_batch(
                        [event_line(event)],
                        "med-invalid",
                        REFERENCE_DATE,
                    )


if __name__ == "__main__":
    unittest.main()
