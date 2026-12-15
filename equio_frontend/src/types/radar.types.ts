export type RadarFrequency = 'WEEKLY' | 'BIWEEKLY' | 'MONTHLY' | 'DISABLED';
export type RadarEvidenceType = 'NOTE' | 'CATEGORY';
export type RadarLimitSource = 'PERSONAL' | 'NONE';
export type RadarNotificationStatus = 'ACTIVE' | 'CORRECTED' | 'WITHDRAWN';
export type RadarExclusionScope = 'VARIANT' | 'MOVEMENT';
export type RadarInclusionReason =
  | 'WITHIN_PERSONAL_LIMIT'
  | 'FREQUENT_GROUP_REFERENCE'
  | 'ABOVE_PERSONAL_LIMIT'
  | 'USER_EXCLUDED';

export interface RadarPreferencesResponse {
  frequency: RadarFrequency;
  timezone: string;
  profileCurrency: string;
  maxAmount: number | null;
  maxAmountCurrency: string | null;
  limitCurrencyMismatch: boolean;
  jevAvailable: boolean;
  jevConsentEnabled: boolean;
  nextRunAt: string | null;
  nextLogicalDate: string | null;
  version: number;
}

export interface UpdateRadarPreferencesRequest {
  frequency?: RadarFrequency;
  timezone?: string;
  maxAmount?: number;
  maxAmountCurrency?: string;
  clearMaxAmount?: boolean;
  jevConsentEnabled?: boolean;
  expectedVersion?: number;
}

export interface RadarNotificationSummary {
  id: string;
  logicalPeriodDate: string;
  windowStart: string;
  windowEnd: string;
  patternId: string;
  evidenceType: RadarEvidenceType;
  displayLabel: string;
  includedCount: number;
  includedSubtotal: number;
  totalCount: number;
  totalAmount: number;
  currency: string;
  limitAmount: number | null;
  limitSource: RadarLimitSource;
  status: RadarNotificationStatus;
  readAt: string | null;
  createdAt: string;
  version: number;
}

export interface RadarNotificationPageResponse {
  items: RadarNotificationSummary[];
  unreadCount: number;
  nextCursor: string | null;
}

export interface RadarComparison {
  delta: number;
  previousSubtotal: number;
  previousPeriodStart: string;
  previousPeriodEnd: string;
}

export interface RadarMovementRow {
  movementId: number;
  memberId: string;
  date: string;
  amount: number;
  description: string | null;
  categoryName: string | null;
  included: boolean;
  reason: RadarInclusionReason;
  canExcludeByVariant: boolean;
  canExcludeIndividually: boolean;
}

export interface RadarNotificationDetail {
  id: string;
  logicalPeriodDate: string;
  windowStart: string;
  windowEnd: string;
  patternId: string;
  evidenceType: RadarEvidenceType;
  displayLabel: string;
  currency: string;
  limitAmount: number | null;
  limitSource: RadarLimitSource;
  includedCount: number;
  includedSubtotal: number;
  totalCount: number;
  totalAmount: number;
  distinctDates: number;
  spanDays: number;
  comparison: RadarComparison | null;
  annualScenario: number | null;
  status: RadarNotificationStatus;
  readAt: string | null;
  muted: boolean;
  necessary: boolean;
  version: number;
  page: number;
  size: number;
  hasMoreItems: boolean;
  items: RadarMovementRow[];
}

export interface RadarMarkReadResponse {
  id: string;
  readAt: string;
}

export interface RadarPatternPreferenceItem {
  patternId: string;
  evidenceType: RadarEvidenceType;
  displayLabel: string | null;
  labelAvailable: boolean;
  updatedAt: string;
  version: number;
}

export interface RadarExclusionPreferenceItem {
  patternId: string;
  patternLabel: string;
  memberId: string;
  scope: RadarExclusionScope;
  memberLabel: string | null;
  labelAvailable: boolean;
  createdAt: string;
}

export interface RadarPatternPreferencesList {
  muted: RadarPatternPreferenceItem[];
  necessary: RadarPatternPreferenceItem[];
  exclusions: RadarExclusionPreferenceItem[];
}

export interface RadarPatternActionResponse {
  patternId: string;
  active: boolean;
  version: number;
}

export interface RadarExclusionActionResponse {
  patternId: string;
  memberId: string;
  scope: RadarExclusionScope;
  excluded: boolean;
}
