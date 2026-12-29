package com.equio.backend.insights.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@ConfigurationProperties(prefix = "app.insights.radar")
public class RadarProperties {
    private boolean apiEnabled = false;
    private boolean generationEnabled = false;
    private boolean includeEmailApproved = false;
    private List<Long> allowedUserIds = new ArrayList<>();
    private long pollDelayMs = 60_000L;
    private int batchSize = 20;
    private int leaseMinutes = 5;

    public boolean isApiEnabled() {
        return apiEnabled;
    }

    public void setApiEnabled(boolean apiEnabled) {
        this.apiEnabled = apiEnabled;
    }

    public boolean isGenerationEnabled() {
        return generationEnabled;
    }

    public void setGenerationEnabled(boolean generationEnabled) {
        this.generationEnabled = generationEnabled;
    }

    public boolean isIncludeEmailApproved() {
        return includeEmailApproved;
    }

    public void setIncludeEmailApproved(boolean includeEmailApproved) {
        this.includeEmailApproved = includeEmailApproved;
    }

    public List<Long> getAllowedUserIds() {
        return allowedUserIds;
    }

    public void setAllowedUserIds(List<Long> allowedUserIds) {
        this.allowedUserIds = allowedUserIds != null ? allowedUserIds : new ArrayList<>();
    }

    public long getPollDelayMs() {
        return pollDelayMs;
    }

    public void setPollDelayMs(long pollDelayMs) {
        this.pollDelayMs = pollDelayMs;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getLeaseMinutes() {
        return leaseMinutes;
    }

    public void setLeaseMinutes(int leaseMinutes) {
        this.leaseMinutes = leaseMinutes;
    }
}
