package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.shared.exceptions.ForbiddenException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class RadarAccessPolicy {
    private final RadarProperties properties;

    public RadarAccessPolicy(RadarProperties properties) {
        this.properties = properties;
    }

    public boolean isAllowedForUser(long userId) {
        return pilotUsers().contains(userId);
    }

    // During the pilot a missing list must never enable all accounts.
    public List<Long> pilotUsers() {
        return properties.isApiEnabled() ? properties.getAllowedUserIds() : List.of();
    }

    public void requireAllowed(long userId) {
        if (!isAllowedForUser(userId)) {
            throw new ForbiddenException("RADAR_FEATURE_DISABLED",
                    "Frequent spending summaries are not enabled for this account.");
        }
    }
}
