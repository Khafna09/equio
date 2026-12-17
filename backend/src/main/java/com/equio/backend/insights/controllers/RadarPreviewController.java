package com.equio.backend.insights.controllers;

import com.equio.backend.insights.services.RadarPreviewService;
import com.equio.backend.shared.exceptions.ForbiddenException;
import com.equio.backend.users.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("dev & !prod")
@ConditionalOnProperty(name = "app.insights.radar.local-preview", havingValue = "true")
public class RadarPreviewController {
    private final RadarPreviewService preview;
    private final UserService users;

    public RadarPreviewController(RadarPreviewService preview, UserService users) {
        this.preview = preview;
        this.users = users;
    }

    @PostMapping("/api/v1/insights/radar/preview")
    public ResponseEntity<RadarPreviewService.Result> run(
            @AuthenticationPrincipal UserDetails principal, HttpServletRequest request,
            @RequestParam RadarPreviewService.Source source, @RequestParam(defaultValue = "false") boolean jev) {
        String address = request.getRemoteAddr();
        if (!"127.0.0.1".equals(address) && !"::1".equals(address) && !"0:0:0:0:0:0:0:1".equals(address)) {
            throw new ForbiddenException("LOCAL_ONLY", "Local preview only.");
        }
        long userId = users.requireAuthenticated(principal.getUsername()).getId();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(preview.run(userId, source, jev));
    }
}
