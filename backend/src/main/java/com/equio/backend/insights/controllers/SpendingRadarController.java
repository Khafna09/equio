package com.equio.backend.insights.controllers;

import com.equio.backend.insights.dto.RadarDtos;
import com.equio.backend.insights.services.SpendingRadarService;
import com.equio.backend.users.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@Validated
@RequestMapping("/api/v1/insights/radar")
@Tag(name = "Spending Radar", description = "Preferencias, avisos y correcciones del Resumen de gastos frecuentes")
@SecurityRequirement(name = "Bearer Authentication")
public class SpendingRadarController {
    private static final String PATTERN_ID_REGEX = "^v1_[0-9a-f]{64}$";
    private static final String MEMBER_ID_REGEX = "^(v1_[0-9a-f]{64}|mov_[0-9]{1,19})$";

    private final SpendingRadarService radarService;
    private final UserService userService;

    public SpendingRadarController(SpendingRadarService radarService, UserService userService) {
        this.radarService = radarService;
        this.userService = userService;
    }

    @Operation(summary = "Obtener preferencias del Resumen de gastos frecuentes")
    @GetMapping("/preferences")
    public ResponseEntity<RadarDtos.RadarPreferencesResponse> getPreferences(
            @AuthenticationPrincipal UserDetails principal
    ) {
        return privateOk(radarService.getPreferences(userId(principal)));
    }

    @Operation(summary = "Actualizar preferencias del Resumen de gastos frecuentes")
    @PatchMapping("/preferences")
    public ResponseEntity<RadarDtos.RadarPreferencesResponse> updatePreferences(
            @AuthenticationPrincipal UserDetails principal,
            @Valid @RequestBody RadarDtos.UpdateRadarPreferencesRequest request
    ) {
        return privateOk(radarService.updatePreferences(userId(principal), request));
    }

    @Operation(summary = "Listar avisos paginados sin recalcular")
    @GetMapping("/notifications")
    public ResponseEntity<RadarDtos.NotificationPageResponse> listNotifications(
            @AuthenticationPrincipal UserDetails principal,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit
    ) {
        return privateOk(radarService.listNotifications(userId(principal), cursor, limit));
    }

    @Operation(summary = "Obtener detalle autorizado de un aviso y sus movimientos paginados")
    @GetMapping("/notifications/{id}")
    public ResponseEntity<RadarDtos.NotificationDetailResponse> getNotificationDetail(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) @Max(200) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size
    ) {
        return privateOk(radarService.getNotificationDetail(userId(principal), id, page, size));
    }

    @Operation(summary = "Marcar aviso como leído de forma idempotente")
    @PutMapping("/notifications/{id}/read")
    public ResponseEntity<RadarDtos.MarkReadResponse> markRead(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable UUID id
    ) {
        return privateOk(radarService.markNotificationRead(userId(principal), id));
    }

    @Operation(summary = "Listar patrones silenciados, necesarios y exclusiones restaurables")
    @GetMapping("/patterns/preferences")
    public ResponseEntity<RadarDtos.PatternPreferencesListResponse> getPatternPreferences(
            @AuthenticationPrincipal UserDetails principal
    ) {
        return privateOk(radarService.getPatternPreferences(userId(principal)));
    }

    @Operation(summary = "Silenciar un patrón para esta cuenta")
    @PutMapping("/patterns/{patternId}/muted")
    public ResponseEntity<RadarDtos.PatternActionResponse> mutePattern(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable @Pattern(regexp = PATTERN_ID_REGEX) String patternId,
            @RequestBody(required = false) RadarDtos.PatternActionRequest request
    ) {
        Long expectedVersion = request != null ? request.expectedVersion() : null;
        return privateOk(radarService.setPatternMuted(userId(principal), patternId, true, expectedVersion));
    }

    @Operation(summary = "Restaurar un patrón silenciado")
    @DeleteMapping("/patterns/{patternId}/muted")
    public ResponseEntity<RadarDtos.PatternActionResponse> unmutePattern(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable @Pattern(regexp = PATTERN_ID_REGEX) String patternId,
            @RequestParam(required = false) Long expectedVersion
    ) {
        return privateOk(radarService.setPatternMuted(userId(principal), patternId, false, expectedVersion));
    }

    @Operation(summary = "Marcar un patrón como gasto habitual necesario (menor prioridad)")
    @PutMapping("/patterns/{patternId}/necessary")
    public ResponseEntity<RadarDtos.PatternActionResponse> markNecessary(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable @Pattern(regexp = PATTERN_ID_REGEX) String patternId,
            @RequestBody(required = false) RadarDtos.PatternActionRequest request
    ) {
        Long expectedVersion = request != null ? request.expectedVersion() : null;
        return privateOk(radarService.setPatternNecessary(userId(principal), patternId, true, expectedVersion));
    }

    @Operation(summary = "Quitar marca de gasto habitual necesario")
    @DeleteMapping("/patterns/{patternId}/necessary")
    public ResponseEntity<RadarDtos.PatternActionResponse> unmarkNecessary(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable @Pattern(regexp = PATTERN_ID_REGEX) String patternId,
            @RequestParam(required = false) Long expectedVersion
    ) {
        return privateOk(radarService.setPatternNecessary(userId(principal), patternId, false, expectedVersion));
    }

    @Operation(summary = "Separar un miembro (variante o movimiento puntual) de un patrón")
    @PutMapping("/patterns/{patternId}/exclusions/{memberId}")
    public ResponseEntity<RadarDtos.ExclusionActionResponse> addExclusion(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable @Pattern(regexp = PATTERN_ID_REGEX) String patternId,
            @PathVariable @Pattern(regexp = MEMBER_ID_REGEX) String memberId
    ) {
        return privateOk(radarService.addExclusion(userId(principal), patternId, memberId));
    }

    @Operation(summary = "Restaurar un miembro previamente separado de un patrón")
    @DeleteMapping("/patterns/{patternId}/exclusions/{memberId}")
    public ResponseEntity<RadarDtos.ExclusionActionResponse> removeExclusion(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable @Pattern(regexp = PATTERN_ID_REGEX) String patternId,
            @PathVariable @Pattern(regexp = MEMBER_ID_REGEX) String memberId
    ) {
        return privateOk(radarService.removeExclusion(userId(principal), patternId, memberId));
    }

    private long userId(UserDetails principal) {
        return userService.requireAuthenticated(principal.getUsername()).getId();
    }

    private static <T> ResponseEntity<T> privateOk(T body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(body);
    }
}
