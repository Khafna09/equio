import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  ArrowLeft,
  Bell,
  Check,
  ChevronRight,
  EyeOff,
  LoaderCircle,
  RotateCcw,
  ShieldCheck,
  Split,
  X,
} from 'lucide-react';
import { Button } from '../../components/ui/Button';
import { useI18n } from '../../i18n/i18nContextValue';
import { formatCurrency } from '../../utils/formatCurrency';
import { getApiErrorMessage } from '../../utils/apiError';
import { useRadarActions, useRadarNotificationDetail } from '../../hooks/useSpendingRadar';
import { formatRadarDateRange, formatRadarLocalDate, selectRadarHeadline } from './radarFormatters';
import type { RadarMovementRow, RadarNotificationSummary } from '../../types/radar.types';

interface RadarNotificationDrawerProps {
  isOpen: boolean;
  onClose: () => void;
  items: RadarNotificationSummary[];
  unreadCount: number;
  hasNextPage: boolean;
  isLoading: boolean;
  isFetchingNextPage: boolean;
  error: unknown;
  onFetchNextPage: () => void;
  onRetryList: () => void;
}

interface UndoAction {
  message: string;
  undo: () => Promise<void>;
}

export function RadarNotificationDrawer({
  isOpen,
  onClose,
  items,
  unreadCount,
  hasNextPage,
  isLoading,
  isFetchingNextPage,
  error,
  onFetchNextPage,
  onRetryList,
}: RadarNotificationDrawerProps) {
  const { t, language } = useI18n();
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [detailPage, setDetailPage] = useState(0);
  const [splitMode, setSplitMode] = useState(false);
  const [splitScope, setSplitScope] = useState<'VARIANT' | 'MOVEMENT'>('VARIANT');
  const [selectedExclusionTarget, setSelectedExclusionTarget] = useState<{
    memberId: string;
    label: string;
    isSingleMovement: boolean;
  } | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [undoAction, setUndoAction] = useState<UndoAction | null>(null);
  const closeButtonRef = useRef<HTMLButtonElement>(null);
  const markedReadIdsRef = useRef<Set<string>>(new Set());

  const {
    detail,
    isLoading: isDetailLoading,
    error: detailError,
    refetch: refetchDetail,
  } = useRadarNotificationDetail(isOpen ? selectedId : null, detailPage);

  const {
    markRead,
    mutePattern,
    unmutePattern,
    markNecessary,
    unmarkNecessary,
    addExclusion,
    removeExclusion,
    isMutating,
  } = useRadarActions();

  useEffect(() => {
    if (!isOpen) return;
    closeButtonRef.current?.focus();
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, onClose]);

  useEffect(() => {
    if (!isOpen || !detail || detail.readAt || markedReadIdsRef.current.has(detail.id)) {
      return;
    }
    markedReadIdsRef.current.add(detail.id);
    void markRead(detail.id).catch(() => {
      markedReadIdsRef.current.delete(detail.id);
    });
  }, [isOpen, detail, markRead]);

  if (!isOpen) {
    return null;
  }

  const openDetail = (notificationId: string) => {
    setSelectedId(notificationId);
    setDetailPage(0);
    setSplitMode(false);
    setSelectedExclusionTarget(null);
    setActionError(null);
  };

  const backToInbox = () => {
    setSelectedId(null);
    setDetailPage(0);
    setSplitMode(false);
    setSelectedExclusionTarget(null);
    setActionError(null);
  };

  const handleMute = async () => {
    if (!detail) return;
    setActionError(null);
    try {
      await mutePattern({ patternId: detail.patternId });
      const mutedPatternId = detail.patternId;
      setSelectedId(null);
      setSplitMode(false);
      setStatusMessage(t('radar.actions.mutedSuccess'));
      setUndoAction({
        message: t('radar.actions.mutedSuccess'),
        undo: async () => {
          await unmutePattern({ patternId: mutedPatternId });
          setStatusMessage(t('radar.actions.unmutedSuccess'));
          setUndoAction(null);
        },
      });
    } catch (err: unknown) {
      setActionError(getApiErrorMessage(err, t('radar.errors.actionFailed'), t));
    }
  };

  const handleToggleNecessary = async () => {
    if (!detail) return;
    setActionError(null);
    const patternId = detail.patternId;
    const nextNecessary = !detail.necessary;
    try {
      if (nextNecessary) {
        await markNecessary({ patternId });
        setStatusMessage(t('radar.actions.necessaryMarked'));
        setUndoAction({
          message: t('radar.actions.necessaryMarked'),
          undo: async () => {
            await unmarkNecessary({ patternId });
            setStatusMessage(t('radar.actions.necessaryUnmarked'));
            setUndoAction(null);
          },
        });
      } else {
        await unmarkNecessary({ patternId });
        setStatusMessage(t('radar.actions.necessaryUnmarked'));
        setUndoAction(null);
      }
      void refetchDetail();
    } catch (err: unknown) {
      setActionError(getApiErrorMessage(err, t('radar.errors.actionFailed'), t));
    }
  };

  const handleConfirmExclusion = async () => {
    if (!detail || !selectedExclusionTarget) return;
    setActionError(null);
    const { patternId } = detail;
    const { memberId } = selectedExclusionTarget;
    try {
      await addExclusion({ patternId, memberId });
      setSplitMode(false);
      setSelectedExclusionTarget(null);
      setStatusMessage(t('radar.actions.separatedSuccess'));
      setUndoAction({
        message: t('radar.actions.separatedSuccess'),
        undo: async () => {
          await removeExclusion({ patternId, memberId });
          setStatusMessage(t('radar.actions.separationRestored'));
          setUndoAction(null);
          void refetchDetail();
        },
      });
      void refetchDetail();
    } catch (err: unknown) {
      setActionError(getApiErrorMessage(err, t('radar.errors.actionFailed'), t));
    }
  };

  const handleUndo = async () => {
    if (!undoAction) return;
    setActionError(null);
    try {
      await undoAction.undo();
    } catch (err: unknown) {
      setActionError(getApiErrorMessage(err, t('radar.errors.actionFailed'), t));
    }
  };

  const renderSummaryHeadline = (item: RadarNotificationSummary) => {
    const descriptor = selectRadarHeadline({
      evidenceType: item.evidenceType,
      displayLabel: item.displayLabel,
      limitSource: item.limitSource,
      limitFormatted: item.limitAmount !== null ? formatCurrency(item.limitAmount, item.currency) : undefined,
      count: item.includedCount,
      subtotalFormatted: formatCurrency(item.includedSubtotal, item.currency),
    });
    return t(descriptor.key, descriptor.params);
  };

  const hasMultipleVariants = (rows: RadarMovementRow[]) => {
    const distinctVariants = new Set(rows.filter((r) => r.reason !== 'USER_EXCLUDED').map((r) => r.memberId));
    return distinctVariants.size > 1;
  };

  const buildExclusionChoices = (rows: RadarMovementRow[]) => {
    const variantCounts = new Map<string, number>();
    for (const row of rows) {
      variantCounts.set(row.memberId, (variantCounts.get(row.memberId) ?? 0) + 1);
    }
    const useSingleMovement = splitScope === 'MOVEMENT' || !hasMultipleVariants(rows);

    if (useSingleMovement) {
      return rows
        .filter((row) => row.reason !== 'USER_EXCLUDED')
        .map((row) => ({
          memberId: `mov_${row.movementId}`,
          label: `${formatRadarLocalDate(row.date, language)} · ${formatCurrency(row.amount, detail?.currency ?? 'PEN')}${row.description ? ` · ${row.description}` : ''}`,
          isSingleMovement: true,
        }));
    }

    const seen = new Set<string>();
    const choices: Array<{ memberId: string; label: string; isSingleMovement: boolean }> = [];
    for (const row of rows) {
      if (row.reason === 'USER_EXCLUDED' || seen.has(row.memberId)) continue;
      seen.add(row.memberId);
      const count = variantCounts.get(row.memberId) ?? 1;
      const baseLabel = row.description?.trim() || row.categoryName?.trim() || t('radar.detail.unnamedMovement');
      choices.push({
        memberId: row.memberId,
        label: t('radar.split.variantChoice', { label: baseLabel, count }),
        isSingleMovement: false,
      });
    }
    return choices;
  };

  const reasonLabel = (row: RadarMovementRow): string => {
    switch (row.reason) {
      case 'WITHIN_PERSONAL_LIMIT':
        return t('radar.detail.reasonWithinLimit');
      case 'FREQUENT_GROUP_REFERENCE':
        return t('radar.detail.reasonFrequent');
      case 'ABOVE_PERSONAL_LIMIT':
        return t('radar.detail.reasonAboveLimit');
      case 'USER_EXCLUDED':
        return t('radar.detail.reasonExcluded');
    }
  };

  const latestUnreadId = items.find((item) => !item.readAt)?.id ?? null;

  const drawerContent = (
    <div
      className="fixed inset-0 z-50 flex justify-end"
      role="dialog"
      aria-modal="true"
      aria-label={t('radar.inbox.title')}
    >
      <div
        className="absolute inset-0 bg-black/40 backdrop-blur-xs"
        onClick={onClose}
        aria-hidden="true"
      />
      <section className="relative z-10 flex h-full w-full max-w-lg flex-col bg-white dark:bg-neutral-900 text-neutral-900 dark:text-white shadow-2xl border-l border-neutral-200 dark:border-neutral-800 overflow-x-hidden">
        <header className="flex items-center justify-between gap-3 border-b border-neutral-200 dark:border-neutral-800 px-5 py-4 shrink-0">
          <div className="flex items-center gap-2 min-w-0">
            {selectedId ? (
              <button
                type="button"
                onClick={backToInbox}
                aria-label={t('common.back')}
                className="rounded-lg p-1.5 text-neutral-600 hover:bg-neutral-100 dark:text-neutral-300 dark:hover:bg-neutral-800 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
              >
                <ArrowLeft className="w-5 h-5" aria-hidden="true" />
              </button>
            ) : (
              <Bell className="w-5 h-5 text-primary-600 dark:text-primary-400 shrink-0" aria-hidden="true" />
            )}
            <div className="min-w-0">
              <h2 className="text-base font-semibold truncate">
                {selectedId ? t('radar.detail.title') : t('radar.inbox.title')}
              </h2>
              {!selectedId && unreadCount > 0 && (
                <p className="text-xs text-neutral-500 dark:text-neutral-400">
                  {t('radar.inbox.unreadCount', { count: unreadCount })}
                </p>
              )}
            </div>
          </div>

          <button
            ref={closeButtonRef}
            type="button"
            onClick={onClose}
            aria-label={t('common.close')}
            className="rounded-full p-2 text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
          >
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </header>

        <div className="flex-1 overflow-y-auto overflow-x-hidden px-5 py-4 space-y-4">
          {statusMessage && (
            <div
              role="status"
              aria-live="polite"
              className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-200 dark:border-emerald-800 bg-emerald-50 dark:bg-emerald-950/40 px-3.5 py-2.5 text-sm text-emerald-800 dark:text-emerald-200"
            >
              <span>{statusMessage}</span>
              {undoAction && (
                <button
                  type="button"
                  disabled={isMutating}
                  onClick={() => void handleUndo()}
                  className="inline-flex items-center gap-1 font-semibold underline underline-offset-2 hover:opacity-80 disabled:opacity-50"
                >
                  <RotateCcw className="w-3.5 h-3.5" aria-hidden="true" />
                  {t('radar.actions.undo')}
                </button>
              )}
            </div>
          )}

          {actionError && (
            <div
              role="alert"
              className="rounded-xl border border-rose-200 dark:border-rose-800 bg-rose-50 dark:bg-rose-950/40 px-3.5 py-2.5 text-sm text-rose-700 dark:text-rose-200"
            >
              {actionError}
            </div>
          )}

          {!selectedId && (
            <>
              {isLoading && (
                <div role="status" className="flex items-center justify-center gap-2 py-12 text-sm text-neutral-500">
                  <LoaderCircle className="w-4 h-4 animate-spin" aria-hidden="true" />
                  {t('common.loading')}
                </div>
              )}

              {!isLoading && Boolean(error) && (
                <div role="alert" className="rounded-xl border border-rose-200 dark:border-rose-800 bg-rose-50 dark:bg-rose-950/30 p-4 space-y-3">
                  <p className="text-sm text-rose-700 dark:text-rose-200">
                    {getApiErrorMessage(error, t('radar.errors.loadFailed'), t)}
                  </p>
                  <Button type="button" variant="outline" size="sm" onClick={onRetryList}>
                    {t('common.retry')}
                  </Button>
                </div>
              )}

              {!isLoading && !error && items.length === 0 && (
                <div className="rounded-2xl border border-neutral-200 dark:border-neutral-800 bg-neutral-50 dark:bg-neutral-800/40 p-6 text-center space-y-2">
                  <p className="font-medium text-neutral-800 dark:text-neutral-100">{t('radar.inbox.emptyTitle')}</p>
                  <p className="text-sm text-neutral-500 dark:text-neutral-400">{t('radar.inbox.emptyDescription')}</p>
                </div>
              )}

              {!isLoading && items.length > 0 && (
                <ul className="space-y-3">
                  {items.map((item) => {
                    const isUnread = !item.readAt;
                    const isLatestUnread = item.id === latestUnreadId;
                    return (
                      <li key={item.id}>
                        <button
                          type="button"
                          onClick={() => openDetail(item.id)}
                          className={`w-full text-left rounded-2xl border p-4 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500 ${
                            isLatestUnread
                              ? 'border-primary-300 dark:border-primary-700 bg-primary-50/60 dark:bg-primary-950/30'
                              : 'border-neutral-200 dark:border-neutral-800 bg-white dark:bg-neutral-900 hover:bg-neutral-50 dark:hover:bg-neutral-800/60'
                          }`}
                        >
                          <div className="flex items-start justify-between gap-3">
                            <div className="space-y-1.5 min-w-0">
                              <div className="flex flex-wrap items-center gap-2 text-xs">
                                {isUnread ? (
                                  <span className="inline-flex items-center rounded-full bg-primary-600 text-white px-2 py-0.5 font-semibold">
                                    {t('radar.inbox.unreadBadge')}
                                  </span>
                                ) : (
                                  <span className="inline-flex items-center gap-1 rounded-full bg-neutral-100 dark:bg-neutral-800 text-neutral-600 dark:text-neutral-300 px-2 py-0.5 font-medium">
                                    <Check className="w-3 h-3" aria-hidden="true" />
                                    {t('radar.inbox.readBadge')}
                                  </span>
                                )}
                                {item.status === 'CORRECTED' && (
                                  <span className="inline-flex items-center rounded-full bg-amber-100 dark:bg-amber-950/60 text-amber-800 dark:text-amber-200 px-2 py-0.5 font-medium">
                                    {t('radar.detail.correctedBadge')}
                                  </span>
                                )}
                                <span className="text-neutral-500 dark:text-neutral-400">
                                  {formatRadarDateRange(item.windowStart, item.windowEnd, language)}
                                </span>
                              </div>
                              <p className="text-sm font-medium text-neutral-900 dark:text-white leading-snug break-words">
                                {renderSummaryHeadline(item)}
                              </p>
                              <p className="text-xs text-primary-700 dark:text-primary-300 font-semibold">
                                {t('radar.actions.viewMovements')}
                              </p>
                            </div>
                            <ChevronRight className="w-4 h-4 text-neutral-400 shrink-0 mt-1" aria-hidden="true" />
                          </div>
                        </button>
                      </li>
                    );
                  })}
                </ul>
              )}

              {hasNextPage && (
                <div className="pt-2 text-center">
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={isFetchingNextPage}
                    onClick={onFetchNextPage}
                  >
                    {isFetchingNextPage ? t('common.loading') : t('radar.inbox.loadMore')}
                  </Button>
                </div>
              )}
            </>
          )}

          {selectedId && (
            <>
              {isDetailLoading && !detail && (
                <div role="status" className="flex items-center justify-center gap-2 py-12 text-sm text-neutral-500">
                  <LoaderCircle className="w-4 h-4 animate-spin" aria-hidden="true" />
                  {t('common.loading')}
                </div>
              )}

              {Boolean(detailError) && !detail && (
                <div role="alert" className="rounded-xl border border-rose-200 dark:border-rose-800 bg-rose-50 dark:bg-rose-950/30 p-4 space-y-3">
                  <p className="text-sm text-rose-700 dark:text-rose-200">
                    {getApiErrorMessage(detailError, t('radar.errors.detailFailed'), t)}
                  </p>
                  <Button type="button" variant="outline" size="sm" onClick={() => void refetchDetail()}>
                    {t('common.retry')}
                  </Button>
                </div>
              )}

              {detail && detail.status === 'WITHDRAWN' && (
                <div className="rounded-2xl border border-amber-200 dark:border-amber-800 bg-amber-50 dark:bg-amber-950/40 p-5 space-y-3">
                  <p className="text-sm font-semibold text-amber-900 dark:text-amber-100">
                    {t('radar.detail.withdrawnTitle')}
                  </p>
                  <p className="text-xs text-amber-800 dark:text-amber-200">
                    {t('radar.detail.withdrawnDescription')}
                  </p>
                  <Button type="button" variant="outline" size="sm" onClick={backToInbox}>
                    {t('common.back')}
                  </Button>
                </div>
              )}

              {detail && detail.status !== 'WITHDRAWN' && (
                <div className="space-y-5">
                  {detail.status === 'CORRECTED' && (
                    <div
                      role="note"
                      className="rounded-xl border border-amber-200 dark:border-amber-800 bg-amber-50 dark:bg-amber-950/30 px-3.5 py-2.5 text-xs text-amber-900 dark:text-amber-100"
                    >
                      {t('radar.detail.correctedNotice')}
                    </div>
                  )}
                  <div className="rounded-2xl border border-neutral-200 dark:border-neutral-800 bg-neutral-50 dark:bg-neutral-800/50 p-4 space-y-3">
                    <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-neutral-600 dark:text-neutral-300">
                      <span>{formatRadarDateRange(detail.windowStart, detail.windowEnd, language)}</span>
                      {detail.evidenceType === 'CATEGORY' && (
                        <span className="rounded-full bg-neutral-200 dark:bg-neutral-700 px-2 py-0.5 font-medium text-neutral-800 dark:text-neutral-100">
                          {t('radar.detail.categoryOnlyTag')}
                        </span>
                      )}
                    </div>

                    <p className="text-base font-semibold text-neutral-900 dark:text-white leading-snug break-words">
                      {t(
                        selectRadarHeadline({
                          evidenceType: detail.evidenceType,
                          displayLabel: detail.displayLabel,
                          limitSource: detail.limitSource,
                          limitFormatted:
                            detail.limitAmount !== null
                              ? formatCurrency(detail.limitAmount, detail.currency)
                              : undefined,
                          count: detail.includedCount,
                          subtotalFormatted: formatCurrency(detail.includedSubtotal, detail.currency),
                        }).key,
                        selectRadarHeadline({
                          evidenceType: detail.evidenceType,
                          displayLabel: detail.displayLabel,
                          limitSource: detail.limitSource,
                          limitFormatted:
                            detail.limitAmount !== null
                              ? formatCurrency(detail.limitAmount, detail.currency)
                              : undefined,
                          count: detail.includedCount,
                          subtotalFormatted: formatCurrency(detail.includedSubtotal, detail.currency),
                        }).params,
                      )}
                    </p>

                    <dl className="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-1 text-sm">
                      <div className="rounded-xl bg-white dark:bg-neutral-900 p-3 border border-neutral-200/80 dark:border-neutral-700/70">
                        <dt className="text-xs text-neutral-500 dark:text-neutral-400">
                          {t('radar.detail.includedSubtotalLabel')}
                        </dt>
                        <dd className="font-semibold text-neutral-900 dark:text-white mt-0.5">
                          {formatCurrency(detail.includedSubtotal, detail.currency)} · {t('radar.detail.purchaseCount', { count: detail.includedCount })}
                        </dd>
                      </div>
                      <div className="rounded-xl bg-white dark:bg-neutral-900 p-3 border border-neutral-200/80 dark:border-neutral-700/70">
                        <dt className="text-xs text-neutral-500 dark:text-neutral-400">
                          {t('radar.detail.fullGroupTotalLabel')}
                        </dt>
                        <dd className="font-semibold text-neutral-900 dark:text-white mt-0.5">
                          {formatCurrency(detail.totalAmount, detail.currency)} · {t('radar.detail.purchaseCount', { count: detail.totalCount })}
                        </dd>
                      </div>
                    </dl>

                    {detail.totalCount > detail.includedCount && (
                      <p className="text-xs text-neutral-600 dark:text-neutral-300">
                        {t('radar.detail.excludedNote', {
                          count: detail.totalCount - detail.includedCount,
                        })}
                      </p>
                    )}

                    {detail.comparison && (
                      <p className="text-xs text-neutral-700 dark:text-neutral-200">
                        {t('radar.detail.comparisonText', {
                          delta: formatCurrency(Math.abs(detail.comparison.delta), detail.currency),
                          direction:
                            detail.comparison.delta >= 0
                              ? t('radar.detail.comparisonHigher')
                              : t('radar.detail.comparisonLower'),
                          previous: formatCurrency(detail.comparison.previousSubtotal, detail.currency),
                          period: formatRadarDateRange(
                            detail.comparison.previousPeriodStart,
                            detail.comparison.previousPeriodEnd,
                            language,
                          ),
                        })}
                      </p>
                    )}

                    {detail.annualScenario !== null && (
                      <p className="text-xs text-neutral-700 dark:text-neutral-200 border-t border-neutral-200 dark:border-neutral-700 pt-2">
                        {t('radar.detail.annualScenario', {
                          amount: formatCurrency(detail.annualScenario, detail.currency),
                        })}
                      </p>
                    )}

                    <p className="text-xs text-neutral-500 dark:text-neutral-400">
                      {t('radar.detail.recordedOnlyNotice')}
                    </p>
                  </div>

                  {/* Secondary user correction actions */}
                  <div className="flex flex-wrap gap-2">
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      disabled={isMutating || detail.items.length === 0}
                      onClick={() => {
                        setSplitMode((prev) => !prev);
                        setSelectedExclusionTarget(null);
                      }}
                      className="flex items-center gap-1.5"
                    >
                      <Split className="w-3.5 h-3.5" aria-hidden="true" />
                      {t('radar.actions.differentExpenses')}
                    </Button>

                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      disabled={isMutating}
                      onClick={() => void handleToggleNecessary()}
                      className="flex items-center gap-1.5"
                    >
                      <ShieldCheck className="w-3.5 h-3.5" aria-hidden="true" />
                      {detail.necessary
                        ? t('radar.actions.unmarkNecessary')
                        : t('radar.actions.markNecessary')}
                    </Button>

                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      disabled={isMutating}
                      onClick={() => void handleMute()}
                      className="flex items-center gap-1.5 text-neutral-700 dark:text-neutral-200"
                    >
                      <EyeOff className="w-3.5 h-3.5" aria-hidden="true" />
                      {t('radar.actions.mutePattern')}
                    </Button>
                  </div>

                  {splitMode && (
                    <div className="rounded-2xl border border-primary-200 dark:border-primary-800 bg-primary-50/50 dark:bg-primary-950/30 p-4 space-y-3">
                      <p className="text-sm font-semibold text-neutral-900 dark:text-white">
                        {t('radar.split.title')}
                      </p>
                      <p className="text-xs text-neutral-600 dark:text-neutral-300">
                        {t('radar.split.subtitle')}
                      </p>
                      {hasMultipleVariants(detail.items) && (
                        <div className="flex gap-2">
                          <Button
                            type="button"
                            size="sm"
                            variant={splitScope === 'VARIANT' ? 'primary' : 'outline'}
                            onClick={() => {
                              setSplitScope('VARIANT');
                              setSelectedExclusionTarget(null);
                            }}
                          >
                            {t('radar.split.scopeVariant')}
                          </Button>
                          <Button
                            type="button"
                            size="sm"
                            variant={splitScope === 'MOVEMENT' ? 'primary' : 'outline'}
                            onClick={() => {
                              setSplitScope('MOVEMENT');
                              setSelectedExclusionTarget(null);
                            }}
                          >
                            {t('radar.split.scopeMovement')}
                          </Button>
                        </div>
                      )}
                      <div className="space-y-2">
                        {buildExclusionChoices(detail.items).map((choice) => {
                          const selected = selectedExclusionTarget?.memberId === choice.memberId;
                          return (
                            <button
                              key={choice.memberId}
                              type="button"
                              onClick={() => setSelectedExclusionTarget(choice)}
                              className={`w-full text-left rounded-xl border px-3 py-2 text-xs font-medium transition-colors ${
                                selected
                                  ? 'border-primary-600 bg-primary-100/80 dark:bg-primary-900/50 text-primary-900 dark:text-white'
                                  : 'border-neutral-200 dark:border-neutral-700 bg-white dark:bg-neutral-900 text-neutral-800 dark:text-neutral-200'
                              }`}
                            >
                              {choice.label}
                            </button>
                          );
                        })}
                      </div>
                      {selectedExclusionTarget && (
                        <p className="text-xs text-neutral-700 dark:text-neutral-200">
                          {t('radar.split.confirmPreview', { item: selectedExclusionTarget.label })}
                        </p>
                      )}
                      <div className="flex items-center justify-end gap-2">
                        <Button
                          type="button"
                          variant="ghost"
                          size="sm"
                          onClick={() => {
                            setSplitMode(false);
                            setSelectedExclusionTarget(null);
                          }}
                        >
                          {t('common.cancel')}
                        </Button>
                        <Button
                          type="button"
                          variant="primary"
                          size="sm"
                          disabled={!selectedExclusionTarget || isMutating}
                          onClick={() => void handleConfirmExclusion()}
                        >
                          {t('common.confirm')}
                        </Button>
                      </div>
                    </div>
                  )}

                  {/* Authorized movement list */}
                  <div className="space-y-2.5">
                    <h3 className="text-sm font-semibold text-neutral-900 dark:text-white">
                      {t('radar.detail.movementsHeading')}
                    </h3>
                    <ul className="divide-y divide-neutral-200 dark:divide-neutral-800 rounded-2xl border border-neutral-200 dark:border-neutral-800 bg-white dark:bg-neutral-900">
                      {detail.items.map((row) => (
                        <li key={row.movementId} className="p-3.5 flex flex-col gap-1.5">
                          <div className="flex items-start justify-between gap-3">
                            <div className="min-w-0">
                              <p className="text-sm font-medium text-neutral-900 dark:text-white break-words">
                                {row.description?.trim() || row.categoryName?.trim() || t('radar.detail.unnamedMovement')}
                              </p>
                              <p className="text-xs text-neutral-500 dark:text-neutral-400">
                                {formatRadarLocalDate(row.date, language)}
                                {row.categoryName ? ` · ${row.categoryName}` : ''}
                              </p>
                            </div>
                            <span className="text-sm font-semibold text-neutral-900 dark:text-white shrink-0">
                              {formatCurrency(row.amount, detail.currency)}
                            </span>
                          </div>
                          <div>
                            <span
                              className={`inline-flex items-center rounded-md px-2 py-0.5 text-[11px] font-medium ${
                                row.included
                                  ? 'bg-emerald-50 text-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-200'
                                  : 'bg-neutral-100 text-neutral-700 dark:bg-neutral-800 dark:text-neutral-300'
                              }`}
                            >
                              {reasonLabel(row)}
                            </span>
                          </div>
                        </li>
                      ))}
                    </ul>

                    {(detail.page > 0 || detail.hasMoreItems) && (
                      <div className="flex items-center justify-between pt-2">
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          disabled={detail.page === 0}
                          onClick={() => setDetailPage((p) => Math.max(0, p - 1))}
                        >
                          {t('radar.detail.prevPage')}
                        </Button>
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          disabled={!detail.hasMoreItems}
                          onClick={() => setDetailPage((p) => p + 1)}
                        >
                          {t('radar.detail.nextPage')}
                        </Button>
                      </div>
                    )}
                  </div>
                </div>
              )}
            </>
          )}
        </div>
      </section>
    </div>
  );

  return typeof document === 'undefined' ? drawerContent : createPortal(drawerContent, document.body);
}
