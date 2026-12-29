import apiClient from './apiClient';
import type {
  RadarExclusionActionResponse,
  RadarMarkReadResponse,
  RadarNotificationDetail,
  RadarNotificationPageResponse,
  RadarPatternActionResponse,
  RadarPatternPreferencesList,
  RadarPreferencesResponse,
  UpdateRadarPreferencesRequest,
} from '../types/radar.types';

const BASE = '/insights/radar';

export const radarApi = {
  getPreferences: async (signal?: AbortSignal): Promise<RadarPreferencesResponse> => {
    const response = await apiClient.get<RadarPreferencesResponse>(`${BASE}/preferences`, { signal });
    return response.data;
  },

  updatePreferences: async (request: UpdateRadarPreferencesRequest): Promise<RadarPreferencesResponse> => {
    const response = await apiClient.patch<RadarPreferencesResponse>(`${BASE}/preferences`, request);
    return response.data;
  },

  listNotifications: async (
    cursor?: string | null,
    limit: number = 20,
    signal?: AbortSignal,
  ): Promise<RadarNotificationPageResponse> => {
    const params: Record<string, string | number> = { limit };
    if (cursor) params.cursor = cursor;
    const response = await apiClient.get<RadarNotificationPageResponse>(`${BASE}/notifications`, { params, signal });
    return response.data;
  },

  getNotificationDetail: async (
    id: string,
    page: number = 0,
    size: number = 25,
    signal?: AbortSignal,
  ): Promise<RadarNotificationDetail> => {
    const response = await apiClient.get<RadarNotificationDetail>(`${BASE}/notifications/${id}`, {
      params: { page, size },
      signal,
    });
    return response.data;
  },

  markRead: async (id: string): Promise<RadarMarkReadResponse> => {
    const response = await apiClient.put<RadarMarkReadResponse>(`${BASE}/notifications/${id}/read`);
    return response.data;
  },

  getPatternPreferences: async (signal?: AbortSignal): Promise<RadarPatternPreferencesList> => {
    const response = await apiClient.get<RadarPatternPreferencesList>(`${BASE}/patterns/preferences`, { signal });
    return response.data;
  },

  mutePattern: async (patternId: string, expectedVersion?: number): Promise<RadarPatternActionResponse> => {
    const response = await apiClient.put<RadarPatternActionResponse>(
      `${BASE}/patterns/${encodeURIComponent(patternId)}/muted`,
      expectedVersion !== undefined ? { expectedVersion } : {},
    );
    return response.data;
  },

  unmutePattern: async (patternId: string, expectedVersion?: number): Promise<RadarPatternActionResponse> => {
    const params = expectedVersion !== undefined ? { expectedVersion } : undefined;
    const response = await apiClient.delete<RadarPatternActionResponse>(
      `${BASE}/patterns/${encodeURIComponent(patternId)}/muted`,
      { params },
    );
    return response.data;
  },

  markNecessary: async (patternId: string, expectedVersion?: number): Promise<RadarPatternActionResponse> => {
    const response = await apiClient.put<RadarPatternActionResponse>(
      `${BASE}/patterns/${encodeURIComponent(patternId)}/necessary`,
      expectedVersion !== undefined ? { expectedVersion } : {},
    );
    return response.data;
  },

  unmarkNecessary: async (patternId: string, expectedVersion?: number): Promise<RadarPatternActionResponse> => {
    const params = expectedVersion !== undefined ? { expectedVersion } : undefined;
    const response = await apiClient.delete<RadarPatternActionResponse>(
      `${BASE}/patterns/${encodeURIComponent(patternId)}/necessary`,
      { params },
    );
    return response.data;
  },

  addExclusion: async (patternId: string, memberId: string): Promise<RadarExclusionActionResponse> => {
    const response = await apiClient.put<RadarExclusionActionResponse>(
      `${BASE}/patterns/${encodeURIComponent(patternId)}/exclusions/${encodeURIComponent(memberId)}`,
    );
    return response.data;
  },

  removeExclusion: async (patternId: string, memberId: string): Promise<RadarExclusionActionResponse> => {
    const response = await apiClient.delete<RadarExclusionActionResponse>(
      `${BASE}/patterns/${encodeURIComponent(patternId)}/exclusions/${encodeURIComponent(memberId)}`,
    );
    return response.data;
  },
};
