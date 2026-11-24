import { useCallback, useEffect, useMemo, useState } from 'react';
import type { BudgetResponse } from '../../types/budget.types';
import { getLocalStorageItem, setLocalStorageItem } from '../../utils/browserStorage';

const SEEN_CLOSURES_PREFIX = 'equio.budgets.seenClosures.';
const RECENT_AUTO_CLOSE_DAYS = 14;

export interface ClosureCelebrationState {
  budget: BudgetResponse;
  reason: 'manual' | 'automatic';
  wasRenewed: boolean;
  triggerKey: number;
}

export function parseStoredIds(raw: string | null): number[] | null {
  if (raw == null) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.filter((item): item is number => Number.isInteger(item) && item > 0);
  } catch {
    return [];
  }
}

export function isClosedRecently(budget: BudgetResponse, nowMs: number = Date.now()): boolean {
  const dateStr = budget.endDate || budget.createdAt;
  if (!dateStr) return false;
  const parsed = Date.parse(dateStr);
  if (!Number.isFinite(parsed)) return false;
  const maxAgeMs = RECENT_AUTO_CLOSE_DAYS * 24 * 60 * 60 * 1000;
  return nowMs - parsed <= maxAgeMs;
}

export function detectUnseenClosedBudget(
  historyBudgets: BudgetResponse[],
  seenIds: number[] | null,
  nowMs: number = Date.now(),
): { candidate: BudgetResponse | null; nextSeenIds: number[] } {
  const rootClosed = historyBudgets
    .filter((budget) => budget.parentBudgetId == null && budget.status === 'CLOSED')
    .sort((a, b) => {
      const timeB = Date.parse(b.endDate || b.createdAt || '') || 0;
      const timeA = Date.parse(a.endDate || a.createdAt || '') || 0;
      return timeB - timeA || b.id - a.id;
    });

  if (rootClosed.length === 0) {
    return { candidate: null, nextSeenIds: seenIds ?? [] };
  }

  const allClosedIds = rootClosed.map((budget) => budget.id);
  if (seenIds === null) {
    // First visit with this feature: only celebrate if the latest closed cycle is recent.
    const latest = rootClosed[0];
    const candidate = isClosedRecently(latest, nowMs) ? latest : null;
    return { candidate, nextSeenIds: allClosedIds };
  }

  const seenSet = new Set(seenIds);
  const unseen = rootClosed.filter((budget) => !seenSet.has(budget.id));
  const mergedSeen = Array.from(new Set([...seenIds, ...allClosedIds]));
  return { candidate: unseen[0] ?? null, nextSeenIds: mergedSeen };
}

export function useBudgetClosureCelebration({
  userId,
  activeBudgets,
  historyBudgets,
  isLoaded,
}: {
  userId?: number;
  activeBudgets: BudgetResponse[];
  historyBudgets: BudgetResponse[];
  isLoaded: boolean;
}) {
  const [manualCelebration, setManualCelebration] = useState<ClosureCelebrationState | null>(null);
  const [dismissedIds, setDismissedIds] = useState<number[]>([]);

  const storageKey = userId ? `${SEEN_CLOSURES_PREFIX}${userId}` : null;

  const markSeen = useCallback((budgetIds: number[]) => {
    if (!storageKey) return;
    const current = parseStoredIds(getLocalStorageItem(storageKey)) ?? [];
    const merged = Array.from(new Set([...current, ...budgetIds]));
    setLocalStorageItem(storageKey, JSON.stringify(merged));
  }, [storageKey]);

  const autoDetection = useMemo(() => {
    if (!isLoaded || !storageKey) {
      return { candidate: null, nextSeenIds: [] as number[], hadStoredValue: true };
    }
    const stored = parseStoredIds(getLocalStorageItem(storageKey));
    const effectiveSeen = stored === null
      ? (dismissedIds.length > 0 ? dismissedIds : null)
      : Array.from(new Set([...stored, ...dismissedIds]));
    const { candidate, nextSeenIds } = detectUnseenClosedBudget(historyBudgets, effectiveSeen);
    return { candidate, nextSeenIds, hadStoredValue: stored !== null };
  }, [dismissedIds, historyBudgets, isLoaded, storageKey]);

  useEffect(() => {
    if (!isLoaded || !storageKey) return;
    const activeIds = new Set(activeBudgets.map((b) => b.id));
    const current = parseStoredIds(getLocalStorageItem(storageKey));
    if (current !== null && current.some((id) => activeIds.has(id))) {
      // If a budget was reopened and is active again, allow it to celebrate on its next closure.
      const cleaned = current.filter((id) => !activeIds.has(id));
      setLocalStorageItem(storageKey, JSON.stringify(cleaned));
      return;
    }
    if (!autoDetection.candidate && (!autoDetection.hadStoredValue || autoDetection.nextSeenIds.length > 0)) {
      if (current === null || autoDetection.nextSeenIds.length > current.length) {
        setLocalStorageItem(storageKey, JSON.stringify(autoDetection.nextSeenIds));
      }
    }
  }, [activeBudgets, autoDetection, isLoaded, storageKey]);

  const checkRenewed = useCallback((closed: BudgetResponse) => {
    if (!closed.isFixed) return false;
    return activeBudgets.some(
      (active) => active.parentBudgetId == null
        && active.scope === closed.scope
        && active.categoryId === closed.categoryId
        && active.id !== closed.id,
    );
  }, [activeBudgets]);

  const triggerManualCelebration = useCallback((closed: BudgetResponse) => {
    markSeen([closed.id]);
    setDismissedIds((prev) => (prev.includes(closed.id) ? prev : [...prev, closed.id]));
    setManualCelebration({
      budget: closed,
      reason: 'manual',
      wasRenewed: false,
      triggerKey: Date.now(),
    });
  }, [markSeen]);

  const celebration: ClosureCelebrationState | null = manualCelebration
    ?? (autoDetection.candidate
      ? {
          budget: autoDetection.candidate,
          reason: 'automatic',
          wasRenewed: checkRenewed(autoDetection.candidate),
          triggerKey: autoDetection.candidate.id,
        }
      : null);

  const dismissCelebration = useCallback(() => {
    if (manualCelebration) {
      markSeen([manualCelebration.budget.id]);
      setManualCelebration(null);
      return;
    }
    if (autoDetection.candidate) {
      const idsToPersist = autoDetection.nextSeenIds.length > 0
        ? autoDetection.nextSeenIds
        : [autoDetection.candidate.id];
      markSeen(idsToPersist);
      setDismissedIds((prev) => Array.from(new Set([...prev, ...idsToPersist])));
    }
  }, [autoDetection.candidate, autoDetection.nextSeenIds, manualCelebration, markSeen]);

  return {
    celebration,
    triggerManualCelebration,
    dismissCelebration,
  };
}
