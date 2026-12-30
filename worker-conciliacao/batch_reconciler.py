# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from collections import Counter, defaultdict
from dataclasses import dataclass
from decimal import Decimal, InvalidOperation
from typing import Iterable, Mapping


_ZERO = Decimal("0.00")
_SUPPORTED_RAILS = frozenset({"PIX", "TED"})


@dataclass(frozen=True)
class ReconciliationFinding:
    transaction_id: str
    code: str
    internal_amount: Decimal | None
    bank_amount: Decimal | None
    variance: Decimal


@dataclass(frozen=True)
class BatchReport:
    batch_id: str
    internal_total: Decimal
    bank_total: Decimal
    matched_total: Decimal
    matched_count: int
    findings: tuple[ReconciliationFinding, ...]
    reconciliation_id: str | None = None

    @property
    def net_variance(self) -> Decimal:
        return self.internal_total - self.bank_total

    @property
    def is_reconciled(self) -> bool:
        return not self.findings and self.net_variance == _ZERO


class BatchReconciler:
    def reconcile(
        self,
        batch_id: str,
        internal_transactions: Iterable[Mapping[str, object]],
        bank_transactions: Iterable[Mapping[str, object]],
    ) -> BatchReport:
        if not isinstance(batch_id, str) or not batch_id.strip():
            raise ValueError("batch_id must be a non-empty string")

        internal = self._normalize(internal_transactions, "internal")
        bank = self._normalize(bank_transactions, "bank")
        internal_total = sum((entry["amount"] for entry in internal), _ZERO)
        bank_total = sum((entry["amount"] for entry in bank), _ZERO)
        internal_by_id = self._group_by_id(internal)
        bank_by_id = self._group_by_id(bank)
        all_ids = sorted(set(internal_by_id) | set(bank_by_id))
        findings = []
        matched_total = _ZERO
        matched_count = 0

        for transaction_id in all_ids:
            internal_entries = internal_by_id.get(transaction_id, [])
            bank_entries = bank_by_id.get(transaction_id, [])
            if len(internal_entries) > 1 or len(bank_entries) > 1:
                findings.append(ReconciliationFinding(
                    transaction_id,
                    "DUPLICATE_REFERENCE",
                    self._sum_amounts(internal_entries),
                    self._sum_amounts(bank_entries),
                    self._sum_amounts(internal_entries) - self._sum_amounts(bank_entries),
                ))
                continue
            if not internal_entries:
                amount = bank_entries[0]["amount"]
                findings.append(ReconciliationFinding(
                    transaction_id, "MISSING_INTERNAL", None, amount, -amount))
                continue
            if not bank_entries:
                amount = internal_entries[0]["amount"]
                findings.append(ReconciliationFinding(
                    transaction_id, "MISSING_BANK", amount, None, amount))
                continue

            ledger_entry = internal_entries[0]
            statement_entry = bank_entries[0]
            if ledger_entry["rail"] != statement_entry["rail"]:
                findings.append(ReconciliationFinding(
                    transaction_id,
                    "RAIL_MISMATCH",
                    ledger_entry["amount"],
                    statement_entry["amount"],
                    ledger_entry["amount"] - statement_entry["amount"],
                ))
            elif ledger_entry["amount"] != statement_entry["amount"]:
                findings.append(ReconciliationFinding(
                    transaction_id,
                    "AMOUNT_MISMATCH",
                    ledger_entry["amount"],
                    statement_entry["amount"],
                    ledger_entry["amount"] - statement_entry["amount"],
                ))
            else:
                matched_count += 1
                matched_total += ledger_entry["amount"]

        return BatchReport(
            batch_id.strip(),
            internal_total,
            bank_total,
            matched_total,
            matched_count,
            tuple(findings),
        )

    def _normalize(
        self, transactions: Iterable[Mapping[str, object]], source: str
    ) -> list[dict[str, object]]:
        if transactions is None:
            raise ValueError(f"{source} transactions are required")
        normalized = []
        for row_number, transaction in enumerate(transactions, start=1):
            if not isinstance(transaction, Mapping):
                raise ValueError(f"{source} row {row_number} must be a mapping")
            transaction_id = transaction.get("transaction_id")
            rail = transaction.get("rail")
            if not isinstance(transaction_id, str) or not transaction_id.strip():
                raise ValueError(f"{source} row {row_number} has no transaction_id")
            if not isinstance(rail, str) or rail.strip().upper() not in _SUPPORTED_RAILS:
                raise ValueError(f"{source} row {row_number} has an unsupported rail")
            amount = self._money(transaction.get("amount"), source, row_number)
            normalized.append({
                "transaction_id": transaction_id.strip(),
                "rail": rail.strip().upper(),
                "amount": amount,
            })
        return normalized

    def _money(self, value: object, source: str, row_number: int) -> Decimal:
        try:
            amount = Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"{source} row {row_number} has an invalid amount") from None
        if not amount.is_finite() or amount < 0 or amount.as_tuple().exponent < -2:
            raise ValueError(f"{source} row {row_number} has an invalid amount")
        return amount.quantize(_ZERO)

    def _group_by_id(self, transactions: list[dict[str, object]]) -> dict[str, list[dict[str, object]]]:
        grouped = defaultdict(list)
        for transaction in transactions:
            grouped[transaction["transaction_id"]].append(transaction)
        return grouped

    def _sum_amounts(self, entries: list[dict[str, object]]) -> Decimal:
        return sum((entry["amount"] for entry in entries), _ZERO)
