# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass
from decimal import Decimal, InvalidOperation

from batch_reconciler import BatchReport, ReconciliationFinding


_ZERO = Decimal("0.00")


@dataclass(frozen=True)
class ReconciliationAlert:
    alert_id: str
    batch_id: str
    transaction_id: str
    code: str
    severity: str
    variance: Decimal
    message: str


class DivergenceAnalyzer:
    def __init__(self, materiality_threshold: Decimal = Decimal("1000.00")):
        try:
            threshold = Decimal(str(materiality_threshold))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError("materiality_threshold must be a valid amount") from None
        if not threshold.is_finite() or threshold <= 0 or threshold.as_tuple().exponent < -2:
            raise ValueError("materiality_threshold must be positive with at most two decimals")
        self.materiality_threshold = threshold.quantize(_ZERO)

    def analyze(self, report: BatchReport) -> tuple[ReconciliationAlert, ...]:
        if not isinstance(report, BatchReport):
            raise TypeError("report must be a BatchReport")
        alerts = []
        seen_ids = set()
        for finding in report.findings:
            if not isinstance(finding, ReconciliationFinding):
                raise TypeError("report contains an unsupported finding")
            alert_id = f"{report.batch_id}:{finding.transaction_id}:{finding.code}"
            if report.reconciliation_id is not None:
                alert_id += f":{report.reconciliation_id}"
            if alert_id in seen_ids:
                continue
            seen_ids.add(alert_id)
            severity = self._severity(finding)
            alerts.append(ReconciliationAlert(
                alert_id,
                report.batch_id,
                finding.transaction_id,
                finding.code,
                severity,
                finding.variance,
                self._message(finding),
            ))
        return tuple(alerts)

    def _severity(self, finding: ReconciliationFinding) -> str:
        if finding.code == "DUPLICATE_REFERENCE":
            return "CRITICAL"
        if finding.code in {"MISSING_BANK", "MISSING_INTERNAL", "RAIL_MISMATCH"}:
            return "HIGH"
        if abs(finding.variance) >= self.materiality_threshold:
            return "HIGH"
        return "MEDIUM"

    def _message(self, finding: ReconciliationFinding) -> str:
        if finding.code == "MISSING_BANK":
            return "Transaction is present in the internal ledger but absent from the bank statement."
        if finding.code == "MISSING_INTERNAL":
            return "Transaction is present in the bank statement but absent from the internal ledger."
        if finding.code == "DUPLICATE_REFERENCE":
            return "Transaction reference occurs more than once in at least one source."
        if finding.code == "RAIL_MISMATCH":
            return "Transaction payment rail differs between the ledger and bank statement."
        return "Transaction amount differs between the ledger and bank statement."
