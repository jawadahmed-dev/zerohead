import { Link } from "react-router";
import { useCostsSummary } from "../api/hooks";
import type { Budget, CompanyId } from "../api/types";
import { budgetStatus, totalCosts } from "../lib/governance";
import { formatMoneyE7 } from "../lib/money";
import { useThisMonth } from "../lib/useNow";

/** What the company spent this month against its budget. Usage with no known price is never $0. */
export function MonthlySpend({ companyId, budgets }: { companyId: CompanyId; budgets: readonly Budget[] }) {
  const costs = useCostsSummary(companyId, useThisMonth(), "agent").data;
  if (!costs) return null;
  const totals = totalCosts(costs);
  const budget = budgets.find((one) => one.scope === "company");
  const status = budget ? budgetStatus(budget, totals.countedE7) : null;
  const notes = [
    status?.blocksNewRuns ? "Nothing new starts" : status?.level === "over" ? "Limit reached" : null,
    totals.hasEstimated ? "Includes estimates" : null,
    totals.hasUnpriced && totals.countedE7 ? "Some usage has no price" : null,
  ].filter(Boolean);
  return (
    <Link to="/budgets" className="monthly-spend">
      <span className="monthly-spend-line">
        Spent this month
        <strong>
          {totals.hasUnpriced && !totals.countedE7 ? "Unpriced" : formatMoneyE7(totals.countedE7)}
          {budget ? ` of ${formatMoneyE7(budget.limit_e7)}` : ""}
        </strong>
      </span>
      {status ? <progress aria-label="Company budget used" max={100} value={Math.min(100, status.percent)} /> : null}
      {notes.length ? <span>{notes.join(". ")}</span> : null}
    </Link>
  );
}
