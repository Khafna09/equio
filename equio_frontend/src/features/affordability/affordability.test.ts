import { describe, expect, it } from 'vitest';
import type { BudgetResponse } from '../../types/budget.types';
import { budgetLimit, evaluate, money, nextDate, shift, type Scenario } from './affordability';

const input: Scenario = {
  today: '2027-01-02', date: '2027-01-02', end: '2027-01-31',
  cash: 62000, reserve: 10000, cost: 12000,
  events: [
    { kind: 'payment', date: '2027-01-05', amount: 35000 },
    { kind: 'payment', date: '2027-01-06', amount: 8000 },
    { kind: 'income', date: '2027-01-08', amount: 50000 },
  ],
};

describe('affordability', () => {
  it('accepts local decimals without silently rounding or treating an empty field as zero', () => {
    expect(money('17,01')).toBe(1701);
    expect(money('0', true)).toBe(0);
    for (const bad of ['', '0', '-1', '1.001', '1,0.5', '1e3']) expect(money(bad)).toBeNull();
  });

  it('protects the lowest margin, not the final balance', () => {
    const result = evaluate(input, true);
    expect(result).toMatchObject({ limit: 9000, minimum: -3000, firstShort: '2027-01-06', critical: '2027-01-06' });
    expect(result.trace.at(-1)?.withPurchase).toBe(57000);
    expect(evaluate({ ...input, cost: 9000 }, false).minimum).toBe(0);
    expect(evaluate({ ...input, cost: 9001 }, false).minimum).toBe(-1);
    expect(nextDate(input, true)).toBe('2027-01-09');
    expect(nextDate(input, false)).toBeNull();
  });

  it('only counts same-day income first when explicitly confirmed', () => {
    const events = input.events.map(e => ({ ...e, before: true }));
    expect(nextDate({ ...input, events }, true)).toBe('2027-01-08');
    expect(nextDate({ ...input, events: events.map(e => ({ ...e, uncertain: true })) }, true)).toBeNull();
  });

  it('reserves undated payments once and ignores undated income and events past the horizon', () => {
    const events: Scenario['events'] = [
      { kind: 'payment', amount: 1000, date: '' }, { kind: 'income', amount: 20000, date: '' },
      { kind: 'payment', amount: 90000, date: '2027-02-01' },
    ];
    expect(evaluate({ ...input, events }, true).limit).toBe(51000);
  });

  it('cannot solve a preexisting deficit by moving the proposed purchase', () => {
    const scenario = { ...input, cash: 48000, date: '2027-01-09' };
    expect(evaluate(scenario, true)).toMatchObject({ baselineShort: '2027-01-06', limit: 0 });
    expect(nextDate(scenario, true)).toBeNull();
  });

  it('checks the parent, savings-adjusted limit and validity dates', () => {
    const parent = { id: 1, name: 'General', status: 'ACTIVE', totalAmount: 500, assignableAmount: 400,
      spentAmount: 350, parentBudgetId: null, endDate: '2027-01-31' } as BudgetResponse;
    const child = { ...parent, id: 2, categoryName: 'Ocio', totalAmount: 200, assignableAmount: null,
      spentAmount: 130, parentBudgetId: 1 };
    expect(budgetLimit(child, [parent, child], input.date)).toEqual({ amount: 5000, binding: 'General' });
    expect(budgetLimit(child, [child], input.date)).toBeNull();
    expect(budgetLimit(child, [parent, child], '2027-02-01')).toBeNull();
    expect(budgetLimit({ ...parent, spentAmount: 410 }, [], input.date)?.amount).toBe(-1000);
    expect(shift('2028-02-28', 1)).toBe('2028-02-29');
  });
});
