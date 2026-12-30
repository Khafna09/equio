import { addDays, format, parseISO } from 'date-fns';
import type { BudgetResponse } from '../../types/budget.types';
import { parsePositiveMoney } from '../../utils/moneyInput';

export const dayKey = (date: Date) => format(date, 'yyyy-MM-dd');
export const shift = (date: string, days: number) => dayKey(addDays(parseISO(date), days));
export const cents = (value: number) => Math.round(value * 100);

export function money(text: string, zero = false) {
  const normalized = text.trim().replace(',', '.');
  if (zero && /^0(?:\.0{1,2})?$/.test(normalized)) return 0;
  const number = parsePositiveMoney(normalized);
  return number === null ? null : cents(number);
}

export function activeOn(budget: BudgetResponse, day: string) {
  return budget.status === 'ACTIVE' && (!budget.startDate || day >= budget.startDate)
    && (!budget.endDate || day <= budget.endDate);
}

export function budgetLimit(budget: BudgetResponse, budgets: BudgetResponse[], date: string) {
  if (!activeOn(budget, date)) return null;
  // remainingAmount is clamped to zero by the API, so recover existing overruns.
  const remaining = (item: BudgetResponse) =>
    cents(item.assignableAmount ?? item.totalAmount) - cents(item.spentAmount);
  const parent = budgets.find(b => b.id === budget.parentBudgetId);
  if (budget.parentBudgetId !== null && (!parent || !activeOn(parent, date))) return null;
  const own = remaining(budget);
  return parent && remaining(parent) < own
    ? { amount: remaining(parent), binding: parent.name }
    : { amount: own, binding: budget.categoryName ?? budget.name };
}

export interface Commitment {
  kind: 'payment' | 'income';
  amount: number;
  date: string;
  before?: boolean;
  uncertain?: boolean;
  label?: string;
}

export interface Scenario {
  today: string;
  date: string;
  end: string;
  cash: number;
  reserve: number;
  cost: number;
  events: Commitment[];
}

export function evaluate({ today, date, end, cash, reserve, cost, events }: Scenario, includeIncome: boolean) {
  const flows = events
    .filter(e => e.kind === 'payment' || (includeIncome && e.date && !e.uncertain))
    .map(e => ({ ...e, date: e.date || today }))
    .filter(e => e.date >= today && e.date <= end)
    .sort((a, b) => a.date.localeCompare(b.date) || order(a) - order(b));
  let balance = cash;
  let minimum = cash - reserve;
  let critical = today;
  let firstShort = minimum < 0 ? today : null;
  let baselineShort = firstShort;
  let limit = Infinity;
  let paid = false;
  const trace: { day: string; label?: string; without: number; withPurchase: number }[] = [];
  function record(day: string, label?: string) {
    const margin = balance - reserve - (paid ? cost : 0);
    if (margin < minimum) { minimum = margin; critical = day; }
    if (margin < 0) firstShort ??= day;
    if (balance < reserve) baselineShort ??= day;
    if (paid) limit = Math.min(limit, balance - reserve);
    trace.push({ day, label, without: balance, withPurchase: balance - (paid ? cost : 0) });
  }
  function purchase() {
    paid = true;
    record(date);
  }
  for (const flow of flows) {
    if (!paid && (flow.date > date || (flow.date === date && order(flow) > 1))) purchase();
    balance += flow.kind === 'payment' ? -flow.amount : flow.amount;
    record(flow.date, flow.label || flow.kind);
  }
  if (!paid) purchase();
  return { minimum, critical, firstShort, baselineShort, limit: baselineShort ? 0 : limit, trace };
}

function order(event: Commitment) {
  return event.kind === 'payment' ? 1 : event.before ? 0 : 2;
}

export function nextDate(input: Scenario, includeIncome: boolean) {
  for (let date = shift(input.date, 1); date <= input.end; date = shift(date, 1)) {
    if (evaluate({ ...input, date }, includeIncome).minimum >= 0) return date;
  }
  return null;
}
