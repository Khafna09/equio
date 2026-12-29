package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.dto.RadarDtos;
import com.equio.backend.insights.infrastructure.RadarMetrics;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.exceptions.BusinessConflictException;
import com.equio.backend.shared.exceptions.ForbiddenException;
import com.equio.backend.shared.security.FinancialConcurrencyGuard;
import com.equio.backend.shared.security.RlsContext;
import com.equio.backend.transactions.services.CategoryLookupService;
import com.equio.backend.transactions.services.MovementQueryService;
import com.equio.backend.users.services.ProfilePreferencesService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpendingRadarServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");

    private SpendingRadarRepository repository;
    private RadarProperties properties;
    private ProfilePreferencesService profilePreferencesService;
    private MovementQueryService movementQueryService;
    private CategoryLookupService categoryLookupService;
    private RadarInvalidationListener invalidationListener;
    private SpendingRadarService service;

    @BeforeEach
    void setUp() {
        repository = mock(SpendingRadarRepository.class);
        properties = new RadarProperties();
        properties.setApiEnabled(true);
        properties.setAllowedUserIds(List.of(10L));
        profilePreferencesService = mock(ProfilePreferencesService.class);
        movementQueryService = mock(MovementQueryService.class);
        categoryLookupService = mock(CategoryLookupService.class);
        invalidationListener = mock(RadarInvalidationListener.class);

        when(profilePreferencesService.findPreferences(anyLong()))
                .thenReturn(new ProfilePreferencesService.Preferences("es", "PEN"));

        service = new SpendingRadarService(
                repository,
                new RadarAccessPolicy(properties),
                profilePreferencesService,
                movementQueryService,
                categoryLookupService,
                invalidationListener,
                properties,
                new RadarMetrics(new SimpleMeterRegistry()),
                mock(RlsContext.class),
                mock(FinancialConcurrencyGuard.class),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void enforcesFeatureFlagAndPilotAllowlistWith403() {
        properties.setApiEnabled(false);
        assertThrows(ForbiddenException.class, () -> service.getPreferences(10L));

        properties.setApiEnabled(true);
        properties.setAllowedUserIds(List.of());
        assertThrows(ForbiddenException.class, () -> service.getPreferences(10L));
        properties.setAllowedUserIds(List.of(99L));
        assertThrows(ForbiddenException.class, () -> service.getPreferences(10L));

        when(repository.findPreferences(99L)).thenReturn(Optional.empty());
        var allowed = service.getPreferences(99L);
        assertEquals(RadarTypes.RadarFrequency.DISABLED, allowed.frequency());
    }

    @Test
    void detectsLimitCurrencyMismatchAndRejectsStalePreferenceUpdates() {
        var existing = new SpendingRadarRepository.PreferencesRow(
                10L, RadarTypes.RadarFrequency.BIWEEKLY, "America/Lima", LocalDate.of(2026, 12, 14),
                new BigDecimal("10.00"), "USD", false, null, NOW.plusSeconds(86400),
                LocalDate.of(2026, 12, 27), null, 3L);
        when(repository.findPreferences(10L)).thenReturn(Optional.of(existing));

        var response = service.getPreferences(10L);
        assertTrue(response.limitCurrencyMismatch());
        assertEquals("USD", response.maxAmountCurrency());
        assertEquals("PEN", response.profileCurrency());

        assertThrows(BusinessConflictException.class, () -> service.updatePreferences(
                10L,
                new RadarDtos.UpdateRadarPreferencesRequest(
                        RadarTypes.RadarFrequency.WEEKLY, "America/Lima", null, null, null, null, 2L)));
    }

    @Test
    void disablingRadarCancelsScheduleIndexImmediately() {
        var existing = new SpendingRadarRepository.PreferencesRow(
                10L, RadarTypes.RadarFrequency.BIWEEKLY, "America/Lima", LocalDate.of(2026, 12, 14),
                null, null, false, null, NOW.plusSeconds(86400), LocalDate.of(2026, 12, 27), null, 1L);
        var disabled = new SpendingRadarRepository.PreferencesRow(
                10L, RadarTypes.RadarFrequency.DISABLED, "America/Lima", null,
                null, null, false, null, null, null, null, 2L);

        when(repository.findPreferences(10L)).thenReturn(Optional.of(existing), Optional.of(disabled));
        when(repository.updatePreferencesOptimistic(any(), eq(1L), eq(NOW))).thenReturn(true);

        var res = service.updatePreferences(10L, new RadarDtos.UpdateRadarPreferencesRequest(
                RadarTypes.RadarFrequency.DISABLED, null, null, null, null, null, 1L));
        assertEquals(RadarTypes.RadarFrequency.DISABLED, res.frequency());
        assertNull(res.nextRunAt());
        verify(repository).upsertScheduleIndex(10L, false, null);
    }

    @Test
    void hydratesLiveCategoryLabelsAndFallsBackNeutrallyWhenEvidenceDisappears() {
        String pCat = "v1_" + "c".repeat(64);
        String pDeletedNote = "v1_" + "d".repeat(64);
        when(categoryLookupService.findByUser(10L))
                .thenReturn(List.of(new CategoryLookupService.CategorySnapshot(5L, "Transporte Urbano", "#000000", "bus")));
        when(repository.findAllPatternStates(10L)).thenReturn(List.of(
                new SpendingRadarRepository.PatternStateRow(10L, pCat, RadarTypes.EvidenceType.CATEGORY, 5L,
                        "Old Name", true, NOW, false, null, null, null, null, null, null, 1L, NOW),
                new SpendingRadarRepository.PatternStateRow(10L, pDeletedNote, RadarTypes.EvidenceType.NOTE, null,
                        null, true, NOW, false, null, null, null, null, null, null, 1L, NOW)
        ));
        when(repository.findExclusions(10L)).thenReturn(List.of());

        var prefs = service.getPatternPreferences(10L);
        assertEquals(2, prefs.muted().size());
        assertEquals("Transporte Urbano", prefs.muted().get(0).displayLabel());
        assertTrue(prefs.muted().get(0).labelAvailable());
        assertNull(prefs.muted().get(1).displayLabel());
        assertFalse(prefs.muted().get(1).labelAvailable());
    }
}
