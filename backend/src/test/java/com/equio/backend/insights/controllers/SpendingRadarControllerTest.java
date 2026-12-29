package com.equio.backend.insights.controllers;

import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.dto.RadarDtos;
import com.equio.backend.insights.services.SpendingRadarService;
import com.equio.backend.shared.exceptions.BusinessConflictException;
import com.equio.backend.shared.exceptions.ForbiddenException;
import com.equio.backend.shared.exceptions.GlobalExceptionHandler;
import com.equio.backend.shared.exceptions.ResourceNotFoundException;
import com.equio.backend.users.entities.User;
import com.equio.backend.users.services.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SpendingRadarControllerTest {
    private static final String VALID_PATTERN_ID = "v1_" + "a".repeat(64);
    private static final String VALID_MEMBER_ID = "v1_" + "b".repeat(64);

    private SpendingRadarService radarService;
    private UserService userService;
    private MockMvc mockMvc;
    private UserDetails principal;

    @BeforeEach
    void setUp() {
        radarService = mock(SpendingRadarService.class);
        userService = mock(UserService.class);
        User user = new User();
        user.setId(42L);
        user.setEmail("pilot@equio.test");
        when(userService.requireAuthenticated("pilot@equio.test")).thenReturn(user);

        principal = org.springframework.security.core.userdetails.User
                .withUsername("pilot@equio.test").password("x").authorities("ROLE_USER").build();

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders.standaloneSetup(new SpendingRadarController(radarService, userService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setValidator(validator)
                .build();
        SecurityContextHolder.getContext().setAuthentication(auth());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsPreferencesWithNoStoreCacheControl() throws Exception {
        when(radarService.getPreferences(42L)).thenReturn(new RadarDtos.RadarPreferencesResponse(
                RadarTypes.RadarFrequency.BIWEEKLY, "America/Lima", "PEN",
                new BigDecimal("10.00"), "PEN", false, false, false,
                Instant.parse("2026-12-15T05:05:00Z"), LocalDate.of(2026, 12, 14), 1L));

        mockMvc.perform(get("/api/v1/insights/radar/preferences")
                        .principal(auth()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.frequency").value("BIWEEKLY"))
                .andExpect(jsonPath("$.timezone").value("America/Lima"))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void returns403WhenFeatureFlagDisabled() throws Exception {
        when(radarService.getPreferences(42L))
                .thenThrow(new ForbiddenException("RADAR_FEATURE_DISABLED", "Disabled"));

        mockMvc.perform(get("/api/v1/insights/radar/preferences")
                        .principal(auth()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("RADAR_FEATURE_DISABLED"));
    }

    @Test
    void returns409OnStalePreferencesVersionAnd404ForMissingNotification() throws Exception {
        when(radarService.updatePreferences(eq(42L), any()))
                .thenThrow(new BusinessConflictException("RADAR_PREFERENCES_STALE", "Stale version"));

        mockMvc.perform(patch("/api/v1/insights/radar/preferences")
                        .principal(auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"frequency\":\"WEEKLY\",\"timezone\":\"America/Lima\",\"expectedVersion\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RADAR_PREFERENCES_STALE"));

        UUID missingId = UUID.randomUUID();
        when(radarService.getNotificationDetail(42L, missingId, 0, 25))
                .thenThrow(new ResourceNotFoundException("Radar notification"));
        mockMvc.perform(get("/api/v1/insights/radar/notifications/" + missingId)
                        .principal(auth()))
                .andExpect(status().isNotFound());
    }

    @Test
    void supportsIdempotentReadMuteNecessaryAndExclusions() throws Exception {
        UUID notifId = UUID.randomUUID();
        Instant readAt = Instant.parse("2026-12-14T12:00:00Z");
        when(radarService.markNotificationRead(42L, notifId))
                .thenReturn(new RadarDtos.MarkReadResponse(notifId, readAt));
        when(radarService.setPatternMuted(42L, VALID_PATTERN_ID, true, 1L))
                .thenReturn(new RadarDtos.PatternActionResponse(VALID_PATTERN_ID, true, 2L));
        when(radarService.setPatternNecessary(42L, VALID_PATTERN_ID, true, null))
                .thenReturn(new RadarDtos.PatternActionResponse(VALID_PATTERN_ID, true, 3L));
        when(radarService.addExclusion(42L, VALID_PATTERN_ID, VALID_MEMBER_ID))
                .thenReturn(new RadarDtos.ExclusionActionResponse(VALID_PATTERN_ID, VALID_MEMBER_ID,
                        RadarTypes.ExclusionScope.VARIANT, true));

        mockMvc.perform(put("/api/v1/insights/radar/notifications/" + notifId + "/read").principal(auth()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.id").value(notifId.toString()));

        mockMvc.perform(put("/api/v1/insights/radar/patterns/" + VALID_PATTERN_ID + "/muted")
                        .principal(auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(put("/api/v1/insights/radar/patterns/" + VALID_PATTERN_ID + "/necessary")
                        .principal(auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(put("/api/v1/insights/radar/patterns/" + VALID_PATTERN_ID + "/exclusions/" + VALID_MEMBER_ID)
                        .principal(auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.excluded").value(true));
    }

    @Test
    void rejectsInvalidMaxAmountWith400BadRequest() throws Exception {
        mockMvc.perform(patch("/api/v1/insights/radar/preferences")
                        .principal(auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxAmount\":-5,\"maxAmountCurrency\":\"PEN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    private UsernamePasswordAuthenticationToken auth() {
        return new UsernamePasswordAuthenticationToken(principal, "n/a", List.of());
    }
}
