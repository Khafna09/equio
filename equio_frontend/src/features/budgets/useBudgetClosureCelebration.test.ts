import { describe, expect, it } from 'vitest';
import type { BudgetResponse } from '../../types/budget.types';
import { detectUnseenClosedBudget } from './useBudgetClosureCelebration';

function makeClosedBudget(id: number, endDate: string): BudgetResponse {
  return {
    id,
    name: `Budget ${id}`,
    totalAmount: 1000,
    spentAmount: 400,
    remainingAmount: 500,
    progressPercentage: 44,
    isFixed: true,
    startDate: '2026-10-01',
    endDate,
    categoryId: null,
    categoryName: null,
    categoryColor: null,
    categoryIcon: null,
    parentBudgetId: null,
    scope: 'GLOBAL',
    status: 'CLOSED',
    savingsType: 'PERCENTAGE',
    savingsValue: 10,
    assignableAmount: 900,
    allocatedAmount: 0,
    unallocatedAmount: 900,
    canLink: false,
    canDetach: false,
    canClose: false,
    isOverBudget: false,
    createdAt: `${endDate}T00:00:00`,
  };
}

describe('detectUnseenClosedBudget', () => {
  const now = Date.parse('2026-11-23T12:00:00Z');

  it('shows celebration once on first visit when latest closed cycle is recent', () => {
    const oldBudget = makeClosedBudget(1, '2026-08-31');
    const recentBudget = makeClosedBudget(2, '2026-11-20');

    const first = detectUnseenClosedBudget([oldBudget, recentBudget], null, now);
    expect(first.candidate?.id).toBe(2);
    expect(first.nextSeenIds).toEqual([2, 1]);

    const second = detectUnseenClosedBudget([oldBudget, recentBudget], first.nextSeenIds, now);
    expect(second.candidate).toBeNull();
  });

  it('triggers again once when a newly renewed cycle closes with a new budget id', () => {
    const cycle1 = makeClosedBudget(10, '2026-10-31');
    const cycle2 = makeClosedBudget(11, '2026-11-22');

    const result = detectUnseenClosedBudget([cycle1, cycle2], [10], now);
    expect(result.candidate?.id).toBe(11);
    expect(result.nextSeenIds).toEqual([10, 11]);
  });

  it('does not trigger on first visit when all closed cycles are older than 14 days', () => {
    const oldBudget = makeClosedBudget(5, '2026-09-30');

    const result = detectUnseenClosedBudget([oldBudget], null, now);
    expect(result.candidate).toBeNull();
    expect(result.nextSeenIds).toEqual([5]);
  });
});
