package com.equio.backend.shared.events;

public record BudgetClosureReversalRequestedEvent(Long userId, Long budgetId) {
}
