import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { ChevronLeft, ChevronRight, Inbox } from 'lucide-react';
import apiClient from '../../api/apiClient';
import { invalidateDomains, privateQueryKey } from '../../api/queryCache';
import { useAuth } from '../../contexts/authContextValue';
import { useCategories } from '../../hooks/useCategories';
import { useI18n } from '../../i18n/i18nContextValue';
import { getApiErrorMessage } from '../../utils/apiError';

const PAGE_SIZE = 50;
const ns = 'history.emailDrafts.';
const input = 'w-full rounded-md border border-neutral-300 bg-transparent px-2 py-1.5 dark:border-neutral-700';
const button = 'inline-flex items-center gap-1 rounded-md border border-neutral-300 px-2 py-1.5 disabled:opacity-50 dark:border-neutral-700';
const primary = 'rounded-md bg-violet-700 px-3 py-1.5 text-white disabled:opacity-50';

type Draft = {
  id: string; amount: number | null; currency: string | null; occurredAt: string | null;
  description: string | null; operationDate: string | null; categoryId: number | null; version: number;
  status: string; reviewReason: string | null; originalAmount: number | null;
  originalCurrency: string | null; exchangeRate: number | null; originalTimeOffset: string | null;
  dollarAmountHint?: number | null;
};
type Match = { id: number; amount: number; description: string | null; date: string };
type RelatedDraft = { id: string; description: string; occurredAt: string | null };
type TentativeDraft = RelatedDraft & { amount: number | null; currency: string | null; dollarAmountHint: number | null };
type Detail = { draft: Draft; profileCurrency: string; matches: Match[]; relatedDrafts?: RelatedDraft[];
  tentativeRelatedDraft?: TentativeDraft | null };

function DraftEditor({ detail, onClose, onChange }: {
  detail: Detail; onClose: () => void; onChange: (movementId?: number) => Promise<void>;
}) {
  const { t } = useI18n();
  const { categories } = useCategories();
  const { draft, profileCurrency } = detail;
  const tentative = detail.tentativeRelatedDraft;
  const [description, setDescription] = useState(draft.description ?? '');
  const [amount, setAmount] = useState(draft.amount?.toFixed(2) ?? '');
  const [currency, setCurrency] = useState(draft.currency ?? '');
  const [day, setDay] = useState(draft.operationDate ?? '');
  const [time, setTime] = useState(draft.occurredAt?.split('T')[1]?.slice(0, 8) ?? '');
  const [category, setCategory] = useState(draft.categoryId?.toString() ?? '');
  const [confirmedExpense, setConfirmedExpense] = useState(false);
  const [different, setDifferent] = useState(false);
  const [matches, setMatches] = useState(detail.matches);
  const [canLink, setCanLink] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const adjustment = draft.reviewReason === 'REFUND' || draft.reviewReason === 'CARD_PAYMENT';
  const complete = currency === profileCurrency && /^\d{1,10}(?:\.\d{1,2})?$/.test(amount)
    && Number(amount) > 0 && !!day && !!time;

  function resetMatches() {
    setDifferent(false);
    setMatches([]);
    setCanLink(false);
  }

  async function act(action: 'approve' | 'save' | 'discard' | 'link', movementId?: number) {
    const route = '/expense-drafts/' + draft.id;
    setBusy(true);
    setError('');
    try {
      const payload = { amount: amount || null, currency: currency || null, description: description.trim() || null,
        date: day && time ? day + 'T' + time : null, operationDate: day || null,
        categoryId: category ? Number(category) : null, version: draft.version };
      if (action === 'approve') {
        const result = await apiClient.get<Detail>(route, { params: { amount, day } });
        const next = result.data.matches;
        if (next.length && (!different || next.some((m) => !matches.some((old) => old.id === m.id)))) {
          setMatches(next);
          setDifferent(false);
          return;
        }
        const approved = await apiClient.post<{ movementId: number }>(route + '/approve',
          { ...payload, confirmedExpense, reviewedMatchIds: different ? next.map(m => m.id) : [] });
        await onChange(approved.data.movementId);
      } else {
        if (action === 'save') await apiClient.put(route, payload);
        else if (action === 'link') await apiClient.post(route + '/link', { version: draft.version, movementId });
        else await apiClient.post(route + '/discard', undefined, { params: { version: draft.version } });
        await onChange();
      }
    } catch (err) {
      setError(getApiErrorMessage(err, t(ns + 'error'), t));
    } finally {
      setBusy(false);
    }
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (adjustment) return;
    void act('approve');
  }

  return <form onSubmit={submit} className="space-y-3 border-y border-neutral-200 py-3 dark:border-neutral-700">
    {draft.reviewReason && <p role="status">{t(ns + draft.reviewReason)}</p>}
    {!!detail.relatedDrafts?.length && <aside role="status" className="space-y-1 rounded-md border border-amber-400 p-3">
      <strong>{t(ns + 'relatedTitle')}</strong>
      <p>{t(ns + 'relatedHint')}</p>
      <ul>{detail.relatedDrafts.map(other => <li key={other.id} className="break-words">
        {other.description} · {draft.currency} {draft.amount?.toFixed(2)} · {other.occurredAt?.replace('T', ' ') ?? draft.operationDate}
      </li>)}</ul>
    </aside>}
    {tentative && <aside role="status" className="space-y-1 rounded-md border border-amber-400 p-3">
      <strong>{t(ns + 'relatedTitle')}</strong>
      <p>{t(ns + 'tentativeRelatedHint')}</p>
      <p className="break-words">{tentative.description} · {tentative.dollarAmountHint != null
        ? t(ns + 'unconfirmedDollar', { amount: tentative.dollarAmountHint.toFixed(2) })
        : `${tentative.currency ?? ''} ${tentative.amount?.toFixed(2) ?? ''}`}
        {' · '}{tentative.occurredAt?.replace('T', ' ') ?? draft.operationDate}</p>
    </aside>}
    {draft.dollarAmountHint != null && <p>{t(ns + 'unconfirmedDollar', { amount: draft.dollarAmountHint.toFixed(2) })}</p>}
    {draft.originalTimeOffset && <p>{t(ns + 'timeOffset', { offset: draft.originalTimeOffset })}</p>}
    {draft.originalAmount !== null && <p>{t(ns + 'original', { amount: draft.originalAmount, currency: draft.originalCurrency ?? '' })}
      {draft.exchangeRate !== null && <span> · {t(ns + 'rate', { rate: draft.exchangeRate })}</span>}</p>}
    <fieldset disabled={busy} className="grid min-w-0 gap-2 sm:grid-cols-2">
      <label className="grid gap-1 sm:col-span-2">{t(ns + 'name')}
        <input className={input} maxLength={150} value={description} onChange={e => setDescription(e.target.value)} />
      </label>
      <label className="grid gap-1">{t(ns + 'amount')}
        <input className={input} inputMode="decimal" pattern="[0-9]{1,10}([.,][0-9]{1,2})?"
          value={amount} onChange={e => { setAmount(e.target.value.replace(',', '.')); resetMatches(); }} />
      </label>
      <label className="grid gap-1">{t(ns + 'currency')}
        <select className={input} value={currency} onChange={e => {
          if (currency) setAmount('');
          setCurrency(e.target.value);
          resetMatches();
        }}>
          <option value="">{t(ns + 'chooseCurrency')}</option>
          {Array.from(new Set([profileCurrency, draft.currency].filter(Boolean))).map(code => <option key={code} value={code ?? ''}>{code}</option>)}
        </select>
      </label>
      <label className="grid gap-1">{t(ns + 'date')}
        <input className={input} type="date" value={day} onChange={e => { setDay(e.target.value); resetMatches(); }} />
      </label>
      <label className="grid gap-1">{t(ns + 'time')}
        <input className={input} type="time" step="1" value={time} onChange={e => setTime(e.target.value)} />
      </label>
      <label className="grid gap-1 sm:col-span-2">{t(ns + 'category')}
        <select className={input} value={category} onChange={e => setCategory(e.target.value)}>
          <option value="">{t(ns + 'noCategory')}</option>
          {categories.map(({ id, name }) => <option key={id} value={id}>{name}</option>)}
        </select>
      </label>
      {draft.reviewReason && !adjustment && <label className="flex items-center gap-2 sm:col-span-2">
        <input type="checkbox" checked={confirmedExpense} onChange={e => setConfirmedExpense(e.target.checked)} />
        {t(ns + 'confirm')}
      </label>}
    </fieldset>
    {currency && currency !== profileCurrency && <p role="status">{t(ns + 'currencyMismatch', { currency: profileCurrency })}</p>}
    {!adjustment && matches.length > 0 && <div className="space-y-2 border-t border-neutral-200 pt-2 dark:border-neutral-700">
      <h3 className="font-medium">{t(ns + 'matches')}</h3>
      <ul className="space-y-1">
        {matches.map(match => <li key={match.id} className="flex flex-wrap items-center gap-2">
          <span className="min-w-0 break-words">{match.description ?? t(ns + 'expense')} · {match.amount.toFixed(2)} · {match.date.replace('T', ' ')}</span>
          {canLink && <button className={button} type="button" disabled={busy} onClick={() => void act('link', match.id)}>{t(ns + 'same')}</button>}
        </li>)}
      </ul>
      <label className="flex items-center gap-2">
        <input type="checkbox" checked={different} disabled={busy} onChange={e => setDifferent(e.target.checked)} />{t(ns + 'different')}
      </label>
    </div>}
    {error && <p role="alert">{error}</p>}
    <div className="flex flex-wrap gap-2">
      {!adjustment && <button className={primary} type="submit"
        disabled={busy || !complete || (Boolean(draft.reviewReason) && !confirmedExpense) || (!!matches.length && !different)}>
        {t(ns + 'approve')}
      </button>}
      <button className={button} type="button" disabled={busy} onClick={() => void act('save')}>{t(ns + 'save')}</button>
      <button className={button} type="button" disabled={busy} onClick={() => void act('discard')}>{t(ns + 'discard')}</button>
      <button className={button} type="button" disabled={busy} onClick={onClose}>{t(ns + 'cancel')}</button>
    </div>
  </form>;
}

export function EmailDraftsPanel() {
  const { t } = useI18n();
  const { user } = useAuth();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<string | null>(null);
  const [notice, setNotice] = useState('');
  const key = privateQueryKey(user?.id, ['expense-drafts']);
  const query = useQuery({
    queryKey: [...key, page],
    enabled: open && Boolean(user),
    refetchInterval: open && !selected ? 15000 : false,
    queryFn: async ({ signal }) => {
      const [drafts, review] = await Promise.all([
        apiClient.get<Draft[]>('/expense-drafts', { signal, params: { page } }),
        apiClient.get<{ count: number }>('/expense-drafts/review-count', { signal }),
      ]);
      return { drafts: drafts.data, review: review.data.count };
    },
  });
  const detail = useQuery({
    queryKey: [...key, 'detail', selected], enabled: Boolean(user && open && selected),
    queryFn: async ({ signal }) => (await apiClient.get<Detail>('/expense-drafts/' + selected, { signal })).data,
  });

  async function onChange(movementId?: number) {
    setSelected(null);
    setNotice(movementId ? t(ns + 'registered') : t(ns + 'updated'));
    await client.invalidateQueries({ queryKey: key });
    if (movementId) {
      await client.invalidateQueries({ queryKey: privateQueryKey(user?.id, ['email-provenance']) });
      await invalidateDomains(client, ['movements', 'dashboard', 'budgets', 'radar']);
    }
  }

  return <section className="shrink-0 space-y-2 text-sm">
    <button type="button" aria-expanded={open} onClick={() => { setOpen(!open); setSelected(null); }} className={button}>
      <Inbox size={16} aria-hidden="true" />{t(ns + 'title')}
    </button>
    {open && <div className="space-y-2">
      {notice && <p role="status">{notice}</p>}
      {(query.isError || detail.isError) && <p role="alert">{t(ns + 'error')}</p>}
      {selected ? detail.data ? <DraftEditor key={selected} detail={detail.data}
        onClose={() => setSelected(null)} onChange={onChange} /> : <div>
          {detail.isPending && <p role="status">{t(ns + 'loading')}</p>}
          <button type="button" className={button} onClick={() => setSelected(null)}>{t(ns + 'cancel')}</button>
        </div> : <>
        {query.isPending && <p role="status">{t(ns + 'loading')}</p>}
        {query.data?.drafts.length === 0 && <p>{t(ns + 'empty')}</p>}
        {!!query.data?.review && <p>{t(ns + 'review', { count: query.data.review })}</p>}
        <ul className="max-h-56 overflow-y-auto">
          {query.data?.drafts.slice(0, PAGE_SIZE).map(draft =>
            <li key={draft.id} className="flex flex-wrap items-center justify-between gap-2 border-b border-neutral-200 py-2 dark:border-neutral-700">
              <div className="min-w-0 break-words">
                <p className="font-medium">{draft.description ?? t(ns + 'expense')}</p>
                {(draft.reviewReason === 'REFUND' || draft.reviewReason === 'CARD_PAYMENT') &&
                  <p className="text-sm text-amber-800 dark:text-amber-300">{t(ns + draft.reviewReason)}</p>}
                <p>{draft.amount !== null ? (draft.currency ?? '') + ' ' + draft.amount.toFixed(2) : t(ns + 'missingAmount')}
                  {' · '}{draft.occurredAt?.replace('T', ' ') ?? draft.operationDate ?? t(ns + 'missingDate')}</p>
              </div>
              <button type="button" className={button} onClick={() => { setSelected(draft.id); setNotice(''); }}>{t(ns + 'open')}</button>
            </li>)}
        </ul>
        {(page > 0 || (query.data?.drafts.length ?? 0) > PAGE_SIZE) && <div className="flex items-center gap-2">
          <button type="button" className={button} aria-label={t(ns + 'previous')} disabled={page === 0} onClick={() => setPage(page - 1)}>
            <ChevronLeft size={16} aria-hidden="true" />
          </button>
          <span>{page + 1}</span>
          <button type="button" className={button} aria-label={t(ns + 'next')} disabled={(query.data?.drafts.length ?? 0) <= PAGE_SIZE}
            onClick={() => setPage(page + 1)}><ChevronRight size={16} aria-hidden="true" /></button>
        </div>}
      </>}
    </div>}
  </section>;
}
