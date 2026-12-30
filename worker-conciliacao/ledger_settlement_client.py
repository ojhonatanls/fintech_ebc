# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass
from decimal import Decimal, InvalidOperation
import hashlib
import hmac
import json
import math
import os
import re
from typing import Callable, Iterable, Mapping
from datetime import date
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from uuid import UUID, uuid4

from batch_reconciler import BatchReport, ReconciliationFinding
from reconciliation_case_queue import ReconciliationCase, ReconciliationCaseQueue


_CENT = Decimal("0.01")
_ZERO = Decimal("0.00")
_LONG_MAX = 9_223_372_036_854_775_807
_MAXIMUM_ENTRIES = 50_000
_MAXIMUM_RESULT_LINES = 100_000
_MAXIMUM_RESPONSE_BYTES = 20 * 1024 * 1024
_BATCH_ID_PATTERN = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]{0,63}\Z")
_DIGEST_PATTERN = re.compile(r"[0-9a-f]{64}\Z")
_SUPPORTED_RAILS = frozenset({"PIX", "TED"})
_OUTCOMES = frozenset({
    "CONFERIDO",
    "DUPLICATE_REFERENCE",
    "MISSING_INTERNAL",
    "MISSING_BANK",
    "RAIL_MISMATCH",
    "AMOUNT_MISMATCH",
})


class SettlementClientError(RuntimeError):
    pass


class SettlementTransportError(SettlementClientError):
    pass


class SettlementServerError(SettlementClientError):
    pass


class SettlementRecoveryError(SettlementClientError):
    pass


class SettlementHttpError(SettlementClientError):
    def __init__(self, status: int):
        super().__init__(f"ledger settlement request failed with HTTP {status}")
        self.status = status


@dataclass(frozen=True)
class LedgerHttpResponse:
    status: int
    body: bytes


class SettlementValueNormalizer:
    def money(
        self,
        value: object,
        field: str,
        *,
        allow_negative: bool = False,
    ) -> Decimal:
        if isinstance(value, bool) or isinstance(value, float):
            raise ValueError(f"{field} must not use a binary floating-point value")
        try:
            amount = value if isinstance(value, Decimal) else Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"{field} must be a valid amount") from None
        if (
            not amount.is_finite()
            or (not allow_negative and amount < 0)
            or amount.as_tuple().exponent < -2
        ):
            raise ValueError(f"{field} must be a finite amount with at most two decimals")
        try:
            normalized = amount.quantize(_CENT)
        except InvalidOperation:
            raise ValueError(f"{field} exceeds the supported precision") from None
        if normalized.is_zero():
            normalized = _ZERO
        if len(normalized.as_tuple().digits) > 18:
            raise ValueError(f"{field} exceeds the supported precision")
        return normalized

    def batch_id(self, value: object) -> str:
        if not isinstance(value, str) or not _BATCH_ID_PATTERN.fullmatch(value):
            raise ValueError("batch_id is invalid")
        return value

    def submission_id(self, value: object) -> str:
        if isinstance(value, UUID):
            return str(value)
        if not isinstance(value, str):
            raise ValueError("submission_id must be a UUID")
        try:
            normalized = str(UUID(value))
        except (ValueError, AttributeError):
            raise ValueError("submission_id must be a UUID") from None
        if normalized != value.lower():
            raise ValueError("submission_id must use canonical UUID syntax")
        return normalized

    def optional_money(self, value: object, field: str) -> Decimal | None:
        if value is None:
            return None
        return self.money(value, field)

    def rail(self, value: object, *, optional: bool) -> str | None:
        if value is None and optional:
            return None
        if not isinstance(value, str) or value not in _SUPPORTED_RAILS:
            raise ValueError("rail is not supported")
        return value

    def integer(self, value: object, field: str) -> int:
        if (
            isinstance(value, bool)
            or not isinstance(value, int)
            or value < 0
            or value > _LONG_MAX
        ):
            raise ValueError(f"{field} must be a non-negative integer")
        return value

    def digest(self, value: object, field: str) -> str:
        if not isinstance(value, str) or not _DIGEST_PATTERN.fullmatch(value):
            raise ValueError(f"{field} must be a lowercase SHA-256 digest")
        return value


class _NoRedirectHandler(HTTPRedirectHandler):
    def redirect_request(
        self,
        request,
        file_pointer,
        code,
        message,
        headers,
        new_url,
    ):
        return None


@dataclass(frozen=True)
class _BankEntry:
    transaction_id: int
    rail: str
    amount: Decimal

    def as_payload(self) -> dict[str, object]:
        return {
            "transactionId": self.transaction_id,
            "rail": self.rail,
            "amount": format(self.amount, ".2f"),
        }

    def canonical_value(self) -> str:
        return (
            f"{self.transaction_id}|{self.rail}|"
            f"{format(self.amount, '.2f')}"
        )


class LedgerSettlementClient:
    def __init__(
        self,
        base_url: str,
        bank_hmac_secret: str | bytes,
        *,
        timeout_seconds: float = 10.0,
        transport: Callable[
            [str, str, Mapping[str, str], bytes | None, float],
            LedgerHttpResponse,
        ] | None = None,
    ):
        if not isinstance(base_url, str):
            raise TypeError("base_url must be a string")
        parsed_url = urlsplit(base_url)
        if (
            parsed_url.scheme not in {"http", "https"}
            or not parsed_url.hostname
            or parsed_url.username is not None
            or parsed_url.password is not None
            or parsed_url.query
            or parsed_url.fragment
        ):
            raise ValueError("base_url must be an absolute HTTP URL without credentials")
        if parsed_url.scheme != "https" and parsed_url.hostname not in {
            "localhost",
            "127.0.0.1",
            "::1",
        }:
            raise ValueError("base_url must use HTTPS outside loopback")
        if (
            isinstance(timeout_seconds, bool)
            or not isinstance(timeout_seconds, (int, float))
            or not math.isfinite(timeout_seconds)
            or timeout_seconds <= 0
            or timeout_seconds > 120
        ):
            raise ValueError("timeout_seconds must be between zero and 120")
        if isinstance(bank_hmac_secret, str):
            secret = bank_hmac_secret.encode("utf-8")
        elif isinstance(bank_hmac_secret, bytes):
            secret = bank_hmac_secret
        else:
            raise TypeError("bank_hmac_secret must be text or bytes")
        if len(secret) < 32:
            raise ValueError("bank_hmac_secret must contain at least 32 bytes")
        self._base_url = base_url.rstrip("/")
        self._secret = secret
        self._timeout_seconds = float(timeout_seconds)
        self._transport = transport or self._url_transport
        self._response_validator = SettlementValueNormalizer()

    @classmethod
    def from_environment(
        cls,
        *,
        timeout_seconds: float = 10.0,
        transport: Callable[
            [str, str, Mapping[str, str], bytes | None, float],
            LedgerHttpResponse,
        ] | None = None,
    ) -> "LedgerSettlementClient":
        base_url = os.environ.get("LEDGER_BASE_URL")
        secret = os.environ.get("SETTLEMENT_BANK_HMAC_SECRET")
        if not base_url or not secret:
            raise RuntimeError(
                "LEDGER_BASE_URL and SETTLEMENT_BANK_HMAC_SECRET are required"
            )
        return cls(
            base_url,
            secret,
            timeout_seconds=timeout_seconds,
            transport=transport,
        )

    @staticmethod
    def new_submission_id() -> str:
        return str(uuid4())

    def submit(
        self,
        batch_id: str,
        submission_id: str | UUID,
        entries: Iterable[Mapping[str, object]],
    ) -> dict[str, object]:
        normalized_batch_id = self._batch_id(batch_id)
        normalized_submission_id = self._submission_id(submission_id)
        normalized_entries = self._entries(entries)
        input_digest = self._input_digest(normalized_entries)
        body = json.dumps(
            {
                "submissionId": normalized_submission_id,
                "entries": [entry.as_payload() for entry in normalized_entries],
            },
            ensure_ascii=False,
            separators=(",", ":"),
        ).encode("utf-8")
        path = self._submission_collection_path(normalized_batch_id)
        signature = self._signature(
            f"POST\n{normalized_batch_id}\n"
            f"{normalized_submission_id}\n{input_digest}"
        )
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json",
            "X-Settlement-Signature": signature,
        }

        try:
            return self._post_result(
                path,
                body,
                headers,
                normalized_batch_id,
                normalized_submission_id,
                input_digest,
            )
        except (SettlementTransportError, SettlementServerError):
            try:
                recovered = self.get_by_submission_id(
                    normalized_batch_id,
                    normalized_submission_id,
                    expected_input_digest=input_digest,
                )
            except SettlementClientError as recovery_error:
                raise SettlementRecoveryError(
                    "could not determine whether the ledger accepted the submission"
                ) from recovery_error
            if recovered is not None:
                return recovered

            try:
                return self._post_result(
                    path,
                    body,
                    headers,
                    normalized_batch_id,
                    normalized_submission_id,
                    input_digest,
                )
            except (SettlementTransportError, SettlementServerError) as retry_error:
                try:
                    recovered = self.get_by_submission_id(
                        normalized_batch_id,
                        normalized_submission_id,
                        expected_input_digest=input_digest,
                    )
                except SettlementClientError as recovery_error:
                    raise SettlementRecoveryError(
                        "could not determine whether the ledger accepted the retry"
                    ) from recovery_error
                if recovered is not None:
                    return recovered
                raise SettlementRecoveryError(
                    "ledger submission remains unresolved after an idempotent retry"
                ) from retry_error

    def get_by_submission_id(
        self,
        batch_id: str,
        submission_id: str | UUID,
        *,
        expected_input_digest: str | None = None,
    ) -> dict[str, object] | None:
        normalized_batch_id = self._batch_id(batch_id)
        normalized_submission_id = self._submission_id(submission_id)
        path = self._submission_path(normalized_batch_id, normalized_submission_id)
        signature = self._signature(
            f"GET\n{normalized_batch_id}\n{normalized_submission_id}"
        )
        response = self._exchange(
            "GET",
            path,
            {
                "Accept": "application/json",
                "X-Settlement-Signature": signature,
            },
            None,
            allow_not_found=True,
        )
        if response is None:
            return None
        return self._validate_response(
            response,
            normalized_batch_id,
            normalized_submission_id,
            expected_input_digest,
        )

    def submit_pix_med_refund_reconciliation(
        self,
        reference_date: str,
        submission_id: str | UUID,
        expected_count: int | None,
        observed_count: int,
        expected_volume: object,
        observed_volume: object,
        source_digest: str,
    ) -> dict[str, object]:
        if not isinstance(reference_date, str):
            raise ValueError("reference_date must be an ISO date")
        try:
            normalized_date = date.fromisoformat(reference_date).isoformat()
        except ValueError:
            raise ValueError("reference_date must be an ISO date") from None
        if normalized_date != reference_date:
            raise ValueError("reference_date must be an ISO date")
        normalized_submission_id = self._submission_id(submission_id)
        expected_count = (
            None
            if expected_count is None
            else self._response_validator.integer(expected_count, "expectedCount")
        )
        observed_count = self._response_validator.integer(
            observed_count,
            "observedCount",
        )
        expected_amount = self._response_validator.money(
            expected_volume,
            "expectedVolume",
        )
        observed_amount = self._response_validator.money(
            observed_volume,
            "observedVolume",
        )
        source_digest = self._response_validator.digest(source_digest, "sourceDigest")
        canonical = "\n".join((
            normalized_date,
            normalized_submission_id,
            "" if expected_count is None else str(expected_count),
            str(observed_count),
            format(expected_amount, ".2f"),
            format(observed_amount, ".2f"),
            source_digest,
        ))
        input_digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        payload = json.dumps(
            {
                "submissionId": normalized_submission_id,
                "referenceDate": normalized_date,
                "expectedCount": expected_count,
                "observedCount": observed_count,
                "expectedVolume": format(expected_amount, ".2f"),
                "observedVolume": format(observed_amount, ".2f"),
                "sourceDigest": source_digest,
                "inputDigest": input_digest,
            },
            ensure_ascii=False,
            separators=(",", ":"),
        ).encode("utf-8")
        response = self._exchange(
            "POST",
            "/ledger/pix-med-refund-reconciliations",
            {
                "Content-Type": "application/json",
                "Accept": "application/json",
                "X-Pix-Med-Signature": self._signature(
                    f"POST\n{normalized_date}\n"
                    f"{normalized_submission_id}\n{input_digest}"
                ),
            },
            payload,
        )
        if not isinstance(response, Mapping):
            raise SettlementClientError("ledger returned an invalid PIX MED response")
        try:
            reconciliation_id = self._submission_id(
                response.get("reconciliationId")
            )
            response_submission_id = self._submission_id(
                response.get("submissionId")
            )
            response_date = response.get("referenceDate")
            response_expected_count = response.get("expectedCount")
            if response_expected_count is not None:
                response_expected_count = self._response_validator.integer(
                    response_expected_count,
                    "expectedCount",
                )
            response_observed_count = self._response_validator.integer(
                response.get("observedCount"),
                "observedCount",
            )
            response_expected_volume = self._response_validator.money(
                response.get("expectedVolume"),
                "expectedVolume",
            )
            response_observed_volume = self._response_validator.money(
                response.get("observedVolume"),
                "observedVolume",
            )
            variance = self._response_validator.money(
                response.get("netVariance"),
                "netVariance",
                allow_negative=True,
            )
            response_source_digest = self._response_validator.digest(
                response.get("sourceDigest"),
                "sourceDigest",
            )
            response_input_digest = self._response_validator.digest(
                response.get("inputDigest"),
                "inputDigest",
            )
        except (TypeError, ValueError) as error:
            raise SettlementClientError(str(error)) from None
        count_matches = (
            response_expected_count is None
            or response_expected_count == response_observed_count
        )
        reconciled = (
            count_matches
            and response_expected_volume == response_observed_volume
        )
        status = "RECONCILED" if reconciled else "DIVERGENT"
        if (
            response_submission_id != normalized_submission_id
            or response_date != normalized_date
            or response_expected_count != expected_count
            or response_observed_count != observed_count
            or response_expected_volume != expected_amount
            or response_observed_volume != observed_amount
            or response_source_digest != source_digest
            or response_input_digest != input_digest
            or variance != expected_amount - observed_amount
            or response.get("status") != status
            or response.get("reconciled") is not reconciled
        ):
            raise SettlementClientError(
                "ledger PIX MED response does not match the submitted reconciliation"
            )
        return {
            "reconciliationId": reconciliation_id,
            "submissionId": response_submission_id,
            "referenceDate": response_date,
            "expectedCount": response_expected_count,
            "observedCount": response_observed_count,
            "expectedVolume": response_expected_volume,
            "observedVolume": response_observed_volume,
            "netVariance": variance,
            "sourceDigest": response_source_digest,
            "inputDigest": response_input_digest,
            "status": status,
            "reconciled": reconciled,
        }

    def submit_and_ingest(
        self,
        batch_id: str,
        submission_id: str | UUID,
        entries: Iterable[Mapping[str, object]],
        case_queue: ReconciliationCaseQueue,
    ) -> tuple[dict[str, object], tuple[ReconciliationCase, ...]]:
        result = self.submit(batch_id, submission_id, entries)
        return result, self.ingest_case_queue(result, case_queue)

    def ingest_case_queue(
        self,
        response: Mapping[str, object],
        case_queue: ReconciliationCaseQueue,
    ) -> tuple[ReconciliationCase, ...]:
        if not isinstance(case_queue, ReconciliationCaseQueue):
            raise TypeError("case_queue must be a ReconciliationCaseQueue")
        batch_id = self._batch_id(response.get("batchId"))
        submission_id = self._submission_id(response.get("submissionId"))
        input_digest = response.get("inputDigest")
        if not isinstance(input_digest, str) or not _DIGEST_PATTERN.fullmatch(input_digest):
            raise ValueError("ledger response has an invalid inputDigest")
        normalized = self._validate_response(
            response,
            batch_id,
            submission_id,
            input_digest,
        )
        findings = []
        for line in normalized["lines"]:
            if line["outcome"] == "CONFERIDO":
                continue
            findings.append(ReconciliationFinding(
                str(line["transactionId"]),
                str(line["outcome"]),
                line["expectedAmount"],
                line["observedAmount"],
                line["variance"],
            ))
        report = BatchReport(
            batch_id,
            normalized["expectedVolume"],
            normalized["observedVolume"],
            normalized["matchedVolume"],
            normalized["matchedCount"],
            tuple(findings),
            normalized["reconciliationId"],
        )
        return case_queue.ingest(report)

    def _post_result(
        self,
        path: str,
        body: bytes,
        headers: Mapping[str, str],
        batch_id: str,
        submission_id: str,
        input_digest: str,
    ) -> dict[str, object]:
        response = self._exchange("POST", path, headers, body)
        return self._validate_response(
            response,
            batch_id,
            submission_id,
            input_digest,
        )

    def _exchange(
        self,
        method: str,
        path: str,
        headers: Mapping[str, str],
        body: bytes | None,
        *,
        allow_not_found: bool = False,
    ) -> dict[str, object] | None:
        try:
            response = self._transport(
                method,
                self._base_url + path,
                headers,
                body,
                self._timeout_seconds,
            )
        except SettlementClientError:
            raise
        except (TimeoutError, URLError, OSError) as error:
            raise SettlementTransportError("ledger request transport failed") from error
        if not isinstance(response, LedgerHttpResponse):
            raise TypeError("transport must return a LedgerHttpResponse")
        if not isinstance(response.status, int) or not isinstance(response.body, bytes):
            raise TypeError("transport returned an invalid HTTP response")
        if len(response.body) > _MAXIMUM_RESPONSE_BYTES:
            raise SettlementClientError("ledger response exceeds the permitted size")
        if allow_not_found and response.status == 404:
            return None
        if 500 <= response.status <= 599:
            raise SettlementServerError(
                f"ledger settlement service returned HTTP {response.status}"
            )
        if not 200 <= response.status <= 299:
            raise SettlementHttpError(response.status)
        try:
            decoded = json.loads(
                response.body.decode("utf-8"),
                parse_float=Decimal,
                parse_int=int,
            )
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise SettlementClientError("ledger returned invalid JSON") from None
        if not isinstance(decoded, dict):
            raise SettlementClientError("ledger response must be a JSON object")
        return decoded

    def _validate_response(
        self,
        response: Mapping[str, object],
        batch_id: str,
        submission_id: str,
        expected_input_digest: str | None,
    ) -> dict[str, object]:
        if not isinstance(response, Mapping):
            raise SettlementClientError("ledger response must be an object")
        try:
            reconciliation_id = self._submission_id(response.get("reconciliationId"))
            response_batch_id = self._batch_id(response.get("batchId"))
            response_submission_id = self._submission_id(response.get("submissionId"))
            input_digest = self._response_validator.digest(
                response.get("inputDigest"), "inputDigest")
            source_digest = self._response_validator.digest(
                response.get("sourceDigest"), "sourceDigest")
            expected_count = self._response_validator.integer(
                response.get("expectedCount"), "expectedCount")
            observed_count = self._response_validator.integer(
                response.get("observedCount"), "observedCount")
            matched_count = self._response_validator.integer(
                response.get("matchedCount"), "matchedCount")
            expected_volume = self._response_validator.money(
                response.get("expectedVolume"), "expectedVolume")
            observed_volume = self._response_validator.money(
                response.get("observedVolume"), "observedVolume")
            matched_volume = self._response_validator.money(
                response.get("matchedVolume"), "matchedVolume")
            net_variance = self._response_validator.money(
                response.get("netVariance"),
                "netVariance",
                allow_negative=True,
            )
            status = response.get("status")
            reconciled = response.get("reconciled")
            raw_lines = response.get("lines")
        except (TypeError, ValueError) as error:
            raise SettlementClientError(str(error)) from None

        if response_batch_id != batch_id or response_submission_id != submission_id:
            raise SettlementClientError("ledger response does not match the submission")
        if expected_input_digest is not None and input_digest != expected_input_digest:
            raise SettlementClientError("ledger response has a different inputDigest")
        if expected_count <= 0 or observed_count < 0 or matched_count < 0:
            raise SettlementClientError("ledger response has invalid reconciliation counts")
        if matched_count > expected_count or matched_count > observed_count:
            raise SettlementClientError("ledger response has inconsistent matched counts")
        if matched_volume > expected_volume:
            raise SettlementClientError("ledger response has inconsistent matched volume")
        if not isinstance(raw_lines, list) or len(raw_lines) > _MAXIMUM_RESULT_LINES:
            raise SettlementClientError("ledger response has invalid reconciliation lines")

        lines = [self._line(line, index) for index, line in enumerate(raw_lines, start=1)]
        if len({line["transactionId"] for line in lines}) != len(lines):
            raise SettlementClientError("ledger response contains duplicate transaction lines")
        line_expected_count = sum(line["expectedAmount"] is not None for line in lines)
        line_observed_count = sum(line["observedCount"] for line in lines)
        line_matched_count = sum(line["outcome"] == "CONFERIDO" for line in lines)
        line_expected_volume = sum(
            (line["expectedAmount"] or _ZERO for line in lines),
            _ZERO,
        )
        line_observed_volume = sum(
            (line["observedAmount"] or _ZERO for line in lines),
            _ZERO,
        )
        line_matched_volume = sum(
            (
                line["expectedAmount"]
                for line in lines
                if line["outcome"] == "CONFERIDO"
            ),
            _ZERO,
        )
        if (
            expected_count != line_expected_count
            or observed_count != line_observed_count
            or matched_count != line_matched_count
            or expected_volume != line_expected_volume
            or observed_volume != line_observed_volume
            or matched_volume != line_matched_volume
            or net_variance != expected_volume - observed_volume
        ):
            raise SettlementClientError("ledger response summary does not match its lines")

        expected_reconciled = (
            expected_count == observed_count == matched_count
            and expected_volume == matched_volume
            and net_variance == _ZERO
            and all(line["outcome"] == "CONFERIDO" for line in lines)
        )
        if (
            not isinstance(status, str)
            or status not in {"RECONCILED", "DIVERGENT"}
            or not isinstance(reconciled, bool)
            or reconciled != expected_reconciled
            or (status == "RECONCILED") != expected_reconciled
        ):
            raise SettlementClientError("ledger response has an invalid reconciliation status")

        return {
            "reconciliationId": reconciliation_id,
            "batchId": response_batch_id,
            "submissionId": response_submission_id,
            "inputDigest": input_digest,
            "sourceDigest": source_digest,
            "expectedCount": expected_count,
            "observedCount": observed_count,
            "matchedCount": matched_count,
            "expectedVolume": expected_volume,
            "observedVolume": observed_volume,
            "matchedVolume": matched_volume,
            "netVariance": net_variance,
            "status": status,
            "reconciled": reconciled,
            "lines": lines,
        }

    def _line(self, value: object, line_number: int) -> dict[str, object]:
        if not isinstance(value, Mapping):
            raise SettlementClientError(
                f"ledger response line {line_number} must be an object"
            )
        transaction_id = self._response_validator.integer(
            value.get("transactionId"),
            "transactionId",
        )
        if transaction_id <= 0:
            raise SettlementClientError(
                f"ledger response line {line_number} has an invalid transactionId"
            )
        outcome = value.get("outcome")
        if not isinstance(outcome, str) or outcome not in _OUTCOMES:
            raise SettlementClientError(
                f"ledger response line {line_number} has an unsupported outcome"
            )
        expected_rail = self._response_validator.rail(
            value.get("expectedRail"),
            optional=True,
        )
        observed_rail = self._response_validator.rail(
            value.get("observedRail"),
            optional=True,
        )
        expected_amount = self._response_validator.optional_money(
            value.get("expectedAmount"),
            "expectedAmount",
        )
        observed_amount = self._response_validator.optional_money(
            value.get("observedAmount"),
            "observedAmount",
        )
        observed_count = self._response_validator.integer(
            value.get("observedCount"),
            "observedCount",
        )
        variance = self._response_validator.money(
            value.get("variance"),
            "variance",
            allow_negative=True,
        )
        if (
            observed_count < 0
            or (expected_amount is None) != (expected_rail is None)
            or (expected_amount is not None and expected_amount <= _ZERO)
            or (observed_count == 0 and (observed_amount is not None or observed_rail is not None))
            or (observed_count > 0 and observed_amount is None)
            or (observed_count == 1 and observed_rail is None)
            or variance != (expected_amount or _ZERO) - (observed_amount or _ZERO)
        ):
            raise SettlementClientError(
                f"ledger response line {line_number} has inconsistent amounts"
            )

        if outcome == "CONFERIDO":
            valid = (
                expected_amount is not None
                and observed_amount is not None
                and expected_rail == observed_rail
                and expected_amount == observed_amount
                and observed_count == 1
            )
        elif outcome == "DUPLICATE_REFERENCE":
            valid = observed_count > 1
        elif outcome == "MISSING_INTERNAL":
            valid = expected_amount is None and observed_count > 0
        elif outcome == "MISSING_BANK":
            valid = expected_amount is not None and observed_count == 0
        elif outcome == "RAIL_MISMATCH":
            valid = (
                expected_amount is not None
                and observed_amount is not None
                and observed_count == 1
                and expected_rail != observed_rail
            )
        else:
            valid = (
                expected_amount is not None
                and observed_amount is not None
                and observed_count == 1
                and expected_rail == observed_rail
                and expected_amount != observed_amount
            )
        if not valid:
            raise SettlementClientError(
                f"ledger response line {line_number} conflicts with its outcome"
            )
        return {
            "transactionId": transaction_id,
            "outcome": outcome,
            "expectedRail": expected_rail,
            "observedRail": observed_rail,
            "expectedAmount": expected_amount,
            "observedAmount": observed_amount,
            "observedCount": observed_count,
            "variance": variance,
        }

    def _entries(
        self,
        entries: Iterable[Mapping[str, object]],
    ) -> tuple[_BankEntry, ...]:
        if entries is None:
            raise ValueError("entries are required")
        normalized = []
        for row_number, entry in enumerate(entries, start=1):
            if row_number > _MAXIMUM_ENTRIES:
                raise ValueError("statement exceeds the maximum entry count")
            if not isinstance(entry, Mapping):
                raise ValueError(f"entry {row_number} must be a mapping")
            transaction_id = entry.get("transactionId", entry.get("transaction_id"))
            if (
                isinstance(transaction_id, bool)
                or not isinstance(transaction_id, int)
                or transaction_id <= 0
                or transaction_id > _LONG_MAX
            ):
                raise ValueError(f"entry {row_number} has an invalid transactionId")
            rail = entry.get("rail")
            if not isinstance(rail, str) or rail.strip().upper() not in _SUPPORTED_RAILS:
                raise ValueError(f"entry {row_number} has an unsupported rail")
            amount = self._response_validator.money(
                entry.get("amount"),
                f"entry {row_number} amount",
            )
            if len(amount.as_tuple().digits) > 18:
                raise ValueError(f"entry {row_number} amount exceeds the ledger limit")
            normalized.append(_BankEntry(transaction_id, rail.strip().upper(), amount))
        total = sum((entry.amount for entry in normalized), _ZERO)
        if len(total.as_tuple().digits) > 18:
            raise ValueError("statement volume exceeds the ledger limit")
        return tuple(sorted(
            normalized,
            key=lambda entry: (entry.transaction_id, entry.rail, entry.amount),
        ))

    def _batch_id(self, value: object) -> str:
        return self._response_validator.batch_id(value)

    def _submission_id(self, value: object) -> str:
        return self._response_validator.submission_id(value)

    def _input_digest(self, entries: tuple[_BankEntry, ...]) -> str:
        canonical = "\n".join(entry.canonical_value() for entry in entries)
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()

    def _signature(self, message: str) -> str:
        return hmac.new(
            self._secret,
            message.encode("utf-8"),
            hashlib.sha256,
        ).hexdigest()

    def _submission_collection_path(self, batch_id: str) -> str:
        return f"/ledger/settlement-batches/{quote(batch_id, safe='')}/reconciliations"

    def _submission_path(self, batch_id: str, submission_id: str) -> str:
        return (
            f"/ledger/settlement-batches/{quote(batch_id, safe='')}"
            f"/reconciliations/submissions/{submission_id}"
        )

    def _url_transport(
        self,
        method: str,
        url: str,
        headers: Mapping[str, str],
        body: bytes | None,
        timeout: float,
    ) -> LedgerHttpResponse:
        request = Request(url, data=body, headers=dict(headers), method=method)
        try:
            opener = build_opener(_NoRedirectHandler())
            with opener.open(request, timeout=timeout) as response:
                return LedgerHttpResponse(
                    response.status,
                    response.read(_MAXIMUM_RESPONSE_BYTES + 1),
                )
        except HTTPError as error:
            return LedgerHttpResponse(
                error.code,
                error.read(_MAXIMUM_RESPONSE_BYTES + 1),
            )
        except (TimeoutError, URLError, OSError) as error:
            raise SettlementTransportError("ledger request transport failed") from error
