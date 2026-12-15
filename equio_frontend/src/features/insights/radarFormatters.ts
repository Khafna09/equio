import { format, isValid, parseISO } from 'date-fns';
import { enUS, es } from 'date-fns/locale';
import type { RadarEvidenceType, RadarLimitSource } from '../../types/radar.types';

export function isValidIanaTimezone(value: string | null | undefined): boolean {
  if (!value) return false;
  const trimmed = value.trim();
  if (trimmed.length < 3 || trimmed.length > 64) return false;
  if (trimmed !== 'UTC' && trimmed !== 'Etc/UTC' && !trimmed.includes('/')) return false;
  try {
    Intl.DateTimeFormat(undefined, { timeZone: trimmed });
    return true;
  } catch {
    return false;
  }
}

export function detectBrowserTimezone(): string {
  try {
    const detected = Intl.DateTimeFormat().resolvedOptions().timeZone;
    return isValidIanaTimezone(detected) ? detected : '';
  } catch {
    return '';
  }
}

export function formatRadarLocalDate(isoDate: string, language: 'es' | 'en'): string {
  const parsed = parseISO(isoDate);
  if (!isValid(parsed)) return isoDate;
  const locale = language === 'en' ? enUS : es;
  return format(parsed, language === 'en' ? 'MMM d, yyyy' : "d 'de' MMM yyyy", { locale });
}

export function formatRadarDateRange(start: string, end: string, language: 'es' | 'en'): string {
  return `${formatRadarLocalDate(start, language)} – ${formatRadarLocalDate(end, language)}`;
}

export interface HeadlineDescriptor {
  key: string;
  params: Record<string, string | number>;
}

export function selectRadarHeadline(params: {
  evidenceType: RadarEvidenceType;
  displayLabel: string;
  limitSource: RadarLimitSource;
  limitFormatted?: string;
  count: number;
  subtotalFormatted: string;
}): HeadlineDescriptor {
  const cleanLabel = params.displayLabel.trim();
  const hasLimit = params.limitSource === 'PERSONAL' && Boolean(params.limitFormatted);

  if (params.evidenceType === 'CATEGORY') {
    if (!cleanLabel) {
      return hasLimit
        ? {
            key: 'radar.headline.categoryNeutralWithLimit',
            params: {
              count: params.count,
              limit: params.limitFormatted ?? '',
              subtotal: params.subtotalFormatted,
            },
          }
        : {
            key: 'radar.headline.categoryNeutralFrequent',
            params: { count: params.count, subtotal: params.subtotalFormatted },
          };
    }
    return hasLimit
      ? {
          key: 'radar.headline.categoryWithLimit',
          params: {
            count: params.count,
            limit: params.limitFormatted ?? '',
            category: cleanLabel,
            subtotal: params.subtotalFormatted,
          },
        }
      : {
          key: 'radar.headline.categoryFrequent',
          params: { count: params.count, category: cleanLabel, subtotal: params.subtotalFormatted },
        };
  }

  if (!cleanLabel) {
    return hasLimit
      ? {
          key: 'radar.headline.noteNeutralWithLimit',
          params: {
            count: params.count,
            limit: params.limitFormatted ?? '',
            subtotal: params.subtotalFormatted,
          },
        }
      : {
          key: 'radar.headline.noteNeutralFrequent',
          params: { count: params.count, subtotal: params.subtotalFormatted },
        };
  }

  return hasLimit
    ? {
        key: 'radar.headline.noteWithLimit',
        params: {
          label: cleanLabel,
          count: params.count,
          limit: params.limitFormatted ?? '',
          subtotal: params.subtotalFormatted,
        },
      }
    : {
        key: 'radar.headline.noteFrequent',
        params: { label: cleanLabel, count: params.count, subtotal: params.subtotalFormatted },
      };
}

export function formatUnreadAriaBadge(count: number): string {
  return count > 9 ? '9+' : String(count);
}
