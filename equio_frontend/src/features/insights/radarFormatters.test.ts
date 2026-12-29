import { describe, expect, it } from 'vitest';
import {
  formatRadarDateRange,
  formatUnreadAriaBadge,
  isValidIanaTimezone,
  selectRadarHeadline,
} from './radarFormatters';

describe('radarFormatters', () => {
  it('validates canonical IANA timezones and rejects short abbreviations', () => {
    expect(isValidIanaTimezone('America/Lima')).toBe(true);
    expect(isValidIanaTimezone('UTC')).toBe(true);
    expect(isValidIanaTimezone('Etc/UTC')).toBe(true);
    expect(isValidIanaTimezone('EST')).toBe(false);
    expect(isValidIanaTimezone('')).toBe(false);
    expect(isValidIanaTimezone('Not/A_Real_Zone')).toBe(false);
  });

  it('selects accurate ES/EN headline keys for note, category-only, limited, and frequent groups', () => {
    const noteLimit = selectRadarHeadline({
      evidenceType: 'NOTE',
      displayLabel: 'Café',
      limitSource: 'PERSONAL',
      limitFormatted: 'S/ 10.00',
      count: 6,
      subtotalFormatted: 'S/ 60.00',
    });
    expect(noteLimit.key).toBe('radar.headline.noteWithLimit');
    expect(noteLimit.params).toEqual({
      label: 'Café',
      count: 6,
      limit: 'S/ 10.00',
      subtotal: 'S/ 60.00',
    });

    const categoryNoLimit = selectRadarHeadline({
      evidenceType: 'CATEGORY',
      displayLabel: 'Transporte',
      limitSource: 'NONE',
      count: 6,
      subtotalFormatted: 'S/ 63.00',
    });
    expect(categoryNoLimit.key).toBe('radar.headline.categoryFrequent');
    expect(categoryNoLimit.params).toEqual({
      count: 6,
      category: 'Transporte',
      subtotal: 'S/ 63.00',
    });

    const neutralNote = selectRadarHeadline({
      evidenceType: 'NOTE',
      displayLabel: '   ',
      limitSource: 'NONE',
      count: 5,
      subtotalFormatted: 'S/ 45.00',
    });
    expect(neutralNote.key).toBe('radar.headline.noteNeutralFrequent');
  });

  it('formats unread badge caps and local date ranges without throwing', () => {
    expect(formatUnreadAriaBadge(1)).toBe('1');
    expect(formatUnreadAriaBadge(9)).toBe('9');
    expect(formatUnreadAriaBadge(12)).toBe('9+');
    expect(formatRadarDateRange('2026-11-01', '2026-11-30', 'es')).toContain('2026');
    expect(formatRadarDateRange('2026-11-01', '2026-11-30', 'en')).toContain('Nov');
  });
});
