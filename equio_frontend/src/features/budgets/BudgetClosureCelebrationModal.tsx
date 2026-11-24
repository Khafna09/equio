import { useEffect, useState } from 'react';
import confetti from 'canvas-confetti';
import { AnimatePresence, motion } from 'framer-motion';
import { ArrowUpRight, PiggyBank, RefreshCw } from 'lucide-react';
import { useCurrency } from '../../hooks/useCurrency';
import { useI18n } from '../../i18n/i18nContextValue';
import { calculateBudgetSettlement } from '../../utils/budgetSettlement';
import type { ClosureCelebrationState } from './useBudgetClosureCelebration';

const DISPLAY_DURATION_MS = 3400;
const EXIT_DURATION_MS = 450;

interface BudgetClosureCelebrationModalProps {
  celebration: ClosureCelebrationState | null;
  onClose: () => void;
  onViewReport: (budgetId: number) => void;
}

export function BudgetClosureCelebrationModal({
  celebration,
  onClose,
  onViewReport,
}: BudgetClosureCelebrationModalProps) {
  const { t } = useI18n();
  const { formatCurrency } = useCurrency();
  const [dismissedBudgetId, setDismissedBudgetId] = useState<number | null>(null);
  const budget = celebration?.budget ?? null;
  const isVisible = Boolean(celebration && budget && dismissedBudgetId !== budget.id);
  const isSuccess = Boolean(budget && !budget.isOverBudget);
  const settlementAmount = calculateBudgetSettlement(budget);

  useEffect(() => {
    if (!celebration || !budget) return;

    const reducedMotion = typeof window !== 'undefined'
      && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;

    let confettiTimer: number | undefined;
    if (isSuccess && !reducedMotion) {
      confettiTimer = window.setTimeout(() => {
        void confetti({
          particleCount: 40,
          spread: 75,
          origin: { y: 0.55 },
          colors: ['#7c3aed', '#10b981', '#a78bfa', '#34d399'],
        });
      }, 220);
    }

    const fadeTimer = window.setTimeout(() => {
      setDismissedBudgetId(budget.id);
    }, DISPLAY_DURATION_MS);

    const closeTimer = window.setTimeout(() => {
      onClose();
    }, DISPLAY_DURATION_MS + EXIT_DURATION_MS);

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' || event.key === 'Enter' || event.key === ' ') {
        setDismissedBudgetId(budget.id);
        window.setTimeout(onClose, 260);
      }
    };
    window.addEventListener('keydown', handleKeyDown);

    return () => {
      if (confettiTimer !== undefined) window.clearTimeout(confettiTimer);
      window.clearTimeout(fadeTimer);
      window.clearTimeout(closeTimer);
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [budget, celebration, isSuccess, onClose]);

  if (!celebration || !budget) {
    return null;
  }

  const handleDismiss = () => {
    setDismissedBudgetId(budget.id);
    window.setTimeout(onClose, 260);
  };

  return (
    <AnimatePresence>
      {isVisible && (
        <motion.div
          role="status"
          aria-live="polite"
          onClick={handleDismiss}
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={{ duration: 0.42, ease: [0.16, 1, 0.3, 1] }}
          className="fixed inset-0 z-50 flex cursor-pointer items-center justify-center bg-white/88 px-6 backdrop-blur-md dark:bg-neutral-950/90"
        >
          <div
            aria-hidden="true"
            className={`pointer-events-none absolute h-96 w-96 rounded-full blur-3xl opacity-35 ${
              isSuccess
                ? 'bg-gradient-to-tr from-primary-300 via-emerald-200 to-transparent dark:from-primary-800 dark:via-emerald-900'
                : 'bg-gradient-to-tr from-amber-200 via-primary-200 to-transparent dark:from-amber-900 dark:via-primary-900'
            }`}
          />

          <motion.div
            initial={{ opacity: 0, y: 18, scale: 0.97 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            exit={{ opacity: 0, y: -10, scale: 0.98 }}
            transition={{ duration: 0.48, ease: [0.16, 1, 0.3, 1] }}
            className="relative z-10 flex max-w-2xl flex-col items-center text-center select-none"
          >
            <span className="text-[11px] font-semibold uppercase tracking-[0.28em] text-primary-600 dark:text-primary-400">
              {celebration.reason === 'automatic'
                ? t('budgets.closureAutoTitle')
                : t('budgets.closureManualTitle')}
            </span>

            <h2
              style={{ fontFamily: "'Fraunces', Georgia, serif" }}
              className="mt-4 text-4xl font-normal leading-tight tracking-tight text-neutral-900 sm:text-5xl md:text-6xl dark:text-white"
            >
              {isSuccess ? t('budgets.closureSuccessHeading') : t('budgets.closureExceededHeading')}
            </h2>

            <p className="mt-4 text-sm font-medium text-neutral-500 dark:text-neutral-400">
              {budget.scope === 'GLOBAL'
                ? t('budgets.globalBudget')
                : (budget.categoryName || budget.name)}
              {budget.startDate && budget.endDate ? ` · ${budget.startDate} — ${budget.endDate}` : ''}
            </p>

            {settlementAmount > 0 && (
              <motion.div
                initial={{ opacity: 0, y: 10 }}
                animate={{ opacity: 1, y: 0 }}
                transition={{ duration: 0.4, delay: 0.2 }}
                className="mt-6 inline-flex items-center gap-2.5 rounded-full border border-emerald-200/80 bg-emerald-50/90 px-4 py-2 text-xs font-semibold text-emerald-800 shadow-sm dark:border-emerald-900/60 dark:bg-emerald-950/40 dark:text-emerald-200"
              >
                <PiggyBank className="h-4 w-4 text-emerald-600 dark:text-emerald-400" />
                <span>{t('budgets.closurePoolAdded', { amount: formatCurrency(settlementAmount) })}</span>
              </motion.div>
            )}

            {celebration.wasRenewed && (
              <motion.div
                initial={{ opacity: 0 }}
                animate={{ opacity: 1 }}
                transition={{ duration: 0.35, delay: 0.3 }}
                className="mt-3 inline-flex items-center gap-1.5 text-xs font-medium text-primary-600 dark:text-primary-400"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                <span>{t('budgets.closureRenewedBadge')}</span>
              </motion.div>
            )}

            <div className="mt-10 h-0.5 w-28 overflow-hidden rounded-full bg-neutral-200 dark:bg-neutral-800">
              <motion.div
                initial={{ width: '100%' }}
                animate={{ width: '0%' }}
                transition={{ duration: DISPLAY_DURATION_MS / 1000, ease: 'linear' }}
                className="h-full bg-primary-500/70"
              />
            </div>

            <span className="mt-3 text-[11px] text-neutral-400 dark:text-neutral-500">
              {t('budgets.closureTapToContinue')}
            </span>

            <button
              type="button"
              onClick={(event) => {
                event.stopPropagation();
                setDismissedBudgetId(budget.id);
                onViewReport(budget.id);
              }}
              className="mt-5 inline-flex items-center gap-1 text-xs font-medium text-neutral-500 underline-offset-4 transition-colors hover:text-primary-600 hover:underline dark:text-neutral-400 dark:hover:text-primary-400 cursor-pointer"
            >
              <span>{t('budgets.closureViewReport')}</span>
              <ArrowUpRight className="h-3.5 w-3.5" />
            </button>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}
