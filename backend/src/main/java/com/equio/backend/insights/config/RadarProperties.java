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
    private boolean jevEnabled = false;
    private boolean jevShadowOnly = true;
    private boolean includeEmailApproved = false;
    private List<Long> allowedUserIds = new ArrayList<>();
    private String jevApiKey = "";
    private String jevEndpoint = "https://api.typesafe.ai/v1/systemone";
    private String jevModel = "jev-latest";
    private double jevMinProbability = 0.90;
    private boolean jevSecondPass = true;
    private double jevMinConfidence = 0.85;
    private double jevMinMargin = 0.15;
    private int jevMaxLexicalCandidates = 5;
    private int jevMaxSemanticCandidates = 5;
    private int jevMaxTokensPerRun = 20_000;
    private long jevMonthlyTokenBudgetPerUser = 75_000L;
    private long jevMonthlyTokenBudgetGlobal = 1_000_000L;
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

    public boolean isJevEnabled() {
        return jevEnabled;
    }

    public void setJevEnabled(boolean jevEnabled) {
        this.jevEnabled = jevEnabled;
    }

    public boolean isJevShadowOnly() {
        return jevShadowOnly;
    }

    public void setJevShadowOnly(boolean jevShadowOnly) {
        this.jevShadowOnly = jevShadowOnly;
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

    public String getJevApiKey() {
        return jevApiKey;
    }

    public void setJevApiKey(String jevApiKey) {
        this.jevApiKey = jevApiKey != null ? jevApiKey : "";
    }

    public String getJevEndpoint() {
        return jevEndpoint;
    }

    public void setJevEndpoint(String jevEndpoint) {
        this.jevEndpoint = jevEndpoint;
    }

    public String getJevModel() {
        return jevModel;
    }

    public void setJevModel(String jevModel) {
        this.jevModel = jevModel;
    }

    public boolean isJevSecondPass() {
        return jevSecondPass;
    }

    public void setJevSecondPass(boolean jevSecondPass) {
        this.jevSecondPass = jevSecondPass;
    }

    public double getJevMinProbability() {
        return jevMinProbability;
    }

    public void setJevMinProbability(double jevMinProbability) {
        this.jevMinProbability = jevMinProbability;
    }

    public double getJevMinConfidence() {
        return jevMinConfidence;
    }

    public void setJevMinConfidence(double jevMinConfidence) {
        this.jevMinConfidence = jevMinConfidence;
    }

    public double getJevMinMargin() {
        return jevMinMargin;
    }

    public void setJevMinMargin(double jevMinMargin) {
        this.jevMinMargin = jevMinMargin;
    }

    public int getJevMaxLexicalCandidates() {
        return jevMaxLexicalCandidates;
    }

    public void setJevMaxLexicalCandidates(int jevMaxLexicalCandidates) {
        this.jevMaxLexicalCandidates = jevMaxLexicalCandidates;
    }

    public int getJevMaxSemanticCandidates() {
        return jevMaxSemanticCandidates;
    }

    public void setJevMaxSemanticCandidates(int jevMaxSemanticCandidates) {
        this.jevMaxSemanticCandidates = jevMaxSemanticCandidates;
    }

    public int getJevMaxTokensPerRun() {
        return jevMaxTokensPerRun;
    }

    public void setJevMaxTokensPerRun(int jevMaxTokensPerRun) {
        this.jevMaxTokensPerRun = jevMaxTokensPerRun;
    }

    public long getJevMonthlyTokenBudgetPerUser() {
        return jevMonthlyTokenBudgetPerUser;
    }

    public void setJevMonthlyTokenBudgetPerUser(long jevMonthlyTokenBudgetPerUser) {
        this.jevMonthlyTokenBudgetPerUser = jevMonthlyTokenBudgetPerUser;
    }

    public long getJevMonthlyTokenBudgetGlobal() {
        return jevMonthlyTokenBudgetGlobal;
    }

    public void setJevMonthlyTokenBudgetGlobal(long jevMonthlyTokenBudgetGlobal) {
        this.jevMonthlyTokenBudgetGlobal = jevMonthlyTokenBudgetGlobal;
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

    public boolean isJevConfigured() {
        return jevEnabled && jevApiKey != null && !jevApiKey.isBlank();
    }
}
