package com.equio.backend.savings.services;

import com.equio.backend.savings.entities.enums.SavingsPoolTransactionType;
import com.equio.backend.savings.repositories.SavingsPoolTransactionRepository;
import com.equio.backend.shared.events.BudgetLinkRemovalRequestedEvent;
import com.equio.backend.shared.exceptions.BusinessConflictException;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
public class SavingsPoolBudgetRemovalGuard {
    private final SavingsPoolTransactionRepository transactions;
    private final SavingsPoolService savingsPoolService;

    public SavingsPoolBudgetRemovalGuard(SavingsPoolTransactionRepository transactions,
                                         SavingsPoolService savingsPoolService) {
        this.transactions = transactions;
        this.savingsPoolService = savingsPoolService;
    }

    @EventListener
    public void validate(BudgetLinkRemovalRequestedEvent event) {
        if (transactions.existsByUserIdAndTypeAndBudgetId(
                event.userId(), SavingsPoolTransactionType.TRANSFER_TO_BUDGET, event.budgetId())) {
            throw new BusinessConflictException("BUDGET_HAS_POOL_TRANSACTIONS",
                    "A budget with savings pool transactions must be retained for financial traceability.");
        }
        if (transactions.existsByUserIdAndTypeAndBudgetIdAndReversedAtIsNull(
                event.userId(), SavingsPoolTransactionType.BUDGET_CLOSURE_DEPOSIT, event.budgetId())) {
            savingsPoolService.reverseBudgetClosure(event.userId(), event.budgetId());
        }
    }
}
