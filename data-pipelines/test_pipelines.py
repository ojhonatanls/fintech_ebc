# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import hashlib
import json
import unittest
from datetime import date, datetime, timezone
from decimal import Decimal

from bacen_regulatory_etl import BacenRegulatoryETL


class BacenRegulatoryEtlTest(unittest.TestCase):
    def _med_event(
        self,
        refund_id,
        status,
        processed_at,
        *,
        amount="0.01",
        protocol="MED-PROTOCOL",
    ):
        payload = {
            "event": "PIX_MED_REFUND_STATUS",
            "transactionId": "E2E-ORIGINAL-1",
            "refundId": refund_id,
            "amount": amount,
            "status": status,
            "reason": "FRAUD",
            "protocol": protocol,
            "processedAt": processed_at,
        }
        channels = ["push", "email", "sms"]
        values = (
            "1.0",
            "PIX_MED_REFUND_STATUS_V1",
            f"pix-med-refund:{refund_id}",
            "1234",
            ",".join(channels),
            "CRITICAL",
            payload["event"],
            payload["transactionId"],
            payload["refundId"],
            payload["amount"],
            payload["status"],
            payload["reason"],
            "" if protocol is None else protocol,
            payload["processedAt"],
        )
        canonical = "".join(
            f"{len(value.encode('utf-8'))}:{value}\n"
            for value in values
        )
        event = {
            "schemaVersion": "1.0",
            "eventType": "PIX_MED_REFUND_STATUS_V1",
            "notificationId": f"pix-med-refund:{refund_id}",
            "recipientId": "1234",
            "channels": channels,
            "priority": "CRITICAL",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
            "payload": payload,
        }
        event["statusSequence"] = {
            "ACCEPTED": 1,
            "PROCESSING": 2,
            "REJECTED": 3,
            "COMPLETED": 3,
        }[status]
        return event

    def test_consumes_java_settlement_batch_contract(self):
        transactions = [
            {
                "transaction_id": "2",
                "rail": "TED",
                "amount": "60.00",
                "settled_at": "2026-12-04T11:00",
            },
            {
                "transaction_id": "1",
                "rail": "PIX",
                "amount": "40.00",
                "settled_at": "2026-12-04T10:00",
            },
        ]
        canonical = "\n".join(
            f"{item['transaction_id']}|{item['rail']}|{item['amount']}|"
            f"{item['settled_at']}"
            for item in sorted(transactions, key=lambda row: int(row["transaction_id"]))
        )
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-SETTLE-20261204",
            "reference_date": "2026-12-04",
            "transactionCount": 2,
            "settledVolume": "100.00",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
            "rails": [
                {"rail": "PIX", "transactionCount": 1, "settledVolume": "40.00"},
                {"rail": "TED", "transactionCount": 1, "settledVolume": "60.00"},
            ],
            "transactions": transactions,
        }

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [json.dumps(event)],
            datetime(2026, 12, 5, 0, 0, tzinfo=timezone.utc),
        )

        self.assertEqual(2, report.total_count)
        self.assertEqual(2, report.settled_count)
        self.assertEqual(Decimal("100.00"), report.settled_volume)
        self.assertEqual(["PIX", "TED"], [item.rail for item in report.rails])

    def test_card_settlement_replay_preserves_cent_balance_and_risk_provenance(self):
        risk_digest = "c" * 64
        event = self._card_settlement_batch([
            {
                "transaction_id": "52",
                "rail": "CARD",
                "amount": "0.01",
                "settled_at": "2026-12-04T23:59",
                "legacyPayloadField": None,
            },
            {
                "transaction_id": "51",
                "rail": "CARD",
                "amount": "0.01",
                "settled_at": "2026-12-04T23:58",
                "risk_assessment_digest": risk_digest,
            },
        ])
        generated_at = datetime(2026, 12, 5, 0, 0, tzinfo=timezone.utc)

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [event, event],
            generated_at,
        )
        once = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [event],
            generated_at,
        )

        self.assertEqual(2, report.total_count)
        self.assertEqual(2, report.settled_count)
        self.assertEqual(Decimal("0.02"), report.settled_volume)
        self.assertEqual("CARD", report.rails[0].rail)
        self.assertEqual(2, report.rails[0].transaction_count)
        self.assertEqual(1, report.risk_assessment_count)
        self.assertEqual(
            hashlib.sha256(f"51|{risk_digest}".encode("utf-8")).hexdigest(),
            report.risk_assessment_digest,
        )
        self.assertEqual(once.source_digest, report.source_digest)
        self.assertEqual(once.as_dict()["reportDigest"], report.as_dict()["reportDigest"])
        self.assertIn("risk_assessment_count", report.to_csv())

    def test_card_settlement_replay_with_changed_amount_is_not_silently_merged(self):
        first = self._card_settlement_batch([{
            "transaction_id": "61",
            "rail": "CARD",
            "amount": "1.00",
            "settled_at": "2026-12-04T10:00",
        }])
        changed = self._card_settlement_batch([{
            "transaction_id": "61",
            "rail": "CARD",
            "amount": "1.01",
            "settled_at": "2026-12-04T10:00",
        }])

        with self.assertRaisesRegex(ValueError, "changes a replayed transaction"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [first, changed],
            )

    def test_rejects_card_risk_digest_with_invalid_format_or_changed_signature(self):
        transaction = {
            "transaction_id": "71",
            "rail": "CARD",
            "amount": "0.01",
            "settled_at": "2026-12-04T10:00",
            "risk_assessment_digest": "not-a-digest",
        }
        invalid_format = self._card_settlement_batch([transaction])

        with self.assertRaisesRegex(ValueError, "invalid risk digest"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [invalid_format],
            )

        signed = self._card_settlement_batch([{
            **transaction,
            "risk_assessment_digest": "d" * 64,
        }])
        signed["transactions"][0]["risk_assessment_digest"] = "e" * 64
        with self.assertRaisesRegex(ValueError, "source digest validation"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [signed],
            )

    def test_rejects_tampered_java_settlement_event(self):
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_V1",
            "transaction_id": "1",
            "rail": "PIX",
            "amount": "100.00",
            "settled_at": "2026-12-04T10:00",
            "reference_date": "2026-12-04",
            "sourceDigest": hashlib.sha256(
                b"1|PIX|100.00|2026-12-04T10:00"
            ).hexdigest(),
        }
        event["amount"] = "99.00"

        with self.assertRaisesRegex(ValueError, "source digest validation"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [event],
            )

    def test_rejects_java_settlement_batch_above_producer_limit(self):
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-OVERSIZED-20261204",
            "reference_date": "2026-12-04",
            "transactions": [None] * 50001,
        }

        with self.assertRaisesRegex(ValueError, "maximum transaction count"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [event],
            )

    def test_processes_java_settlement_batch_at_producer_limit(self):
        transaction_count = 50000
        settled_at = "2026-12-04T10:00"
        transactions = [
            {
                "transaction_id": str(index),
                "rail": "BOLETO",
                "amount": "0.01",
                "settled_at": settled_at,
            }
            for index in range(1, transaction_count + 1)
        ]
        canonical = "\n".join(
            f"{item['transaction_id']}|{item['rail']}|{item['amount']}|"
            f"{item['settled_at']}"
            for item in transactions
        )
        event = {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-BOLETO-20261204",
            "reference_date": "2026-12-04",
            "transactionCount": transaction_count,
            "settledVolume": "500.00",
            "sourceDigest": hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
            "rails": [
                {
                    "rail": "BOLETO",
                    "transactionCount": transaction_count,
                    "settledVolume": "500.00",
                }
            ],
            "transactions": transactions,
        }

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [event],
        )

        self.assertEqual(transaction_count, report.total_count)
        self.assertEqual(transaction_count, report.settled_count)
        self.assertEqual(Decimal("500.00"), report.settled_volume)

    def test_builds_daily_regulatory_report_and_rail_aggregates(self):
        source_rows = [
            {
                "transaction_id": "PIX-1001",
                "occurred_at": "2026-12-04T10:15:00-03:00",
                "rail": "pix",
                "amount": "125.50",
                "status": "settled",
            },
            {
                "transaction_id": "PIX-1002",
                "occurred_at": datetime(2026, 12, 4, 14, 0, tzinfo=timezone.utc),
                "rail": "PIX",
                "amount": Decimal("74.50"),
                "status": "SETTLED",
            },
            {
                "transaction_id": "TED-1003",
                "occurred_at": "2026-12-04T12:30:00Z",
                "rail": "TED",
                "amount": "300.00",
                "status": "REVERSED",
            },
        ]

        report = BacenRegulatoryETL().build_report(
            "12345678",
            date(2026, 12, 4),
            source_rows,
            datetime(2026, 12, 5, 0, 0, tzinfo=timezone.utc),
        )

        self.assertEqual(3, report.total_count)
        self.assertEqual(2, report.settled_count)
        self.assertEqual(Decimal("200.00"), report.settled_volume)
        self.assertEqual(Decimal("300.00"), report.reversed_volume)
        self.assertEqual(["PIX", "TED"], [item.rail for item in report.rails])
        payload = json.loads(report.to_json())
        self.assertEqual("12345678", payload["institutionCode"])
        self.assertEqual("200.00", payload["settledVolume"])
        report_digest = payload.pop("reportDigest")
        self.assertEqual(
            hashlib.sha256(
                json.dumps(
                    payload,
                    ensure_ascii=False,
                    sort_keys=True,
                    separators=(",", ":"),
                    allow_nan=False,
                ).encode("utf-8")
            ).hexdigest(),
            report_digest,
        )
        self.assertIn("source_digest", report.to_csv())
        self.assertIn("report_digest", report.to_csv())
        self.assertEqual(64, len(report.source_digest))

    def test_counts_completed_med_refunds_at_the_cent_boundary(self):
        event = self._med_event(
            "MED-001",
            "COMPLETED",
            "2026-12-04T15:00:00Z",
        )

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [event],
        )
        payload = report.as_dict()

        self.assertEqual(1, report.reversed_count)
        self.assertEqual(Decimal("0.01"), report.reversed_volume)
        self.assertEqual(1, report.rails[0].reversed_count)
        self.assertEqual(1, payload["reversedCount"])
        self.assertEqual(1, payload["rails"][0]["reversedCount"])

    def test_replays_med_statuses_out_of_order_without_counting_twice(self):
        completed = self._med_event(
            "MED-002",
            "COMPLETED",
            "2026-12-04T15:04:00Z",
        )
        accepted = self._med_event(
            "MED-002",
            "ACCEPTED",
            "2026-12-04T15:00:00Z",
        )
        processing = self._med_event(
            "MED-002",
            "PROCESSING",
            "2026-12-04T15:02:00Z",
        )
        completed["payload"]["compatField"] = None
        completed["legacyExtra"] = {"producer": "older-core"}
        del accepted["statusSequence"]

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [completed, accepted, processing, completed],
        )

        self.assertEqual(1, report.reversed_count)
        self.assertEqual(Decimal("0.01"), report.reversed_volume)
        self.assertEqual(1, report.total_count)

    def test_rejects_med_refund_payload_changed_after_signing(self):
        event = self._med_event(
            "MED-003",
            "COMPLETED",
            "2026-12-04T15:00:00Z",
        )
        event["payload"]["amount"] = "1.00"

        with self.assertRaisesRegex(ValueError, "digest validation"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [event],
            )

    def test_rejects_med_status_sequence_mismatch_and_terminal_replay_conflict(self):
        mismatch = self._med_event(
            "MED-004",
            "COMPLETED",
            "2026-12-04T15:00:00Z",
        )
        mismatch["statusSequence"] = 2
        rejected = self._med_event(
            "MED-005",
            "REJECTED",
            "2026-12-04T15:00:00Z",
        )
        completed = self._med_event(
            "MED-005",
            "COMPLETED",
            "2026-12-04T15:01:00Z",
        )

        with self.assertRaisesRegex(ValueError, "invalid status sequence"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [mismatch],
            )
        with self.assertRaisesRegex(ValueError, "same sequence"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [rejected, completed],
            )

    def test_binds_daily_evidence_object_to_the_regulatory_report_digest(self):
        object_digest = "d" * 64
        manifest = {
            "eventType": "PIX_MED_REFUND_EVIDENCE_BATCH_V1",
            "reference_date": "2026-12-04",
            "statusEventCount": 3,
            "retentionScope": "PIX_MED_CASE_EVIDENCE",
            "objectKey": (
                "settlements/pix-med/reference_date=2026-12-04/"
                f"batch=med-20261204/{object_digest}.jsonl"
            ),
            "objectSha256": object_digest,
        }

        report = BacenRegulatoryETL().build_report_from_settlement_events(
            "12345678",
            date(2026, 12, 4),
            [
                self._med_event(
                    "MED-EVIDENCE",
                    "COMPLETED",
                    "2026-12-04T15:00:00Z",
                )
            ],
            evidence_manifest=manifest,
        )
        payload = report.as_dict()
        report_digest = payload.pop("reportDigest")

        self.assertEqual(manifest["objectKey"], payload["evidenceObjectKey"])
        self.assertEqual(object_digest, payload["evidenceObjectSha256"])
        self.assertIn(manifest["objectKey"], report.to_csv())
        self.assertEqual(
            hashlib.sha256(
                json.dumps(
                    payload,
                    ensure_ascii=False,
                    sort_keys=True,
                    separators=(",", ":"),
                    allow_nan=False,
                ).encode("utf-8")
            ).hexdigest(),
            report_digest,
        )

        manifest["objectKey"] = manifest["objectKey"].replace(
            "2026-12-04",
            "2026-12-05",
        )
        with self.assertRaisesRegex(ValueError, "outside its partition"):
            BacenRegulatoryETL().build_report_from_settlement_events(
                "12345678",
                date(2026, 12, 4),
                [],
                evidence_manifest=manifest,
            )

    def test_assigns_utc_midnight_records_to_the_brazil_calendar_day(self):
        report = BacenRegulatoryETL().build_report(
            "12345678",
            date(2026, 12, 4),
            [{
                "transaction_id": "PIX-MIDNIGHT-1",
                "occurred_at": "2026-12-05T01:00:00Z",
                "rail": "PIX",
                "amount": "10.00",
                "status": "SETTLED",
            }],
        )

        self.assertEqual(1, report.total_count)
        self.assertEqual(Decimal("10.00"), report.settled_volume)

    def _card_settlement_batch(self, transactions):
        canonical_rows = []
        totals = {}
        for transaction in transactions:
            canonical = (
                f"{transaction['transaction_id']}|{transaction['rail']}|"
                f"{transaction['amount']}|{transaction['settled_at']}"
            )
            risk_digest = transaction.get("risk_assessment_digest")
            if risk_digest is not None:
                canonical += f"|risk:{risk_digest}"
            canonical_rows.append((int(transaction["transaction_id"]), canonical))
            count, volume = totals.get(
                transaction["rail"], (0, Decimal("0.00"))
            )
            totals[transaction["rail"]] = (
                count + 1,
                volume + Decimal(transaction["amount"]),
            )
        canonical_batch = "\n".join(
            row for _, row in sorted(canonical_rows, key=lambda value: value[0])
        )
        return {
            "schemaVersion": "1.0",
            "eventType": "LEDGER_SETTLEMENT_BATCH_V1",
            "batch_id": "EBC-CARD-20261204",
            "reference_date": "2026-12-04",
            "transactionCount": len(transactions),
            "settledVolume": format(
                sum(
                    (Decimal(item["amount"]) for item in transactions),
                    Decimal("0.00"),
                ),
                ".2f",
            ),
            "sourceDigest": hashlib.sha256(
                canonical_batch.encode("utf-8")
            ).hexdigest(),
            "rails": [
                {
                    "rail": rail,
                    "transactionCount": values[0],
                    "settledVolume": format(values[1], ".2f"),
                }
                for rail, values in sorted(totals.items())
            ],
            "transactions": transactions,
        }


if __name__ == "__main__":
    unittest.main()
