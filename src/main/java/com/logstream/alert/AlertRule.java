package com.logstream.alert;

import java.util.Objects;

/**
 * Alert rule configuration.
 * Defines a query, threshold, time window, schedule, and notification channels.
 */
public final class AlertRule {
    private final String id;
    private final String name;
    private final String query;
    private final int thresholdCount;
    private final int windowMinutes;
    private final int scheduleSeconds;
    private final int cooldownMinutes;
    private final boolean enabled;
    private final String webhookUrl;
    private final String emailRecipients;
    private final long createdAtMs;
    private final long updatedAtMs;

    private AlertRule(Builder builder) {
        this.id = Objects.requireNonNull(builder.id, "id");
        this.name = Objects.requireNonNull(builder.name, "name");
        this.query = Objects.requireNonNull(builder.query, "query");
        this.thresholdCount = builder.thresholdCount;
        this.windowMinutes = builder.windowMinutes;
        this.scheduleSeconds = builder.scheduleSeconds;
        this.cooldownMinutes = builder.cooldownMinutes;
        this.enabled = builder.enabled;
        this.webhookUrl = builder.webhookUrl;
        this.emailRecipients = builder.emailRecipients;
        this.createdAtMs = builder.createdAtMs;
        this.updatedAtMs = builder.updatedAtMs;
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getQuery() { return query; }
    public int getThresholdCount() { return thresholdCount; }
    public int getWindowMinutes() { return windowMinutes; }
    public int getScheduleSeconds() { return scheduleSeconds; }
    public int getCooldownMinutes() { return cooldownMinutes; }
    public boolean isEnabled() { return enabled; }
    public String getWebhookUrl() { return webhookUrl; }
    public String getEmailRecipients() { return emailRecipients; }
    public long getCreatedAtMs() { return createdAtMs; }
    public long getUpdatedAtMs() { return updatedAtMs; }

    public boolean hasWebhook() { return webhookUrl != null && !webhookUrl.isBlank(); }
    public boolean hasEmail() { return emailRecipients != null && !emailRecipients.isBlank(); }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String id;
        private String name;
        private String query;
        private int thresholdCount;
        private int windowMinutes;
        private int scheduleSeconds;
        private int cooldownMinutes = 5;
        private boolean enabled = true;
        private String webhookUrl;
        private String emailRecipients;
        private long createdAtMs = System.currentTimeMillis();
        private long updatedAtMs = System.currentTimeMillis();

        private Builder() {}

        private Builder(AlertRule rule) {
            this.id = rule.id;
            this.name = rule.name;
            this.query = rule.query;
            this.thresholdCount = rule.thresholdCount;
            this.windowMinutes = rule.windowMinutes;
            this.scheduleSeconds = rule.scheduleSeconds;
            this.cooldownMinutes = rule.cooldownMinutes;
            this.enabled = rule.enabled;
            this.webhookUrl = rule.webhookUrl;
            this.emailRecipients = rule.emailRecipients;
            this.createdAtMs = rule.createdAtMs;
            this.updatedAtMs = rule.updatedAtMs;
        }

        public Builder id(String id) { this.id = id; return this; }
        public Builder name(String name) { this.name = name; return this; }
        public Builder query(String query) { this.query = query; return this; }
        public Builder thresholdCount(int thresholdCount) { this.thresholdCount = thresholdCount; return this; }
        public Builder windowMinutes(int windowMinutes) { this.windowMinutes = windowMinutes; return this; }
        public Builder scheduleSeconds(int scheduleSeconds) { this.scheduleSeconds = scheduleSeconds; return this; }
        public Builder cooldownMinutes(int cooldownMinutes) { this.cooldownMinutes = cooldownMinutes; return this; }
        public Builder enabled(boolean enabled) { this.enabled = enabled; return this; }
        public Builder webhookUrl(String webhookUrl) { this.webhookUrl = webhookUrl; return this; }
        public Builder emailRecipients(String emailRecipients) { this.emailRecipients = emailRecipients; return this; }
        public Builder createdAtMs(long createdAtMs) { this.createdAtMs = createdAtMs; return this; }
        public Builder updatedAtMs(long updatedAtMs) { this.updatedAtMs = updatedAtMs; return this; }

        public AlertRule build() {
            if (thresholdCount <= 0) throw new IllegalArgumentException("thresholdCount must be > 0");
            if (windowMinutes <= 0) throw new IllegalArgumentException("windowMinutes must be > 0");
            if (scheduleSeconds <= 0) throw new IllegalArgumentException("scheduleSeconds must be > 0");
            if (cooldownMinutes < 0) throw new IllegalArgumentException("cooldownMinutes must be >= 0");
            return new AlertRule(this);
        }
    }
}