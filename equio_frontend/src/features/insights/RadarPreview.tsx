import { useState } from 'react';
import { ChevronDown, FlaskConical, LoaderCircle, RotateCw } from 'lucide-react';
import apiClient from '../../api/apiClient';
import { Button } from '../../components/ui/Button';
import { useI18n } from '../../i18n/i18nContextValue';
import { formatCurrency } from '../../utils/formatCurrency';

const sources = ['ACCOUNT', 'COFFEE', 'BURST', 'MERCHANT', 'SAME_PRICE', 'BOUNDARY'] as const;
type Source = typeof sources[number];

interface PassUsage {
  batches: number; pairs: number; estimated: number; input: number | null; output: number | null;
}

interface Verdict {
  verdict: string; probability: number; confidence: number; margin: number;
}

function scores(v: Verdict) {
  return [v.probability, v.confidence, v.margin].map(n => (n * 100).toFixed(1) + '%').join(' / ');
}

interface Preview {
  first?: PassUsage;
  second?: PassUsage;
  currency: string;
  start: string;
  end: string;
  reason: string | null;
  estimatedTokens: number;
  billedInputTokens?: number | null;
  billedOutputTokens?: number | null;
  reportedTotalTokens?: number | null;
  batches: number;
  groups: Array<{
    label: string; variants: string[]; purchases: number; subtotal: number; total: number;
    days: number; span: number; candidate: boolean; selected: boolean;
    rank?: number | null; muted: boolean; necessary: boolean;
  }>;
  comparisons: Array<Verdict & {
    candidate: string | null; reference: string | null;
    review?: (Verdict & { impact: boolean; rival?: boolean; evidence?: string | null }) | null;
    passed: boolean; grouped: boolean;
  }>;
}

export function RadarPreview({ canUseJev }: { canUseJev: boolean }) {
  const { t } = useI18n();
  const label = (key: string, params?: Record<string, number>) => t('radar.settings.preview.' + key, params);
  const [source, setSource] = useState<Source>('ACCOUNT');
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const [result, setResult] = useState<(Preview & { jev: boolean }) | null>(null);

  const outcomes = ['pass', 'confirmed', 'notConfirmed', 'notReviewed', 'reject', 'RUN_LIMIT', 'RESERVATION_DENIED', 'LOW_PRIORITY',
    'UNAVAILABLE', 'PROVIDER_STOP', 'INVALID'];
  const byOutcome = new Map<string, Preview['comparisons']>();
  for (const pair of result?.comparisons ?? []) {
    let key = outcomes.includes(pair.verdict) ? pair.verdict : pair.passed ? 'pass' : 'reject';
    if (pair.review) {
      key = pair.passed ? 'confirmed' : pair.review.probability > 0 ? 'notConfirmed' : 'notReviewed';
    }
    if (!byOutcome.has(key)) byOutcome.set(key, []);
    byOutcome.get(key)?.push(pair);
  }

  async function run(jev: boolean) {
    if (busy || (jev && (!canUseJev || !window.confirm(label('confirm'))))) return;
    setBusy(true);
    setFailed(false);
    setResult(null);
    try {
      const response = await apiClient.post<Preview>('/insights/radar/preview', null, {
        params: { source, jev }, timeout: 90000,
      });
      setResult({ ...response.data, jev });
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <details className="border-t border-neutral-200 pt-4 dark:border-neutral-700 text-sm">
      <summary className="cursor-pointer font-medium">{label('title')}</summary>
      <div className="flex flex-wrap items-center gap-2 mt-3">
        <div className="relative w-full sm:w-60">
          <select
            aria-label={label('source')}
            value={source}
            disabled={busy}
            onChange={event => { setSource(event.target.value as Source); setResult(null); setFailed(false); }}
            className="w-full appearance-none rounded-xl border border-neutral-200 bg-neutral-50 py-2.5 pl-3.5 pr-9 text-sm font-medium text-neutral-900 shadow-sm focus-visible:outline-2 focus-visible:outline-primary-500 disabled:opacity-50 dark:border-neutral-700 dark:bg-neutral-800 dark:text-white"
          >
            {sources.map(value => <option key={value} value={value}>{label(value)}</option>)}
          </select>
          <ChevronDown aria-hidden="true" className="pointer-events-none absolute right-3 top-1/2 size-4 -translate-y-1/2 text-neutral-500" />
        </div>
        <Button type="button" size="sm" variant="outline" disabled={busy} onClick={() => void run(false)}>
          <RotateCw size={15} /> {label('local')}
        </Button>
        <Button type="button" size="sm" disabled={busy || !canUseJev} onClick={() => void run(true)}>
          <FlaskConical size={15} /> {label('jev')}
        </Button>
        {busy && <LoaderCircle size={18} className="animate-spin" />}
      </div>
      {source !== 'ACCOUNT' && <p className="mt-2 text-xs">{label('sample')}</p>}
      {failed && <p role="alert" className="mt-2 text-rose-600 dark:text-rose-300">{label('failed')}</p>}
      {result && (
        <div aria-live="polite" className="mt-4 space-y-3 wrap-anywhere">
          <p>{result.start} / {result.end} · {label(result.jev ? 'jev' : 'local')}</p>
          {result.reason && <p className="font-medium">{label(result.reason)}</p>}
          {result.jev && (
            <div className="text-xs space-y-2">
              <p>{label('batches', { count: result.batches })} · {label('tokens', { count: result.estimatedTokens })}</p>
              {result.batches > 0 && (
                <p>{result.billedInputTokens == null ? label('notReported') : label('reported', { count: result.billedInputTokens })}
                  {' · '}{result.billedOutputTokens == null ? label('noOutput') : label('output', { count: result.billedOutputTokens })}
                  {' · '}{result.reportedTotalTokens == null ? label('partial') : label('usageTotal', { count: result.reportedTotalTokens })}
                </p>
              )}
              {(['first', 'second'] as const).map(pass => {
                const usage = result[pass];
                if (!usage) return null;
                return <p key={pass}>
                  <strong>{label(pass)}</strong> · {label('passStats', { pairs: usage.pairs, batches: usage.batches })}
                  {' · '}{label('tokens', { count: usage.estimated })}
                  {usage.batches > 0 && <>
                    {' · '}{usage.input == null ? label('notReported') : label('reported', { count: usage.input })}
                    {' · '}{usage.output == null ? label('noOutput') : label('output', { count: usage.output })}
                  </>}
                </p>;
              })}
              {!byOutcome.size && <p>{label('noPairs')}</p>}
              {outcomes.map(key => {
                const pairs = byOutcome.get(key);
                if (!pairs) return null;
                const scored = key === 'pass' || key === 'reject' || !!pairs[0]?.review;
                return (
                  <details key={key}>
                    <summary className="cursor-pointer font-medium">{label(key)} ({pairs.length})</summary>
                    <div className="max-h-60 overflow-auto space-y-1 py-1">
                      {scored && <p>{label('scores')}</p>}
                      {pairs.map((pair, index) => (
                        <p key={index}>{pair.candidate} / {pair.reference}
                          {scored && <> · {pair.verdict} · {scores(pair)}</>}
                          {pair.review && <span className="block">
                            {label('second')} ({label(pair.review.rival ? 'rival' : pair.review.impact ? 'impact' : 'borderline')}): {pair.review.probability > 0
                              ? pair.review.verdict + ' · ' + scores(pair.review) : label(pair.review.verdict)}
                            {pair.review.evidence && <> · {label(pair.review.evidence)}</>}
                          </span>}
                          {scored && <> · {label(pair.grouped ? 'together' : 'separate')}</>}
                        </p>
                      ))}
                    </div>
                  </details>
                );
              })}
            </div>
          )}
          {result.groups.map((group, index) => (
            <div key={index} className="border-t border-neutral-200 pt-2 dark:border-neutral-700">
              <div className="flex flex-wrap justify-between gap-x-3 font-semibold">
                <span>{group.variants.join(' · ') || group.label}</span>
                <span>{formatCurrency(group.subtotal, result.currency)}</span>
              </div>
              <p className="text-xs">{label('stats', { count: group.purchases, days: group.days, span: group.span })}</p>
              <p className="text-xs">{label('total')}: {formatCurrency(group.total, result.currency)} · {
                group.rank ? label('position', { rank: group.rank })
                  : label(group.muted ? 'muted' : group.selected ? 'selected' : group.candidate ? 'qualifies' : 'below')
              }{group.necessary && <> · {label('necessary')}</>}</p>
            </div>
          ))}
        </div>
      )}
    </details>
  );
}
