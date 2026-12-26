"""05 FINANCE — Deterministic CSV importer with Decimal totals, date/currency validation, and anomaly/duplicate flags."""

from __future__ import annotations

import csv
import re
from collections import defaultdict
from datetime import datetime
from decimal import Decimal, InvalidOperation
from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.config import resolve_safe_path
from jarvis.models import AgentId, FinanceAnomaly, FinanceOutput


class FinanceAgent(BaseAgent):
    agent_id = AgentId.FINANCE

    _DATE_FORMATS = ("%Y-%m-%d", "%m/%d/%Y", "%d/%m/%Y", "%Y/%m/%d")

    def _parse_date(self, val: str) -> str | None:
        raw = str(val or "").strip()
        for fmt in self._DATE_FORMATS:
            try:
                return datetime.strptime(raw, fmt).strftime("%Y-%m-%d")
            except ValueError:
                continue
        return None

    def _parse_amount(self, val: str) -> Decimal | None:
        raw = str(val or "").strip()
        if not raw:
            return None
        cleaned = re.sub(r"[,$₹€£\s]", "", raw)
        try:
            dec = Decimal(cleaned)
            if not dec.is_finite():
                return None
            return dec.quantize(Decimal("0.01"))
        except InvalidOperation:
            return None

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> FinanceOutput:
        params = params or {}
        csv_rel = str(params.get("csv_path") or "workspace/demo/sample_expenses.csv")
        warnings: list[str] = []

        try:
            safe_csv = resolve_safe_path(csv_rel)
        except Exception as exc:
            return self.validate_output(
                FinanceOutput,
                FinanceOutput(
                    data_mode="BLOCKED_PATH",
                    csv_source=csv_rel,
                    warnings=[str(exc)],
                    payments_blocked=True,
                ),
            )

        if not safe_csv.exists():
            return self.validate_output(
                FinanceOutput,
                FinanceOutput(
                    data_mode="MISSING_CSV",
                    csv_source=str(safe_csv),
                    warnings=[f"CSV file not found: {csv_rel}. Upload a CSV or load the demo ledger."],
                    payments_blocked=True,
                ),
            )

        total_income = Decimal("0.00")
        total_expenses = Decimal("0.00")
        by_category: dict[str, Decimal] = defaultdict(lambda: Decimal("0.00"))
        anomalies: list[FinanceAnomaly] = []
        duplicate_rows: list[FinanceAnomaly] = []
        seen_signatures: dict[tuple[str, str, str, str, str, str], int] = {}
        currencies: set[str] = set()
        valid_count = 0

        with safe_csv.open("r", encoding="utf-8-sig", newline="") as fh:
            reader = csv.DictReader(fh)
            if not reader.fieldnames:
                warnings.append("CSV header is missing or empty.")
                return self.validate_output(
                    FinanceOutput,
                    FinanceOutput(csv_source=str(safe_csv), warnings=warnings, payments_blocked=True),
                )

            required = {"date", "merchant", "category", "type", "amount", "currency"}
            missing_cols = required - {c.strip().lower() for c in reader.fieldnames if c}
            if missing_cols:
                warnings.append(f"CSV missing required columns: {sorted(missing_cols)}")

            for idx, raw_row in enumerate(reader, start=2):
                row = {(k or "").strip().lower(): (v or "").strip() for k, v in raw_row.items()}
                date_norm = self._parse_date(row.get("date", ""))
                amt = self._parse_amount(row.get("amount", ""))
                merchant = row.get("merchant", "")
                category = row.get("category", "") or "Uncategorized"
                rtype = row.get("type", "").lower()
                currency = (row.get("currency", "") or "USD").upper()

                row_issues: list[str] = []
                if not date_norm:
                    row_issues.append("invalid_or_missing_date")
                if not merchant:
                    row_issues.append("missing_merchant")
                if amt is None:
                    row_issues.append("invalid_or_missing_amount")
                if rtype not in {"income", "expense"}:
                    row_issues.append("invalid_type_expected_income_or_expense")
                if not re.fullmatch(r"[A-Z]{3}", currency):
                    row_issues.append("invalid_currency_code")

                if row_issues:
                    anomalies.append(
                        FinanceAnomaly(
                            row_number=idx,
                            issue_type=",".join(row_issues),
                            detail=f"Row {idx} skipped from totals due to: {', '.join(row_issues)}",
                            raw_row=row,
                        )
                    )
                    continue

                assert date_norm is not None and amt is not None
                currencies.add(currency)
                sig = (date_norm, merchant.lower(), category.lower(), rtype, str(amt), currency)
                if sig in seen_signatures:
                    duplicate_rows.append(
                        FinanceAnomaly(
                            row_number=idx,
                            issue_type="duplicate_record",
                            detail=f"Row {idx} duplicates Row {seen_signatures[sig]} ({date_norm}, {merchant}, {amt} {currency}).",
                            raw_row=row,
                        )
                    )
                else:
                    seen_signatures[sig] = idx

                valid_count += 1
                if rtype == "income":
                    total_income += amt
                else:
                    total_expenses += amt
                    by_category[category] += amt

        if len(currencies) > 1:
            warnings.append(f"Mixed currencies detected ({sorted(currencies)}); verify conversion before consolidating.")

        net = (total_income - total_expenses).quantize(Decimal("0.01"))
        cat_str = {k: f"{v.quantize(Decimal('0.01')):.2f}" for k, v in sorted(by_category.items())}

        return self.validate_output(
            FinanceOutput,
            FinanceOutput(
                data_mode="CSV_DETERMINISTIC",
                csv_source=csv_rel,
                currency=next(iter(currencies)) if len(currencies) == 1 else "MIXED",
                valid_row_count=valid_count,
                total_income=f"{total_income.quantize(Decimal('0.01')):.2f}",
                total_expenses=f"{total_expenses.quantize(Decimal('0.01')):.2f}",
                net_balance=f"{net:.2f}",
                by_category=cat_str,
                anomalies=anomalies,
                duplicate_rows=duplicate_rows,
                payments_blocked=True,
                warnings=warnings,
            ),
        )
