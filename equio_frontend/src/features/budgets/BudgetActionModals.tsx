import { useState } from 'react';
import { AlertTriangle, PiggyBank, Trash2 } from 'lucide-react';
import { Button } from '../../components/ui/Button';
import { Modal } from '../../components/ui/Modal';
import { useCurrency } from '../../hooks/useCurrency';
import { useI18n } from '../../i18n/i18nContextValue';
import type { BudgetResponse } from '../../types/budget.types';
import { getLocalStorageItem, setLocalStorageItem } from '../../utils/browserStorage';
import { calculateBudgetSettlement } from '../../utils/budgetSettlement';

const COMPACT_CLOSE_PROMPT_KEY = 'equio.budgets.compactClosePrompt';

interface BudgetActionModalsProps {
  closeOpen: boolean;
  deleteOpen: boolean;
  deleteSubBudgetOpen: boolean;
  isAdvancedMode: boolean;
  isProcessing: boolean;
  actionError: string | null;
  deleteCascade: boolean;
  target: BudgetResponse | null;
  onCloseClose: () => void;
  onDeleteClose: () => void;
  onDeleteSubBudgetClose: () => void;
  onDeleteCascadeChange: (cascade: boolean) => void;
  onConfirmClose: () => void;
  onConfirmDelete: () => void;
  onConfirmDeleteSubBudget: () => void;
}

export function BudgetActionModals({
  closeOpen,
  deleteOpen,
  deleteSubBudgetOpen,
  isAdvancedMode,
  isProcessing,
  actionError,
  deleteCascade,
  target,
  onCloseClose,
  onDeleteClose,
  onDeleteSubBudgetClose,
  onDeleteCascadeChange,
  onConfirmClose,
  onConfirmDelete,
  onConfirmDeleteSubBudget,
}: BudgetActionModalsProps) {
  const { t } = useI18n();
  const { formatCurrency } = useCurrency();
  const settlementAmount = calculateBudgetSettlement(target);
  const [isCompactClose, setIsCompactClose] = useState(
    () => getLocalStorageItem(COMPACT_CLOSE_PROMPT_KEY) === 'true'
  );
  const [hideExplanationNextTime, setHideExplanationNextTime] = useState(false);

  const handleConfirmClose = () => {
    if (!isCompactClose && hideExplanationNextTime) {
      setLocalStorageItem(COMPACT_CLOSE_PROMPT_KEY, 'true');
      setIsCompactClose(true);
      setHideExplanationNextTime(false);
    }
    onConfirmClose();
  };

  return (
    <>
      <Modal
        isOpen={closeOpen}
        onClose={() => !isProcessing && onCloseClose()}
        title={t('budgets.closePeriodNow')}
      >
        <div className="mt-3">
          <div className="rounded-xl border border-neutral-200/80 bg-neutral-50/90 p-4 dark:border-neutral-700/70 dark:bg-neutral-900/50">
            <div className="flex items-start gap-3">
              <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0 text-amber-600/80 dark:text-amber-400" />
              <div className="min-w-0 flex-1">
                <p className="text-sm font-semibold text-neutral-900 dark:text-white">
                  {t('budgets.closeQuestion')}
                </p>
                {!isCompactClose && (
                  <p className="mt-1.5 text-xs leading-relaxed text-neutral-600 dark:text-neutral-400">
                    {target?.scope === 'INDEPENDENT_CATEGORY'
                      ? t('budgets.closeIndependentDescription')
                      : t('budgets.closeDescription')}
                  </p>
                )}
              </div>
            </div>
            {settlementAmount > 0 && (
              <div className="mt-3 flex items-center gap-2 rounded-lg border border-emerald-200/70 bg-emerald-50/80 px-3 py-2 text-xs font-semibold text-emerald-800 dark:border-emerald-900/50 dark:bg-emerald-950/30 dark:text-emerald-200">
                <PiggyBank className="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
                <span>{t('budgets.closeSavingsCredit', { amount: formatCurrency(settlementAmount) })}</span>
              </div>
            )}
          </div>
          {!isCompactClose && (
            <label className="mt-3 flex cursor-pointer select-none items-center gap-2 text-xs text-neutral-500 dark:text-neutral-400">
              <input
                type="checkbox"
                checked={hideExplanationNextTime}
                onChange={(e) => setHideExplanationNextTime(e.target.checked)}
                disabled={isProcessing}
                className="h-3.5 w-3.5 rounded border-neutral-300 text-primary-600 focus:ring-primary-500 dark:border-neutral-600 dark:bg-neutral-800"
              />
              <span>{t('budgets.closeHideExplanation')}</span>
            </label>
          )}
          {actionError && <p role="alert" className="mt-3 text-sm text-red-600 dark:text-red-400">{actionError}</p>}
          <div className="mt-5 flex justify-end gap-3">
            <Button variant="outline" disabled={isProcessing} onClick={onCloseClose}>
              {t('common.cancel')}
            </Button>
            <Button
              variant="primary"
              isLoading={isProcessing}
              onClick={handleConfirmClose}
            >
              {t('budgets.closeBudget')}
            </Button>
          </div>
        </div>
      </Modal>

      <Modal
        isOpen={deleteOpen}
        onClose={() => !isProcessing && onDeleteClose()}
        title={t('budgets.deletePermanently')}
      >
        <div className="mt-4">
          <div className="flex items-start gap-4 p-4 bg-red-50 dark:bg-red-950/30 border border-red-200 dark:border-red-900/60 rounded-xl mb-6">
            <Trash2 className="w-6 h-6 shrink-0 mt-0.5 text-red-600" />
            <div className="text-sm text-red-900 dark:text-red-100 w-full">
              <p className="font-semibold mb-3 text-base">{t('budgets.deleteWarning')}</p>
              {!isAdvancedMode ? (
                <p className="mt-4 mb-2 opacity-90">{t('budgets.deleteGlobalCascade')}</p>
              ) : (
                <div className="space-y-3 mt-4 w-full">
                  <DeleteOption
                    checked={deleteCascade}
                    title={t('budgets.deleteAll')}
                    description={t('budgets.deleteAllHint')}
                    onChange={() => onDeleteCascadeChange(true)}
                  />
                  <DeleteOption
                    checked={!deleteCascade}
                    title={t('budgets.deleteOnlyTotal')}
                    description={t('budgets.deleteOnlyTotalHint')}
                    onChange={() => onDeleteCascadeChange(false)}
                  />
                </div>
              )}
            </div>
          </div>
          {actionError && <p role="alert" className="mb-3 text-sm text-red-600 dark:text-red-400">{actionError}</p>}
          <div className="flex justify-end gap-3 pt-2 border-t border-neutral-100 dark:border-neutral-700">
            <Button variant="secondary" disabled={isProcessing} onClick={onDeleteClose}>
              {t('common.cancel')}
            </Button>
            <Button
              variant="primary"
              className="bg-red-600 hover:bg-red-700 focus:ring-red-500 border-none shadow-sm shadow-red-500/20"
              isLoading={isProcessing}
              onClick={onConfirmDelete}
            >
              {t('common.delete')}
            </Button>
          </div>
        </div>
      </Modal>

      <Modal
        isOpen={deleteSubBudgetOpen}
        onClose={() => !isProcessing && onDeleteSubBudgetClose()}
        title={t('budgets.deleteSubTitle')}
      >
        <div className="mt-4">
          <div className="flex items-start gap-4 p-4 bg-red-50 dark:bg-red-950/30 border border-red-200 dark:border-red-900/60 rounded-xl mb-6">
            <Trash2 className="w-6 h-6 shrink-0 mt-0.5 text-red-600" />
            <div className="text-sm text-red-900 dark:text-red-100">
              <p className="font-semibold mb-1 text-base">
                {t('budgets.deleteSubQuestion', {
                  name: target?.categoryName || target?.name || '',
                })}
              </p>
              <p className="text-red-700 dark:text-red-300 text-xs leading-relaxed mt-2">
                {target?.scope === 'INDEPENDENT_CATEGORY'
                  ? t('budgets.independentDeleteDescription')
                  : t('budgets.deleteSubDescription', {
                      amount: formatCurrency(target?.totalAmount ?? 0),
                    })}
              </p>
            </div>
          </div>
          {actionError && <p role="alert" className="mb-3 text-sm text-red-600 dark:text-red-400">{actionError}</p>}
          <div className="flex justify-end gap-3 pt-2 border-t border-neutral-100 dark:border-neutral-700">
            <Button variant="secondary" disabled={isProcessing} onClick={onDeleteSubBudgetClose}>
              {t('common.cancel')}
            </Button>
            <Button
              variant="primary"
              className="bg-red-600 hover:bg-red-700 focus:ring-red-500 border-none shadow-sm shadow-red-600/20"
              isLoading={isProcessing}
              onClick={onConfirmDeleteSubBudget}
            >
              {t('budgets.deleteSubButton')}
            </Button>
          </div>
        </div>
      </Modal>
    </>
  );
}

interface DeleteOptionProps {
  checked: boolean;
  title: string;
  description: string;
  onChange: () => void;
}

function DeleteOption({ checked, title, description, onChange }: DeleteOptionProps) {
  return (
    <label className={`flex items-start gap-3 p-3 rounded-lg border cursor-pointer transition-colors ${checked ? 'bg-white dark:bg-red-950/40 border-red-300 dark:border-red-700 shadow-sm' : 'border-transparent hover:bg-red-100/50 dark:hover:bg-red-950/40'}`}>
      <input
        type="radio"
        name="cascade"
        className="mt-1 accent-red-600 w-4 h-4"
        checked={checked}
        onChange={onChange}
      />
      <span>
        <span className="font-medium block">{title}</span>
        <span className="text-xs opacity-80 block">{description}</span>
      </span>
    </label>
  );
}
