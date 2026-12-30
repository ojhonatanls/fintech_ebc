# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from collections import defaultdict, deque
from dataclasses import dataclass
from datetime import datetime, timedelta
from decimal import Decimal, InvalidOperation
import re
import unicodedata
from typing import Iterable


@dataclass(frozen=True)
class Payment:
    transaction_id: str
    originator_id: str
    originator_name: str
    beneficiary_id: str
    beneficiary_name: str
    amount: Decimal
    occurred_at: datetime


@dataclass(frozen=True)
class RestrictedParty:
    party_id: str
    name: str


@dataclass(frozen=True)
class ComplianceAlert:
    alert_id: str
    alert_type: str
    subject_id: str
    transaction_ids: tuple[str, ...]
    total_amount: Decimal
    severity: str
    matched_party: str | None


class AMLComplianceScanner:
    def __init__(
        self,
        reporting_threshold: Decimal = Decimal("10000.00"),
        lookback: timedelta = timedelta(hours=24),
        minimum_transfer_count: int = 3,
    ):
        threshold = self._money(reporting_threshold, "reporting_threshold")
        if threshold <= 0:
            raise ValueError("reporting_threshold must be positive")
        if not isinstance(lookback, timedelta) or lookback <= timedelta(0):
            raise ValueError("lookback must be a positive timedelta")
        if not isinstance(minimum_transfer_count, int) or minimum_transfer_count < 2:
            raise ValueError("minimum_transfer_count must be at least two")
        self.reporting_threshold = threshold
        self.lookback = lookback
        self.minimum_transfer_count = minimum_transfer_count

    def scan(
        self,
        payments: Iterable[Payment],
        restricted_parties: Iterable[RestrictedParty] = (),
    ) -> tuple[ComplianceAlert, ...]:
        normalized_payments = [self._validate_payment(payment) for payment in payments]
        parties = [self._validate_party(party) for party in restricted_parties]
        alerts = self._restricted_party_alerts(normalized_payments, parties)
        alerts.extend(self._smurfing_alerts(normalized_payments))
        alerts.sort(key=lambda alert: (alert.alert_type, alert.subject_id, alert.alert_id))
        return tuple(alerts)

    def _validate_payment(self, payment: Payment) -> Payment:
        if not isinstance(payment, Payment):
            raise TypeError("payments must contain Payment records")
        for field in (
            "transaction_id",
            "originator_id",
            "originator_name",
            "beneficiary_id",
            "beneficiary_name",
        ):
            value = getattr(payment, field)
            if not isinstance(value, str) or not value.strip():
                raise ValueError(f"{field} must be a non-empty string")
        amount = self._money(payment.amount, "payment amount")
        if amount <= 0:
            raise ValueError("payment amount must be positive")
        if not isinstance(payment.occurred_at, datetime) or payment.occurred_at.tzinfo is None:
            raise ValueError("occurred_at must be timezone-aware")
        return Payment(
            payment.transaction_id.strip(),
            payment.originator_id.strip(),
            payment.originator_name.strip(),
            payment.beneficiary_id.strip(),
            payment.beneficiary_name.strip(),
            amount,
            payment.occurred_at,
        )

    def _validate_party(self, party: RestrictedParty) -> RestrictedParty:
        if not isinstance(party, RestrictedParty):
            raise TypeError("restricted_parties must contain RestrictedParty records")
        if not party.party_id.strip() and not party.name.strip():
            raise ValueError("a restricted party requires an identifier or name")
        return RestrictedParty(party.party_id.strip(), party.name.strip())

    def _money(self, value: Decimal, field: str) -> Decimal:
        try:
            amount = Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"{field} must be a valid decimal amount") from None
        if not amount.is_finite() or amount.as_tuple().exponent < -2:
            raise ValueError(f"{field} must be finite with at most two decimal places")
        return amount.quantize(Decimal("0.01"))

    def _restricted_party_alerts(
        self, payments: list[Payment], parties: list[RestrictedParty]
    ) -> list[ComplianceAlert]:
        alerts = []
        for payment in payments:
            subjects = (
                (payment.originator_id, payment.originator_name),
                (payment.beneficiary_id, payment.beneficiary_name),
            )
            for subject_id, subject_name in subjects:
                party = next(
                    (
                        item
                        for item in parties
                        if self._same_identifier(item.party_id, subject_id)
                        or self._same_name(item.name, subject_name)
                    ),
                    None,
                )
                if party is not None:
                    party_key = party.party_id or self._canonical(party.name)
                    alerts.append(ComplianceAlert(
                        f"RESTRICTED:{payment.transaction_id}:{party_key}",
                        "RESTRICTED_PARTY_MATCH",
                        subject_id,
                        (payment.transaction_id,),
                        payment.amount,
                        "CRITICAL",
                        party.party_id or party.name,
                    ))
        return alerts

    def _smurfing_alerts(self, payments: list[Payment]) -> list[ComplianceAlert]:
        by_originator = defaultdict(list)
        for payment in payments:
            by_originator[payment.originator_id].append(payment)
        alerts = []
        for originator_id, transactions in by_originator.items():
            transactions.sort(key=lambda payment: (payment.occurred_at, payment.transaction_id))
            window = deque()
            running_total = Decimal("0.00")
            for payment in transactions:
                window.append(payment)
                running_total += payment.amount
                cutoff = payment.occurred_at - self.lookback
                while window and window[0].occurred_at < cutoff:
                    running_total -= window.popleft().amount
                if (
                    len(window) >= self.minimum_transfer_count
                    and running_total >= self.reporting_threshold
                    and all(item.amount < self.reporting_threshold for item in window)
                ):
                    references = tuple(item.transaction_id for item in window)
                    first_reference = references[0]
                    last_reference = references[-1]
                    alerts.append(ComplianceAlert(
                        f"SMURFING:{originator_id}:{first_reference}:{last_reference}",
                        "SUSPICIOUS_STRUCTURING",
                        originator_id,
                        references,
                        running_total,
                        "HIGH",
                        None,
                    ))
                    while len(window) > self.minimum_transfer_count:
                        running_total -= window.popleft().amount
        return alerts

    def _same_identifier(self, left: str, right: str) -> bool:
        return bool(left and right and self._canonical(left) == self._canonical(right))

    def _same_name(self, left: str, right: str) -> bool:
        return bool(left and right and self._canonical(left) == self._canonical(right))

    def _canonical(self, value: str) -> str:
        normalized = unicodedata.normalize("NFKD", value).casefold()
        ascii_text = normalized.encode("ascii", "ignore").decode("ascii")
        return re.sub(r"[^a-z0-9]", "", ascii_text)
