# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import hashlib
import hmac
import json
import os
import unittest
from datetime import datetime, timezone
from decimal import Decimal
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import threading
from unittest.mock import patch

from ledger_settlement_client import (
    LedgerHttpResponse,
    LedgerSettlementClient,
    SettlementClientError,
    SettlementHttpError,
    SettlementRecoveryError,
    SettlementServerError,
    SettlementTransportError,
)
from reconciliation_case_queue import CaseStatus, ReconciliationCaseQueue


_SECRET = b"worker-settlement-test-secret-with-over-32-bytes"
_BATCH_ID = "EBC-SETTLE-20261211"
_SUBMISSION_ID = "319d0d39-339c-4f94-9f06-c8f25d489f15"
_RECONCILIATION_ID = "33af8489-7adf-44de-8278-5cc207a6e2fc"


class SequenceTransport:
    def __init__(self, responses):
        self.responses = list(responses)
        self.calls = []

    def __call__(self, method, url, headers, body, timeout):
        self.calls.append((method, url, dict(headers), body, timeout))
        response = self.responses.pop(0)
        if isinstance(response, BaseException):
            raise response
        return response


class LedgerSettlementClientTest(unittest.TestCase):
    def _client(self, responses):
        transport = SequenceTransport(responses)
        return (
            LedgerSettlementClient(
                "https://ledger.example.test",
                _SECRET,
                timeout_seconds=4,
                transport=transport,
            ),
            transport,
        )

    def _matched_response(
        self,
        *,
        input_digest,
        submission_id=_SUBMISSION_ID,
        reconciliation_id=_RECONCILIATION_ID,
    ):
        return {
            "reconciliationId": reconciliation_id,
            "batchId": _BATCH_ID,
            "referenceDate": "2026-12-11",
            "submissionId": submission_id,
            "inputDigest": input_digest,
            "sourceDigest": "b" * 64,
            "expectedCount": 2,
            "observedCount": 2,
            "matchedCount": 2,
            "expectedVolume": "19.75",
            "observedVolume": "19.75",
            "matchedVolume": "19.75",
            "netVariance": "0.00",
            "status": "RECONCILED",
            "reconciled": True,
            "lines": [
                {
                    "transactionId": 41,
                    "outcome": "CONFERIDO",
                    "expectedRail": "PIX",
                    "observedRail": "PIX",
                    "expectedAmount": "12.50",
                    "observedAmount": "12.50",
                    "observedCount": 1,
                    "variance": "0.00",
                },
                {
                    "transactionId": 42,
                    "outcome": "CONFERIDO",
                    "expectedRail": "TED",
                    "observedRail": "TED",
                    "expectedAmount": "7.25",
                    "observedAmount": "7.25",
                    "observedCount": 1,
                    "variance": "0.00",
                },
            ],
        }

    def _divergent_response(
        self,
        *,
        reconciliation_id=_RECONCILIATION_ID,
        submission_id=_SUBMISSION_ID,
        input_digest="a" * 64,
    ):
        return {
            "reconciliationId": reconciliation_id,
            "batchId": _BATCH_ID,
            "referenceDate": "2026-12-11",
            "submissionId": submission_id,
            "inputDigest": input_digest,
            "sourceDigest": "b" * 64,
            "expectedCount": 2,
            "observedCount": 2,
            "matchedCount": 0,
            "expectedVolume": "19.75",
            "observedVolume": "13.60",
            "matchedVolume": "0.00",
            "netVariance": "6.15",
            "status": "DIVERGENT",
            "reconciled": False,
            "lines": [
                {
                    "transactionId": 41,
                    "outcome": "AMOUNT_MISMATCH",
                    "expectedRail": "PIX",
                    "observedRail": "PIX",
                    "expectedAmount": "12.50",
                    "observedAmount": "12.60",
                    "observedCount": 1,
                    "variance": "-0.10",
                },
                {
                    "transactionId": 42,
                    "outcome": "MISSING_BANK",
                    "expectedRail": "TED",
                    "observedRail": None,
                    "expectedAmount": "7.25",
                    "observedAmount": None,
                    "observedCount": 0,
                    "variance": "7.25",
                },
                {
                    "transactionId": 99,
                    "outcome": "MISSING_INTERNAL",
                    "expectedRail": None,
                    "observedRail": "TED",
                    "expectedAmount": None,
                    "observedAmount": "1.00",
                    "observedCount": 1,
                    "variance": "-1.00",
                },
            ],
        }

    def _response_bytes(self, value):
        return LedgerHttpResponse(
            200,
            json.dumps(value, separators=(",", ":")).encode("utf-8"),
        )

    def _entries(self):
        return [
            {"transactionId": 42, "rail": "ted", "amount": "7.25"},
            {"transactionId": 41, "rail": "pix", "amount": Decimal("12.50")},
        ]

    def _input_digest(self):
        canonical = "41|PIX|12.50\n42|TED|7.25"
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()

    def test_posts_normalized_statement_with_the_java_hmac_contract(self):
        response = self._matched_response(input_digest=self._input_digest())
        client, transport = self._client([self._response_bytes(response)])

        result = client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())

        self.assertTrue(result["reconciled"])
        self.assertEqual(Decimal("19.75"), result["matchedVolume"])
        method, url, headers, body, timeout = transport.calls[0]
        self.assertEqual("POST", method)
        self.assertTrue(url.endswith(
            f"/ledger/settlement-batches/{_BATCH_ID}/reconciliations"
        ))
        self.assertEqual(4.0, timeout)
        expected_message = (
            f"POST\n{_BATCH_ID}\n{_SUBMISSION_ID}\n{self._input_digest()}"
        )
        expected_signature = hmac.new(
            _SECRET,
            expected_message.encode("utf-8"),
            hashlib.sha256,
        ).hexdigest()
        self.assertEqual(expected_signature, headers["X-Settlement-Signature"])
        payload = json.loads(body)
        self.assertEqual(_SUBMISSION_ID, payload["submissionId"])
        self.assertEqual(
            [
                {"transactionId": 41, "rail": "PIX", "amount": "12.50"},
                {"transactionId": 42, "rail": "TED", "amount": "7.25"},
            ],
            payload["entries"],
        )

    def test_posts_med_reconciliation_with_nullable_legacy_count_and_hmac(self):
        source_digest = "d" * 64
        canonical = "\n".join((
            "2026-12-11",
            _SUBMISSION_ID,
            "",
            "1",
            "0.01",
            "0.01",
            source_digest,
        ))
        input_digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        reconciliation_id = "88396266-ec83-41e2-9952-27410e0f3006"
        response = {
            "reconciliationId": reconciliation_id,
            "submissionId": _SUBMISSION_ID,
            "referenceDate": "2026-12-11",
            "expectedCount": None,
            "observedCount": 1,
            "expectedVolume": "0.01",
            "observedVolume": "0.01",
            "netVariance": "0.00",
            "sourceDigest": source_digest,
            "inputDigest": input_digest,
            "status": "RECONCILED",
            "reconciled": True,
        }
        client, transport = self._client([self._response_bytes(response)])

        result = client.submit_pix_med_refund_reconciliation(
            "2026-12-11",
            _SUBMISSION_ID,
            None,
            1,
            Decimal("0.01"),
            Decimal("0.01"),
            source_digest,
        )

        self.assertTrue(result["reconciled"])
        self.assertEqual(Decimal("0.01"), result["observedVolume"])
        method, url, headers, body, _ = transport.calls[0]
        self.assertEqual("POST", method)
        self.assertTrue(url.endswith("/ledger/pix-med-refund-reconciliations"))
        signature = hmac.new(
            _SECRET,
            f"POST\n2026-12-11\n{_SUBMISSION_ID}\n{input_digest}".encode("utf-8"),
            hashlib.sha256,
        ).hexdigest()
        self.assertEqual(signature, headers["X-Pix-Med-Signature"])
        sent = json.loads(body)
        self.assertIsNone(sent["expectedCount"])
        self.assertEqual("0.01", sent["expectedVolume"])

    def test_rejects_med_response_with_a_different_cent_variance(self):
        source_digest = "e" * 64
        canonical = "\n".join((
            "2026-12-11",
            _SUBMISSION_ID,
            "1",
            "1",
            "0.02",
            "0.01",
            source_digest,
        ))
        input_digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        response = {
            "reconciliationId": _RECONCILIATION_ID,
            "submissionId": _SUBMISSION_ID,
            "referenceDate": "2026-12-11",
            "expectedCount": 1,
            "observedCount": 1,
            "expectedVolume": "0.02",
            "observedVolume": "0.01",
            "netVariance": "0.00",
            "sourceDigest": source_digest,
            "inputDigest": input_digest,
            "status": "DIVERGENT",
            "reconciled": False,
        }
        client, _ = self._client([self._response_bytes(response)])

        with self.assertRaisesRegex(SettlementClientError, "does not match"):
            client.submit_pix_med_refund_reconciliation(
                "2026-12-11",
                _SUBMISSION_ID,
                1,
                1,
                "0.02",
                "0.01",
                source_digest,
            )

    def test_sends_signed_request_over_the_real_http_transport(self):
        response_body = json.dumps(
            self._matched_response(input_digest=self._input_digest()),
            separators=(",", ":"),
        ).encode("utf-8")
        received = []

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self):
                length = int(self.headers["Content-Length"])
                received.append((
                    self.path,
                    self.headers["X-Settlement-Signature"],
                    self.rfile.read(length),
                ))
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(response_body)))
                self.end_headers()
                self.wfile.write(response_body)

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        worker = threading.Thread(target=server.serve_forever)
        worker.start()
        try:
            client = LedgerSettlementClient(
                f"http://127.0.0.1:{server.server_port}",
                _SECRET,
                timeout_seconds=4,
            )

            result = client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())
        finally:
            server.shutdown()
            server.server_close()
            worker.join()

        self.assertTrue(result["reconciled"])
        self.assertEqual(1, len(received))
        self.assertTrue(received[0][0].endswith("/reconciliations"))
        self.assertEqual(
            json.loads(received[0][2])["submissionId"],
            _SUBMISSION_ID,
        )

    def test_recovers_ambiguous_post_by_the_same_signed_submission_id(self):
        response = self._matched_response(input_digest=self._input_digest())
        client, transport = self._client([
            SettlementTransportError("connection closed"),
            self._response_bytes(response),
        ])

        result = client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())

        self.assertEqual(_RECONCILIATION_ID, result["reconciliationId"])
        self.assertEqual(["POST", "GET"], [call[0] for call in transport.calls])
        method, url, headers, body, _ = transport.calls[1]
        self.assertEqual("GET", method)
        self.assertTrue(url.endswith(
            f"/reconciliations/submissions/{_SUBMISSION_ID}"
        ))
        self.assertIsNone(body)
        expected_signature = hmac.new(
            _SECRET,
            f"GET\n{_BATCH_ID}\n{_SUBMISSION_ID}".encode("utf-8"),
            hashlib.sha256,
        ).hexdigest()
        self.assertEqual(expected_signature, headers["X-Settlement-Signature"])

    def test_retries_same_idempotency_key_only_after_signed_lookup_misses(self):
        response = self._matched_response(input_digest=self._input_digest())
        client, transport = self._client([
            LedgerHttpResponse(503, b""),
            LedgerHttpResponse(404, b""),
            self._response_bytes(response),
        ])

        result = client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())

        self.assertTrue(result["reconciled"])
        self.assertEqual(["POST", "GET", "POST"], [call[0] for call in transport.calls])
        self.assertEqual(transport.calls[0][3], transport.calls[2][3])
        self.assertEqual(
            transport.calls[0][2]["X-Settlement-Signature"],
            transport.calls[2][2]["X-Settlement-Signature"],
        )

    def test_refuses_to_guess_when_both_submission_attempts_are_uncertain(self):
        client, transport = self._client([
            SettlementTransportError("connection closed"),
            LedgerHttpResponse(404, b""),
            SettlementServerError("service unavailable"),
            LedgerHttpResponse(404, b""),
        ])

        with self.assertRaises(SettlementRecoveryError):
            client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())

        self.assertEqual(4, len(transport.calls))
        self.assertEqual(["POST", "GET", "POST", "GET"], [
            call[0] for call in transport.calls
        ])

    def test_rejects_a_persisted_response_for_different_request_content(self):
        response = self._matched_response(input_digest="f" * 64)
        client, transport = self._client([
            SettlementTransportError("connection closed"),
            self._response_bytes(response),
        ])

        with self.assertRaisesRegex(SettlementRecoveryError, "accepted"):
            client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())

        self.assertEqual(["POST", "GET"], [call[0] for call in transport.calls])

    def test_rejects_financially_inconsistent_service_response(self):
        response = self._matched_response(input_digest=self._input_digest())
        response["observedVolume"] = "19.74"
        client, transport = self._client([self._response_bytes(response)])

        with self.assertRaisesRegex(SettlementClientError, "summary"):
            client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())

        self.assertEqual(1, len(transport.calls))

    def test_creates_idempotent_cases_per_persisted_reconciliation(self):
        first_response = self._divergent_response()
        client, _ = self._client([])
        queue = ReconciliationCaseQueue(
            clock=lambda: datetime(2026, 12, 19, tzinfo=timezone.utc)
        )

        first = client.ingest_case_queue(first_response, queue)
        replay = client.ingest_case_queue(first_response, queue)

        self.assertEqual(first, replay)
        self.assertEqual(3, queue.summary().total_cases)
        self.assertTrue(all(case.status is CaseStatus.OPEN for case in first))
        self.assertEqual(
            {"AMOUNT_MISMATCH", "MISSING_BANK", "MISSING_INTERNAL"},
            {case.code for case in first},
        )
        next_response = self._divergent_response(
            reconciliation_id="b34c89b5-e22b-435b-a234-7f833420ba9e",
            submission_id="4432486f-155f-4efb-8c39-59e81dd8b801",
            input_digest="c" * 64,
        )

        second = client.ingest_case_queue(next_response, queue)

        self.assertEqual(3, len(second))
        self.assertEqual(6, queue.summary().total_cases)
        self.assertTrue(
            set(case.alert_id for case in first).isdisjoint(
                case.alert_id for case in second
            )
        )

    def test_submits_and_routes_divergences_to_the_review_queue(self):
        entries = [
            {"transactionId": 41, "rail": "PIX", "amount": "12.60"},
            {"transactionId": 99, "rail": "TED", "amount": "1.00"},
        ]
        canonical = "41|PIX|12.60\n99|TED|1.00"
        digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        response = self._divergent_response(input_digest=digest)
        client, transport = self._client([self._response_bytes(response)])
        queue = ReconciliationCaseQueue()

        result, cases = client.submit_and_ingest(
            _BATCH_ID,
            _SUBMISSION_ID,
            entries,
            queue,
        )

        self.assertEqual("DIVERGENT", result["status"])
        self.assertEqual(3, len(cases))
        self.assertEqual(3, queue.summary().total_cases)
        self.assertEqual("POST", transport.calls[0][0])

    def test_reconciled_batch_creates_no_review_cases(self):
        response = self._matched_response(input_digest=self._input_digest())
        client, _ = self._client([])
        queue = ReconciliationCaseQueue()

        cases = client.ingest_case_queue(response, queue)

        self.assertEqual((), cases)
        self.assertEqual(0, queue.summary().total_cases)

    def test_normalizes_negative_zero_before_signing_like_java_big_decimal(self):
        response = self._divergent_response()
        response["inputDigest"] = hashlib.sha256(
            b"41|PIX|0.00"
        ).hexdigest()
        response["expectedCount"] = 1
        response["observedCount"] = 1
        response["matchedCount"] = 0
        response["expectedVolume"] = "1.00"
        response["observedVolume"] = "0.00"
        response["matchedVolume"] = "0.00"
        response["netVariance"] = "1.00"
        response["lines"] = [
            {
                "transactionId": 8,
                "outcome": "MISSING_BANK",
                "expectedRail": "TED",
                "observedRail": None,
                "expectedAmount": "1.00",
                "observedAmount": None,
                "observedCount": 0,
                "variance": "1.00",
            },
            {
                "transactionId": 41,
                "outcome": "MISSING_INTERNAL",
                "expectedRail": None,
                "observedRail": "PIX",
                "expectedAmount": None,
                "observedAmount": "0.00",
                "observedCount": 1,
                "variance": "0.00",
            },
        ]
        client, transport = self._client([self._response_bytes(response)])

        result = client.submit(
            _BATCH_ID,
            _SUBMISSION_ID,
            [{"transactionId": 41, "rail": "PIX", "amount": "-0.00"}],
        )

        self.assertFalse(result["reconciled"])
        payload = json.loads(transport.calls[0][3])
        self.assertEqual(
            "0.00",
            payload["entries"][0]["amount"],
        )
        expected_signature = hmac.new(
            _SECRET,
            f"POST\n{_BATCH_ID}\n{_SUBMISSION_ID}\n{response['inputDigest']}".encode(
                "utf-8"
            ),
            hashlib.sha256,
        ).hexdigest()
        self.assertEqual(
            expected_signature,
            transport.calls[0][2]["X-Settlement-Signature"],
        )

    def test_reconciles_high_volume_partner_submission_without_losing_amounts(self):
        count = 3000
        entries = [
            {
                "transactionId": transaction_id,
                "rail": "PIX" if transaction_id % 2 == 0 else "TED",
                "amount": "0.01",
            }
            for transaction_id in range(1, count + 1)
        ]
        ordered = sorted(entries, key=lambda row: row["transactionId"])
        canonical = "\n".join(
            f"{row['transactionId']}|{row['rail']}|{row['amount']}"
            for row in ordered
        )
        input_digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        lines = [
            {
                "transactionId": row["transactionId"],
                "outcome": "CONFERIDO",
                "expectedRail": row["rail"],
                "observedRail": row["rail"],
                "expectedAmount": "0.01",
                "observedAmount": "0.01",
                "observedCount": 1,
                "variance": "0.00",
            }
            for row in ordered
        ]
        response = self._matched_response(input_digest=input_digest)
        response.update({
            "expectedCount": count,
            "observedCount": count,
            "matchedCount": count,
            "expectedVolume": "30.00",
            "observedVolume": "30.00",
            "matchedVolume": "30.00",
            "lines": lines,
        })
        client, transport = self._client([self._response_bytes(response)])

        result = client.submit(_BATCH_ID, _SUBMISSION_ID, entries)

        self.assertTrue(result["reconciled"])
        self.assertEqual(count, result["matchedCount"])
        self.assertEqual(Decimal("30.00"), result["matchedVolume"])
        self.assertEqual(count, len(result["lines"]))
        self.assertEqual(
            count,
            len(json.loads(transport.calls[0][3])["entries"]),
        )

    def test_rejects_invalid_entries_before_sending_credentials(self):
        client, transport = self._client([])

        with self.assertRaisesRegex(ValueError, "unsupported rail"):
            client.submit(
                _BATCH_ID,
                _SUBMISSION_ID,
                [{"transactionId": 41, "rail": "SWIFT", "amount": "1.00"}],
            )
        with self.assertRaisesRegex(ValueError, "floating-point"):
            client.submit(
                _BATCH_ID,
                _SUBMISSION_ID,
                [{"transactionId": 41, "rail": "PIX", "amount": 1.25}],
            )
        self.assertEqual([], transport.calls)

    def test_rejects_http_errors_without_retrying_non_transient_responses(self):
        client, transport = self._client([LedgerHttpResponse(403, b"")])

        with self.assertRaises(SettlementHttpError) as error:
            client.submit(_BATCH_ID, _SUBMISSION_ID, self._entries())

        self.assertEqual(403, error.exception.status)
        self.assertEqual(["POST"], [call[0] for call in transport.calls])

    def test_requires_tls_except_for_loopback_development(self):
        with self.assertRaisesRegex(ValueError, "HTTPS"):
            LedgerSettlementClient("http://ledger.example.test", _SECRET)
        with self.assertRaisesRegex(ValueError, "32 bytes"):
            LedgerSettlementClient("https://ledger.example.test", "short")
        local = LedgerSettlementClient("http://localhost:8080", _SECRET)
        self.assertIsInstance(local.new_submission_id(), str)
        self.assertEqual(
            _SUBMISSION_ID,
            LedgerSettlementClient._submission_id(local, _SUBMISSION_ID),
        )

    def test_loads_credentials_from_environment_without_a_source_default(self):
        with patch.dict(os.environ, {
            "LEDGER_BASE_URL": "https://ledger.example.test",
            "SETTLEMENT_BANK_HMAC_SECRET": _SECRET.decode("utf-8"),
        }):
            client = LedgerSettlementClient.from_environment()

        self.assertIsInstance(client, LedgerSettlementClient)
        with patch.dict(os.environ, {}, clear=True):
            with self.assertRaisesRegex(RuntimeError, "are required"):
                LedgerSettlementClient.from_environment()


if __name__ == "__main__":
    unittest.main()
