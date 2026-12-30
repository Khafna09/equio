import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ArrowRight, CalendarDays, CheckCircle2, ChevronDown, CircleAlert, Plus, RotateCcw, Trash2, Wallet } from 'lucide-react';
import { format, parseISO } from 'date-fns';
import { enUS, es } from 'date-fns/locale';
import { useAuth } from '../../contexts/authContextValue';
import { useProfile } from '../../hooks/useProfile';
import { useDashboard } from '../../hooks/useDashboard';
import { useBudgets } from '../../hooks/useBudgets';
import { useI18n } from '../../i18n/i18nContextValue';
import { formatCurrency } from '../../utils/formatCurrency';
import { Button } from '../../components/ui/Button';
import { NewMovementModal } from '../movements/NewMovementModal';
import { activeOn, budgetLimit, cents, dayKey, evaluate, money, nextDate, shift } from './affordability';
import type { Commitment } from './affordability';

const field = 'h-11 w-full min-w-0 rounded-lg border border-border bg-card px-3 text-sm text-foreground focus-visible:outline-2 focus-visible:outline-primary';
const label = 'grid min-w-0 gap-2 text-sm font-medium';
type Entry = Omit<Commitment, 'amount'> & { id: number; amount: string };

export function AffordabilityPage() {
  const { user } = useAuth();
  const { profile, error } = useProfile();
  const { t } = useI18n();
  const [params] = useSearchParams();
  if (!profile || error) return <p role="status">{error ?? t('common.loading')}</p>;
  return <Calculator key={user?.id + ':' + profile.currency + ':' + params.get('budget')}
    currency={profile.currency} requested={params.get('budget')} />;
}

function Calculator({ currency, requested }: { currency: string; requested: string | null }) {
  const { t, language } = useI18n();
  const copy = (key: string, args?: Record<string, string>) => t('affordability.' + key, args);
  const month = useDashboard('MONTH');
  const { budgets, error, isLoading } = useBudgets();
  const today = dayKey(new Date());
  const [source, setSource] = useState<string | null>(requested);
  const [price, setPrice] = useState('');
  const [cash, setCash] = useState('');
  const [reserve, setReserve] = useState('');
  const [purchase, setPurchase] = useState('');
  const [horizon, setHorizon] = useState('');
  const [entries, setEntries] = useState<Entry[]>([]);
  const [checkCash, setCheckCash] = useState(false);
  const [expanded, setExpanded] = useState(false);
  const [record, setRecord] = useState(false);
  const [sequence, setSequence] = useState(0);
  const date = purchase || today;
  const last = shift(today, 90);
  const end = horizon || [shift(today, 30), date].sort()[1];
  const display = (value: number) => formatCurrency(value / 100, currency);
  const short = (day: string) => format(parseISO(day), 'd MMM', { locale: language === 'es' ? es : enUS });
  const active = budgets.filter(b => activeOn(b, today));
  const chosen = source ?? (active.length ? String(active.find(b => b.scope === 'GLOBAL')?.id ?? active[0].id) : 'month');
  const selected = active.find(b => String(b.id) === chosen);
  const usesCash = chosen === 'cash' || checkCash;
  const usesBudget = chosen !== 'cash' && chosen !== 'month';
  const budget = selected && !error ? budgetLimit(selected, active, date) : null;
  const monthBalance = !month.error && month.data && date >= month.data.startDate && date <= month.data.endDate
    ? cents(month.data.balance) : null;
  const balance = usesBudget ? budget?.amount ?? null : chosen === 'month' ? monthBalance : null;
  const cost = price ? money(price) : 0;
  const available = money(cash, true);
  const protectedAmount = reserve ? money(reserve, true) : 0;
  const invalidDates = date < today || date > last || end < date || end > last;
  const incomplete = entries.some(e => money(e.amount) === null || (e.date && (e.date < today || e.date > last)));
  const scenario = usesCash && available !== null && protectedAmount !== null && !incomplete && !invalidDates && cost !== null
    ? { today, date, end, cash: available, reserve: protectedAmount, cost,
      events: entries.map(e => ({ ...e, amount: money(e.amount)! })) } : null;
  const base = scenario ? evaluate(scenario, false) : null;
  const projected = scenario ? evaluate(scenario, true) : null;
  const conditional = !!base && !!projected && base.minimum < 0 && projected.minimum >= 0;
  const limit = chosen === 'cash' ? base?.limit ?? null
    : balance === null ? null : Math.min(balance, base?.limit ?? Infinity);
  const remaining = limit !== null && cost !== null ? limit - cost : null;
  const issue = cost === null ? t('common.invalidAmount') : invalidDates ? copy('invalidDate')
    : usesBudget && (error || isLoading) ? error || t('common.loading')
    : chosen === 'month' && (month.error || month.isLoading) ? month.error || t('common.loading')
    : chosen !== 'cash' && balance === null ? copy('noPeriod')
    : usesCash && (available === null || protectedAmount === null) ? copy('cashRequired')
    : usesCash && incomplete ? copy('incomplete') : null;
  const blocked = !!base?.baselineShort && !conditional;
  const shortfall = !!base && base.minimum < 0 && !conditional;
  const overBudget = balance !== null && cost !== null && balance < cost;
  const outcome = blocked ? 'alreadyShort' : overBudget ? 'over' : conditional ? 'conditional'
    : shortfall ? 'short' : !cost ? 'limit' : remaining === 0 ? 'exact' : 'fits';
  const caution = blocked || overBudget || conditional || shortfall;
  const minimum = projected && conditional ? projected : base;
  const reason = minimum?.trace.find(row => row.day === minimum.critical
    && row.withPurchase - (protectedAmount ?? 0) === minimum.minimum)?.label;
  const cashAfter = base?.trace.find(row => !row.label)?.withPurchase;
  const resultAmount = (blocked || (shortfall && !overBudget)) && base ? base.minimum
    : conditional && projected && !overBudget
      ? Math.min(projected.minimum, balance === null ? Infinity : balance - (cost ?? 0))
      : remaining ?? 0;
  const later = scenario && shortfall && !overBudget && cost
    ? nextDate(scenario, true) : null;
  const possibleDate = later && (chosen === 'cash' || (selected && budgetLimit(selected, active, later))
    || (chosen === 'month' && later <= (month.data?.endDate ?? ''))) ? later : null;
  const budgetName = selected?.categoryName ?? selected?.name;
  const title = chosen === 'cash' ? copy('cash') : chosen === 'month' ? copy('month') : budgetName;
  const sourceEnd = chosen === 'month' ? month.data?.endDate : selected?.endDate;
  const changeSource = (value: string) => {
    setSource(value);
    setCheckCash(false);
    setExpanded(false);
  };
  function update(id: number, change: Partial<Entry>) {
    setEntries(prev => prev.map(e => e.id === id ? { ...e, ...change } : e));
  }
  function add(kind: Entry['kind']) {
    setSequence(sequence + 1);
    setEntries([...entries, { id: sequence, amount: '', kind, date: '' }]);
  }
  function reset() {
    setPrice(''); setCash(''); setReserve(''); setPurchase(''); setHorizon('');
    setEntries([]); setSource(null); setExpanded(false); setCheckCash(false);
  }
  const amountField = (value: string, set: (value: string) => void, allowZero = false) =>
    <input className={field + ' tabular-nums'} inputMode="decimal" placeholder="0.00" value={value}
      aria-invalid={!!value && money(value, allowZero) === null} onChange={e => set(e.target.value)} />;
  const dateField = (value: string, set: (value: string) => void, min = today) =>
    <input type="date" className={field} value={value} min={min} max={last} onChange={e => set(e.target.value)} />;

  return <div className="mx-auto max-w-5xl pb-12 pt-3 sm:pt-7">
    <header className="mb-6 flex items-center justify-between gap-2">
      <h1 className="text-xl font-bold sm:text-3xl">{copy('title')}</h1>
      <Button variant="ghost" size="icon" title={copy('reset')} aria-label={copy('reset')} onClick={reset}><RotateCcw /></Button>
    </header>
    <div className="grid items-start gap-x-10 gap-y-6 xl:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
      <section className="grid min-w-0 gap-5">
        <label className={label}>{copy('source')}
          <select className={field} value={chosen} onChange={e => changeSource(e.target.value)}>
            {active.length > 0 && <optgroup label={copy('budgets')}>
              {active.map(b => <option value={b.id} key={b.id}>{b.categoryName ?? b.name} · {display(cents(b.remainingAmount))}</option>)}
            </optgroup>}
            {usesBudget && !selected && <option value={chosen}>{copy('noPeriod')}</option>}
            <option value="month">{copy('month')}</option>
            <option value="cash">{copy('cash')}</option>
          </select>
        </label>
        <div className="grid gap-4 sm:grid-cols-2">
          <label className={label}>{copy('price')} · {currency}
            <input className={field + ' text-lg font-semibold tabular-nums'} inputMode="decimal" placeholder="0.00"
              value={price} aria-invalid={cost === null} onChange={e => setPrice(e.target.value)} />
          </label>
          <label className={label}>{date === today ? copy('today') : copy('date')}
            {dateField(date, value => {setPurchase(value); if (value > end) setHorizon(value);})}
          </label>
        </div>
        {usesCash && <label className={label}>{copy('todayCash')} · {currency}
          {amountField(cash, setCash, true)}
        </label>}
      </section>

      <section className="min-w-0 border-t border-border pt-5 xl:row-span-2 xl:border-l xl:border-t-0 xl:pl-9 xl:pt-0">
        <div role="status" aria-live="polite" className="space-y-3">
          <div className="flex items-center justify-between gap-2 text-sm text-muted-foreground">
            <span className="break-words">{title}</span>
            {sourceEnd && <span className="shrink-0">{copy('until', { date: short(sourceEnd) })}</span>}
          </div>
          {issue ? <p className="text-sm">{issue}</p> : <>
            <h2 className={'flex items-center gap-2 font-semibold ' + (caution ? 'text-amber-800 dark:text-amber-300' : 'text-emerald-700 dark:text-emerald-400')}>
              {caution ? <CircleAlert className="size-5 shrink-0" /> : <CheckCircle2 className="size-5 shrink-0" />}
              {copy(outcome)}
            </h2>
            <p className="break-words text-3xl font-bold tabular-nums sm:text-4xl">
              {display(Math.abs(resultAmount))}
            </p>
            <p className="text-sm text-muted-foreground">{copy(blocked || (shortfall && !overBudget) ? 'missing'
              : overBudget ? 'excess' : cost ? 'left' : 'available')}</p>
            {!!cost && limit !== null && !blocked && <p className="text-sm font-medium">
              {copy('maxToday', {amount: display(Math.max(0, limit))})}
            </p>}
            {balance !== null && <>
              {!!cost && <>
                <div className="flex h-2 overflow-hidden rounded-full bg-neutral-200 dark:bg-neutral-700">
                  <span className={overBudget ? 'bg-amber-500' : 'bg-primary-500'} style={{ width: (balance > 0 ? Math.min(100, cost / balance * 100) : 100) + '%' }} />
                </div>
                <div className="flex flex-wrap justify-between gap-2 text-sm">
                  <span>{copy('before')} <strong>{display(balance)}</strong></span>
                  <span>{copy('after')} <strong>{display(balance - cost)}</strong></span>
                </div>
              </>}
              {budget && budget.binding !== budgetName && <p className="text-sm">{copy('parent', { name: budget.binding })}</p>}
              {!usesCash && <p className="text-sm text-muted-foreground">{copy('notCash')}</p>}
            </>}
            {minimum && <div className="border-t border-border pt-3 text-sm space-y-2">
              {cashAfter !== undefined && !!cost && <p>{copy('cashOnly', {amount: display(cashAfter)})}</p>}
              {(entries.length > 0 || !!protectedAmount) && <p>{copy('critical', { date: short(minimum.critical), amount: display(minimum.minimum) })}
                {reason && <span className="break-words"> · {reason === 'payment' || reason === 'income' ? copy(reason) : reason}</span>}</p>}
              {base?.firstShort && (conditional || base.firstShort !== minimum.critical) && <p>{copy('first', { date: short(base.firstShort) })}</p>}
              {projected && base && projected.minimum !== base.minimum && <p>{copy('projected', { amount: display(projected.minimum) })}</p>}
              <p className="text-muted-foreground">{copy('coverage', { date: short(end) })}</p>
            </div>}
          </>}
        </div>
        <div className="mt-5 flex flex-wrap gap-2">
          {!issue && cost !== null && limit !== null && limit > 0 && cost > limit && !blocked &&
            <Button onClick={() => setPrice(String(limit / 100))}>{copy('adjust', { amount: display(limit) })}</Button>}
          {possibleDate && <Button variant="outline" onClick={() => setPurchase(possibleDate)}>
            <CalendarDays />{copy('wait', { date: short(possibleDate) })}</Button>}
          {usesBudget && <Link className="inline-flex items-center gap-1 px-1 py-2 text-sm font-medium text-primary" to="/budgets">
            {copy('review')} <ArrowRight className="size-4" /></Link>}
          {!issue && !!cost && date === today && <Button variant="outline" onClick={() => setRecord(true)}>{copy('register')}</Button>}
        </div>
        {!issue && minimum && <details className="mt-4 border-t border-border pt-3">
          <summary className="cursor-pointer text-sm font-medium">{copy('detail')}</summary>
          <div className="mt-3 overflow-x-auto">
            <table className="w-full text-left text-xs tabular-nums">
              <thead><tr><th>{copy('date')}</th><th>{copy('without')}</th><th>{copy('with')}</th></tr></thead>
              <tbody>{minimum.trace.map((row, index) => <tr key={index} className="border-b border-border">
                <td className="py-3">{short(row.day)}<br />{row.label === 'income' || row.label === 'payment' ? copy(row.label) : row.label || copy('price')}</td>
                <td>{display(row.without)}</td><td>{display(row.withPurchase)}</td>
              </tr>)}</tbody>
            </table>
          </div>
        </details>}
      </section>

      <section className="border-t border-border pt-4">
        {!usesCash && <Button variant="outline" onClick={() => setCheckCash(true)}><Wallet />{copy('checkCash')}</Button>}
        {usesCash && <>
          <button type="button" className="flex w-full items-center justify-between gap-2 py-2 text-left text-sm font-semibold"
            aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
            {copy('plan')} {entries.length > 0 && '(' + entries.length + ')'}
            <ChevronDown className={'size-4 shrink-0 ' + (expanded ? 'rotate-180' : '')} />
          </button>
          {expanded && <div className="mt-3 grid gap-4">
            <div className="grid gap-3 sm:grid-cols-2">
              <label className={label}>{copy('reserve')}{amountField(reserve, setReserve, true)}</label>
              <label className={label}>{copy('end')}{dateField(end, setHorizon, date)}</label>
            </div>
            {entries.map(entry => <fieldset key={entry.id} className="grid gap-3 border-t border-border pt-3">
              <div className="flex items-center justify-between">
                <strong className="text-sm">{copy(entry.kind)}</strong>
                <Button size="icon" variant="ghost" title={t('common.delete')} aria-label={t('common.delete')}
                  onClick={() => setEntries(entries.filter(e => e.id !== entry.id))}><Trash2 /></Button>
              </div>
              <div className="grid gap-3 sm:grid-cols-2">
                <label className={label}>{copy('amount')}{amountField(entry.amount, amount => update(entry.id, { amount }))}</label>
                <label className={label}>{copy('date')}{dateField(entry.date, date => update(entry.id, { date }))}</label>
              </div>
              <input className={field} placeholder={copy('note')} aria-label={copy('note')} maxLength={60}
                value={entry.label ?? ''} onChange={e => update(entry.id, {label: e.target.value})} />
              {!entry.date && <p className="text-xs text-muted-foreground">{copy(entry.kind === 'income' ? 'noIncomeDate' : 'noPaymentDate')}</p>}
              {entry.kind === 'income' && <div className="grid gap-2 text-sm">
                <label className="flex gap-2"><input type="checkbox" checked={!!entry.uncertain}
                  onChange={e => update(entry.id, {uncertain: e.target.checked})} />{copy('uncertain')}</label>
                <label className="flex gap-2"><input type="checkbox" checked={!!entry.before} disabled={entry.uncertain}
                  onChange={e => update(entry.id, {before: e.target.checked})} />{copy('beforePayments')}</label>
              </div>}
              {entry.date > end && <button className="text-left text-sm text-primary underline" onClick={() => setHorizon(entry.date)}>
                {copy('extend', { date: short(entry.date) })}</button>}
            </fieldset>)}
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" onClick={() => add('payment')}><Plus />{copy('payment')}</Button>
              <Button variant="outline" onClick={() => add('income')}><Plus />{copy('income')}</Button>
            </div>
          </div>}
          {checkCash && <Button variant="link" onClick={() => setCheckCash(false)}>{copy('onlySource')}</Button>}
        </>}
      </section>
    </div>
    {record && cost && <NewMovementModal isOpen onClose={() => setRecord(false)} onCreated={reset}
      initialExpense={{ amount: cost / 100, categoryId: selected?.categoryId }} />}
  </div>;
}
