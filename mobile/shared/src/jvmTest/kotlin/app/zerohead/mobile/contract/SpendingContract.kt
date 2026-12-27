package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.Budgets
import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.model.SpendFault

class SpendingContract : Contract("Budget" to Budget.serializer(), "BudgetsListResult" to Budgets.serializer(), "SpendFault" to SpendFault.serializer(), "CostSummaryRow" to CostRow.serializer())
