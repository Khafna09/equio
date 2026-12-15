import { useEffect, useState } from 'react';
import axios from 'axios';
import { keepPreviousData, useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { radarApi } from '../api/radar.api';
import { invalidateDomains, privateQueryKey, queryKeys, queryStaleTimes } from '../api/queryCache';
import { useAuth } from '../contexts/authContextValue';
import { isSpendingRadarEnabled } from '../features/insights/radarFlag';
import type {
  RadarNotificationDetail,
  RadarNotificationPageResponse,
  RadarPatternPreferencesList,
  RadarPreferencesResponse,
  UpdateRadarPreferencesRequest,
} from '../types/radar.types';

function isFeatureForbidden(error: unknown): boolean {
  return axios.isAxiosError(error) && error.response?.status === 403;
}

function useDocumentVisible(): boolean {
  const [visible, setVisible] = useState(() =>
    typeof document === 'undefined' ? true : document.visibilityState !== 'hidden');

  useEffect(() => {
    if (typeof document === 'undefined') return;
    const handleVisibility = () => setVisible(document.visibilityState !== 'hidden');
    document.addEventListener('visibilitychange', handleVisibility);
    return () => document.removeEventListener('visibilitychange', handleVisibility);
  }, []);

  return visible;
}

export function useRadarPreferences(enabledOverride = true) {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const flagEnabled = isSpendingRadarEnabled() && enabledOverride;

  const query = useQuery<RadarPreferencesResponse>({
    queryKey: privateQueryKey(user?.id, queryKeys.radar.preferences),
    enabled: flagEnabled && Boolean(user),
    queryFn: ({ signal }) => radarApi.getPreferences(signal),
    staleTime: queryStaleTimes.profile,
    retry: (count, error) => !isFeatureForbidden(error) && count < 1,
    placeholderData: (previous, currentQuery) =>
      currentQuery?.queryKey[2] === user?.id ? keepPreviousData(previous) : undefined,
  });

  const updateMutation = useMutation({
    mutationFn: (request: UpdateRadarPreferencesRequest) => radarApi.updatePreferences(request),
    onSuccess: (updated) => {
      queryClient.setQueryData(privateQueryKey(user?.id, queryKeys.radar.preferences), updated);
      void invalidateDomains(queryClient, ['radar']);
    },
  });

  return {
    preferences: query.data ?? null,
    isLoading: query.isLoading,
    isFetching: query.isFetching,
    isUnavailable: !flagEnabled || isFeatureForbidden(query.error),
    error: query.error && !isFeatureForbidden(query.error) ? query.error : null,
    refetch: query.refetch,
    updatePreferences: updateMutation.mutateAsync,
    isUpdating: updateMutation.isPending,
  };
}

export function useRadarNotifications(enabledOverride = true) {
  const { user } = useAuth();
  const isVisible = useDocumentVisible();
  const flagEnabled = isSpendingRadarEnabled() && enabledOverride;

  const query = useInfiniteQuery<RadarNotificationPageResponse>({
    queryKey: privateQueryKey(user?.id, queryKeys.radar.notifications),
    enabled: flagEnabled && Boolean(user),
    initialPageParam: null as string | null,
    getNextPageParam: (lastPage) => lastPage.nextCursor ?? undefined,
    queryFn: ({ pageParam, signal }) =>
      radarApi.listNotifications(typeof pageParam === 'string' ? pageParam : null, 20, signal),
    staleTime: queryStaleTimes.financial,
    refetchOnWindowFocus: true,
    refetchInterval: isVisible ? 60_000 : false,
    retry: (count, error) => !isFeatureForbidden(error) && count < 1,
  });

  const pages = query.data?.pages ?? [];
  const items = pages.flatMap((page) => page.items);
  const unreadCount = pages[0]?.unreadCount ?? 0;

  return {
    items,
    unreadCount,
    hasNextPage: Boolean(query.hasNextPage),
    isFetchingNextPage: query.isFetchingNextPage,
    fetchNextPage: query.fetchNextPage,
    isLoading: query.isLoading,
    isFetching: query.isFetching,
    isUnavailable: !flagEnabled || isFeatureForbidden(query.error),
    error: query.error && !isFeatureForbidden(query.error) ? query.error : null,
    refetch: query.refetch,
  };
}

export function useRadarNotificationDetail(notificationId: string | null, page: number) {
  const { user } = useAuth();
  const flagEnabled = isSpendingRadarEnabled();

  const query = useQuery<RadarNotificationDetail>({
    queryKey: privateQueryKey(user?.id, queryKeys.radar.detail(notificationId, page)),
    enabled: flagEnabled && Boolean(user) && Boolean(notificationId),
    queryFn: ({ signal }) => radarApi.getNotificationDetail(notificationId as string, page, 25, signal),
    staleTime: queryStaleTimes.financial,
    placeholderData: (previous, currentQuery) =>
      currentQuery?.queryKey[2] === user?.id && previous?.id === notificationId
        ? keepPreviousData(previous)
        : undefined,
  });

  return {
    detail: query.data ?? null,
    isLoading: query.isLoading,
    isFetching: query.isFetching,
    error: query.error ?? null,
    refetch: query.refetch,
  };
}

export function useRadarPatternPreferences(enabledOverride = true) {
  const { user } = useAuth();
  const flagEnabled = isSpendingRadarEnabled() && enabledOverride;

  const query = useQuery<RadarPatternPreferencesList>({
    queryKey: privateQueryKey(user?.id, queryKeys.radar.patternPreferences),
    enabled: flagEnabled && Boolean(user),
    queryFn: ({ signal }) => radarApi.getPatternPreferences(signal),
    staleTime: queryStaleTimes.financial,
    retry: (count, error) => !isFeatureForbidden(error) && count < 1,
  });

  return {
    data: query.data ?? null,
    isLoading: query.isLoading,
    isUnavailable: !flagEnabled || isFeatureForbidden(query.error),
    error: query.error && !isFeatureForbidden(query.error) ? query.error : null,
    refetch: query.refetch,
  };
}

export function useRadarActions() {
  const queryClient = useQueryClient();

  const invalidate = () => invalidateDomains(queryClient, ['radar']);

  const markReadMutation = useMutation({
    mutationFn: (id: string) => radarApi.markRead(id),
    onSuccess: invalidate,
  });

  const muteMutation = useMutation({
    mutationFn: ({ patternId, expectedVersion }: { patternId: string; expectedVersion?: number }) =>
      radarApi.mutePattern(patternId, expectedVersion),
    onSuccess: invalidate,
  });

  const unmuteMutation = useMutation({
    mutationFn: ({ patternId, expectedVersion }: { patternId: string; expectedVersion?: number }) =>
      radarApi.unmutePattern(patternId, expectedVersion),
    onSuccess: invalidate,
  });

  const markNecessaryMutation = useMutation({
    mutationFn: ({ patternId, expectedVersion }: { patternId: string; expectedVersion?: number }) =>
      radarApi.markNecessary(patternId, expectedVersion),
    onSuccess: invalidate,
  });

  const unmarkNecessaryMutation = useMutation({
    mutationFn: ({ patternId, expectedVersion }: { patternId: string; expectedVersion?: number }) =>
      radarApi.unmarkNecessary(patternId, expectedVersion),
    onSuccess: invalidate,
  });

  const addExclusionMutation = useMutation({
    mutationFn: ({ patternId, memberId }: { patternId: string; memberId: string }) =>
      radarApi.addExclusion(patternId, memberId),
    onSuccess: invalidate,
  });

  const removeExclusionMutation = useMutation({
    mutationFn: ({ patternId, memberId }: { patternId: string; memberId: string }) =>
      radarApi.removeExclusion(patternId, memberId),
    onSuccess: invalidate,
  });

  return {
    markRead: markReadMutation.mutateAsync,
    mutePattern: muteMutation.mutateAsync,
    unmutePattern: unmuteMutation.mutateAsync,
    markNecessary: markNecessaryMutation.mutateAsync,
    unmarkNecessary: unmarkNecessaryMutation.mutateAsync,
    addExclusion: addExclusionMutation.mutateAsync,
    removeExclusion: removeExclusionMutation.mutateAsync,
    isMutating:
      muteMutation.isPending ||
      unmuteMutation.isPending ||
      markNecessaryMutation.isPending ||
      unmarkNecessaryMutation.isPending ||
      addExclusionMutation.isPending ||
      removeExclusionMutation.isPending,
  };
}
