import { useState } from 'react';
import { AlertTriangle, Check, RotateCcw } from 'lucide-react';
import { Button } from '../../components/ui/Button';
import { Input } from '../../components/ui/Input';
import { Select } from '../../components/ui/Select';
import { useI18n } from '../../i18n/i18nContextValue';
import { getApiErrorMessage } from '../../utils/apiError';
import { formatCurrency } from '../../utils/formatCurrency';
import { MAX_MONEY_AMOUNT, parsePositiveMoney } from '../../utils/moneyInput';
import {
  useRadarActions,
  useRadarPatternPreferences,
  useRadarPreferences,
} from '../../hooks/useSpendingRadar';
import { isSpendingRadarEnabled } from './radarFlag';
import { RadarPreview } from './RadarPreview';
import {
  detectBrowserTimezone,
  formatRadarLocalDate,
  isValidIanaTimezone,
} from './radarFormatters';
import type { RadarFrequency, UpdateRadarPreferencesRequest } from '../../types/radar.types';

export function RadarSettingsSection() {
  const { t, language } = useI18n();
  const flagEnabled = isSpendingRadarEnabled();
  const {
    preferences,
    isLoading,
    isUnavailable,
    error,
    refetch,
    updatePreferences,
    isUpdating,
  } = useRadarPreferences(flagEnabled);
  const patternPrefs = useRadarPatternPreferences(flagEnabled && !isUnavailable);
  const actions = useRadarActions();

  const [timezoneDraft, setTimezoneDraft] = useState<string | null>(null);
  const [maxAmountDraft, setMaxAmountDraft] = useState<string | null>(null);
  const [localError, setLocalError] = useState<string | null>(null);
  const [lastFailedRequest, setLastFailedRequest] = useState<UpdateRadarPreferencesRequest | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  if (!flagEnabled || isUnavailable) {
    return null;
  }

  if (isLoading && !preferences) {
    return (
      <div className="p-4 rounded-xl border border-neutral-200 dark:border-neutral-700 text-sm text-neutral-500">
        {t('common.loading')}
      </div>
    );
  }

  if (error && !preferences) {
    return (
      <div role="alert" className="p-4 rounded-xl border border-rose-200 dark:border-rose-800 bg-rose-50 dark:bg-rose-950/30 space-y-2">
        <p className="text-sm text-rose-700 dark:text-rose-200">
          {getApiErrorMessage(error, t('radar.errors.loadFailed'), t)}
        </p>
        <Button type="button" variant="outline" size="sm" onClick={() => void refetch()}>
          {t('common.retry')}
        </Button>
      </div>
    );
  }

  if (!preferences) {
    return null;
  }

  const detectedTz = detectBrowserTimezone();
  const effectiveTimezone = timezoneDraft ?? (preferences.timezone || detectedTz);
  const effectiveMaxAmount = maxAmountDraft ?? (preferences.maxAmount !== null ? String(preferences.maxAmount) : '');

  const submitPatch = async (payload: UpdateRadarPreferencesRequest, successKey: string) => {
    setLocalError(null);
    setStatusMessage(null);
    setLastFailedRequest(null);
    try {
      await updatePreferences({
        ...payload,
        expectedVersion: preferences.version,
      });
      setStatusMessage(t(successKey));
    } catch (err: unknown) {
      setLocalError(getApiErrorMessage(err, t('radar.errors.savePreferencesFailed'), t));
      setLastFailedRequest(payload);
    }
  };

  const handleFrequencyChange = (value: string) => {
    const freq = value as RadarFrequency;
    if (freq !== 'DISABLED' && !isValidIanaTimezone(effectiveTimezone)) {
      setLocalError(t('radar.settings.timezoneRequiredError'));
      return;
    }
    void submitPatch(
      {
        frequency: freq,
        timezone: freq !== 'DISABLED' ? effectiveTimezone.trim() : undefined,
      },
      freq === 'DISABLED' ? 'radar.settings.disabledSaved' : 'radar.settings.saved',
    );
  };

  const handleSaveTimezone = () => {
    const trimmed = effectiveTimezone.trim();
    if (!isValidIanaTimezone(trimmed)) {
      setLocalError(t('radar.settings.timezoneInvalidError'));
      return;
    }
    void submitPatch({ timezone: trimmed }, 'radar.settings.saved').then(() => {
      setTimezoneDraft(null);
    });
  };

  const handleSaveMaxAmount = () => {
    const parsed = parsePositiveMoney(effectiveMaxAmount);
    if (parsed === null || parsed > MAX_MONEY_AMOUNT) {
      setLocalError(t('common.invalidAmount'));
      return;
    }
    void submitPatch(
      { maxAmount: parsed, maxAmountCurrency: preferences.profileCurrency },
      'radar.settings.saved',
    ).then(() => {
      setMaxAmountDraft(null);
    });
  };

  const handleClearMaxAmount = () => {
    void submitPatch({ clearMaxAmount: true }, 'radar.settings.limitCleared').then(() => {
      setMaxAmountDraft(null);
    });
  };

  const handleToggleJevConsent = () => {
    void submitPatch(
      { jevConsentEnabled: !preferences.jevConsentEnabled },
      'radar.settings.saved',
    );
  };

  const handleRestoreAction = async (action: () => Promise<unknown>, successKey: string) => {
    setLocalError(null);
    setStatusMessage(null);
    try {
      await action();
      setStatusMessage(t(successKey));
    } catch (err: unknown) {
      setLocalError(getApiErrorMessage(err, t('radar.errors.actionFailed'), t));
    }
  };

  const frequencyOptions: Array<{ value: RadarFrequency; label: string }> = [
    { value: 'BIWEEKLY', label: t('radar.settings.freqBiweekly') },
    { value: 'WEEKLY', label: t('radar.settings.freqWeekly') },
    { value: 'MONTHLY', label: t('radar.settings.freqMonthly') },
    { value: 'DISABLED', label: t('radar.settings.freqDisabled') },
  ];

  const mutedList = patternPrefs.data?.muted ?? [];
  const necessaryList = patternPrefs.data?.necessary ?? [];
  const exclusionsList = patternPrefs.data?.exclusions ?? [];

  return (
    <div className="space-y-4 rounded-2xl border border-neutral-200 dark:border-neutral-700 bg-white dark:bg-neutral-900 p-5">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="space-y-1">
          <p className="font-semibold text-neutral-900 dark:text-white">
            {t('radar.settings.title')}
          </p>
          <p className="text-sm text-neutral-500 dark:text-neutral-400">
            {t('radar.settings.subtitle')}
          </p>
        </div>
        <div className="w-full sm:w-64 shrink-0">
          <Select
            ariaLabel={t('radar.settings.frequencyAriaLabel')}
            value={preferences.frequency}
            onChange={handleFrequencyChange}
            disabled={isUpdating}
            options={frequencyOptions}
          />
        </div>
      </div>

      {statusMessage && (
        <div
          role="status"
          aria-live="polite"
          className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-50 dark:bg-emerald-950/40 border border-emerald-200 dark:border-emerald-800 px-3 py-1.5 text-xs font-medium text-emerald-700 dark:text-emerald-300"
        >
          <Check className="w-3.5 h-3.5" aria-hidden="true" />
          {statusMessage}
        </div>
      )}

      {localError && (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-rose-50 dark:bg-rose-950/40 border border-rose-200 dark:border-rose-800 px-3 py-2 text-xs text-rose-700 dark:text-rose-200"
        >
          <span>{localError}</span>
          {lastFailedRequest && (
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={isUpdating}
              onClick={() => void submitPatch(lastFailedRequest, 'radar.settings.saved')}
            >
              {t('common.retry')}
            </Button>
          )}
        </div>
      )}

      {preferences.limitCurrencyMismatch && preferences.maxAmount !== null && preferences.maxAmountCurrency && (
        <div
          role="alert"
          className="rounded-xl border border-amber-300 dark:border-amber-700 bg-amber-50 dark:bg-amber-950/40 p-3.5 space-y-2 text-xs text-amber-900 dark:text-amber-100"
        >
          <div className="flex items-start gap-2">
            <AlertTriangle className="w-4 h-4 shrink-0 mt-0.5" aria-hidden="true" />
            <p>
              {t('radar.settings.currencyMismatchWarning', {
                limit: formatCurrency(preferences.maxAmount, preferences.maxAmountCurrency),
                savedCurrency: preferences.maxAmountCurrency,
                currentCurrency: preferences.profileCurrency,
              })}
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button
              type="button"
              variant="primary"
              size="sm"
              disabled={isUpdating}
              onClick={() =>
                void submitPatch(
                  {
                    maxAmount: preferences.maxAmount ?? undefined,
                    maxAmountCurrency: preferences.profileCurrency,
                  },
                  'radar.settings.saved',
                )
              }
            >
              {t('radar.settings.reconfirmInCurrency', { currency: preferences.profileCurrency })}
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={isUpdating}
              onClick={handleClearMaxAmount}
            >
              {t('radar.settings.backToAutomatic')}
            </Button>
          </div>
        </div>
      )}

      {/* Timezone (IANA) */}
      <div className="border-t border-neutral-100 dark:border-neutral-800 pt-4 space-y-2">
        <div className="flex flex-col sm:flex-row sm:items-end gap-3">
          <div className="flex-1">
            <Input
              label={t('radar.settings.timezoneLabel')}
              value={effectiveTimezone}
              onChange={(e) => setTimezoneDraft(e.target.value)}
              placeholder={t('radar.settings.timezonePlaceholder')}
              disabled={isUpdating}
            />
          </div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={isUpdating || effectiveTimezone.trim() === preferences.timezone}
            onClick={handleSaveTimezone}
          >
            {t('common.save')}
          </Button>
        </div>
        <p className="text-xs text-neutral-500 dark:text-neutral-400">
          {t('radar.settings.timezoneHint')}
        </p>
      </div>

      {/* Optional personal limit */}
      <div className="border-t border-neutral-100 dark:border-neutral-800 pt-4 space-y-2">
        <div className="flex flex-col sm:flex-row sm:items-end gap-3">
          <div className="flex-1">
            <Input
              label={t('radar.settings.maxAmountLabel', { currency: preferences.profileCurrency })}
              type="number"
              step="0.01"
              min="0.01"
              value={effectiveMaxAmount}
              onChange={(e) => setMaxAmountDraft(e.target.value)}
              placeholder={t('radar.settings.maxAmountPlaceholder')}
              disabled={isUpdating}
            />
          </div>
          <div className="flex items-center gap-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={isUpdating || !effectiveMaxAmount.trim()}
              onClick={handleSaveMaxAmount}
            >
              {t('common.save')}
            </Button>
            {preferences.maxAmount !== null && (
              <Button
                type="button"
                variant="ghost"
                size="sm"
                disabled={isUpdating}
                onClick={handleClearMaxAmount}
              >
                {t('radar.settings.backToAutomatic')}
              </Button>
            )}
          </div>
        </div>
        <p className="text-xs text-neutral-500 dark:text-neutral-400">
          {t('radar.settings.maxAmountHint')}
        </p>
      </div>

      {/* External semantic processing disclosure & consent */}
      <div className="border-t border-neutral-100 dark:border-neutral-800 pt-4 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div className="space-y-1">
          <p className="text-sm font-medium text-neutral-900 dark:text-white">
            {t('radar.settings.jevConsentTitle')}
          </p>
          <p className="text-xs text-neutral-500 dark:text-neutral-400">
            {preferences.jevAvailable
              ? t('radar.settings.jevConsentHint')
              : t('radar.settings.jevLocalOnlyNotice')}
          </p>
        </div>
        <Button
          type="button"
          variant={preferences.jevConsentEnabled ? 'primary' : 'outline'}
          size="sm"
          disabled={isUpdating || (!preferences.jevAvailable && !preferences.jevConsentEnabled)}
          onClick={handleToggleJevConsent}
          className="shrink-0"
        >
          {preferences.jevConsentEnabled
            ? t('radar.settings.jevEnabledLabel')
            : t(preferences.jevAvailable ? 'radar.settings.jevAllow' : 'radar.settings.jevLocalModeLabel')}
        </Button>
      </div>

      {import.meta.env.DEV && import.meta.env.VITE_RADAR_LOCAL_PREVIEW === 'true'
        && preferences.frequency !== 'DISABLED' && (
        <RadarPreview key={preferences.version} canUseJev={preferences.jevAvailable && preferences.jevConsentEnabled} />
      )}

      {/* Reversible preferences: Muted, Necessary, Exclusions */}
      {(mutedList.length > 0 || necessaryList.length > 0 || exclusionsList.length > 0) && (
        <div className="border-t border-neutral-100 dark:border-neutral-800 pt-4 space-y-4">
          {mutedList.length > 0 && (
            <div className="space-y-2">
              <h4 className="text-sm font-semibold text-neutral-900 dark:text-white">
                {t('radar.settings.mutedPatternsTitle')}
              </h4>
              <ul className="space-y-2">
                {mutedList.map((item) => (
                  <li
                    key={item.patternId}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-neutral-200 dark:border-neutral-800 px-3 py-2 text-xs"
                  >
                    <div className="min-w-0">
                      <p className="font-medium text-neutral-900 dark:text-white break-words">
                        {item.labelAvailable && item.displayLabel
                          ? item.displayLabel
                          : t('radar.settings.neutralPatternLabel')}
                      </p>
                      <p className="text-neutral-500 dark:text-neutral-400">
                        {formatRadarLocalDate(item.updatedAt, language)}
                      </p>
                    </div>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      disabled={actions.isMutating}
                      onClick={() =>
                        void handleRestoreAction(
                          () => actions.unmutePattern({ patternId: item.patternId, expectedVersion: item.version }),
                          'radar.actions.unmutedSuccess',
                        )
                      }
                      className="flex items-center gap-1"
                    >
                      <RotateCcw className="w-3 h-3" aria-hidden="true" />
                      {t('radar.actions.restore')}
                    </Button>
                  </li>
                ))}
              </ul>
            </div>
          )}

          {necessaryList.length > 0 && (
            <div className="space-y-2">
              <h4 className="text-sm font-semibold text-neutral-900 dark:text-white">
                {t('radar.settings.necessaryPatternsTitle')}
              </h4>
              <ul className="space-y-2">
                {necessaryList.map((item) => (
                  <li
                    key={item.patternId}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-neutral-200 dark:border-neutral-800 px-3 py-2 text-xs"
                  >
                    <div className="min-w-0">
                      <p className="font-medium text-neutral-900 dark:text-white break-words">
                        {item.labelAvailable && item.displayLabel
                          ? item.displayLabel
                          : t('radar.settings.neutralPatternLabel')}
                      </p>
                      <p className="text-neutral-500 dark:text-neutral-400">
                        {formatRadarLocalDate(item.updatedAt, language)}
                      </p>
                    </div>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      disabled={actions.isMutating}
                      onClick={() =>
                        void handleRestoreAction(
                          () => actions.unmarkNecessary({ patternId: item.patternId, expectedVersion: item.version }),
                          'radar.actions.necessaryUnmarked',
                        )
                      }
                      className="flex items-center gap-1"
                    >
                      <RotateCcw className="w-3 h-3" aria-hidden="true" />
                      {t('radar.actions.restore')}
                    </Button>
                  </li>
                ))}
              </ul>
            </div>
          )}

          {exclusionsList.length > 0 && (
            <div className="space-y-2">
              <h4 className="text-sm font-semibold text-neutral-900 dark:text-white">
                {t('radar.settings.exclusionsTitle')}
              </h4>
              <ul className="space-y-2">
                {exclusionsList.map((item) => (
                  <li
                    key={`${item.patternId}-${item.memberId}`}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-neutral-200 dark:border-neutral-800 px-3 py-2 text-xs"
                  >
                    <div className="min-w-0">
                      <p className="font-medium text-neutral-900 dark:text-white break-words">
                        {item.labelAvailable && item.memberLabel
                          ? item.memberLabel
                          : t('radar.settings.neutralExclusionLabel')}
                      </p>
                      <p className="text-neutral-500 dark:text-neutral-400">
                        {formatRadarLocalDate(item.createdAt, language)}
                      </p>
                    </div>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      disabled={actions.isMutating}
                      onClick={() =>
                        void handleRestoreAction(
                          () => actions.removeExclusion({ patternId: item.patternId, memberId: item.memberId }),
                          'radar.actions.separationRestored',
                        )
                      }
                      className="flex items-center gap-1"
                    >
                      <RotateCcw className="w-3 h-3" aria-hidden="true" />
                      {t('radar.actions.restore')}
                    </Button>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
