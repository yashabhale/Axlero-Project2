package com.logstream.alert;

import com.logstream.index.LogSearchService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dispatches alert notifications via webhook and email.
 * Runs asynchronously to avoid blocking the alert evaluation loop.
 */
public final class AlertDispatcher implements AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(AlertDispatcher.class);

    private final HttpClient httpClient;
    private final ExecutorService executor;
    private final String smtpHost;
    private final int smtpPort;
    private final String smtpUsername;
    private final String smtpPassword;
    private final String emailFrom;
    private final int webhookTimeoutSeconds;

    public AlertDispatcher(String smtpHost, int smtpPort, String smtpUsername, String smtpPassword,
                           String emailFrom, int webhookTimeoutSeconds) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(webhookTimeoutSeconds))
                .build();
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "alert-dispatcher");
            t.setDaemon(true);
            return t;
        });
        this.smtpHost = smtpHost;
        this.smtpPort = smtpPort;
        this.smtpUsername = smtpUsername;
        this.smtpPassword = smtpPassword;
        this.emailFrom = emailFrom;
        this.webhookTimeoutSeconds = webhookTimeoutSeconds;
    }

    /**
     * Dispatches an alert notification asynchronously.
     *
     * @param rule the alert rule that fired
     * @param result the evaluation result
     * @param sampleLogs sample log hits for context
     * @return CompletableFuture that completes when all notifications are sent
     */
    public CompletableFuture<Void> dispatch(AlertRule rule, AlertEvaluator.EvaluationResult result,
                                             List<LogSearchService.LogHit> sampleLogs) {
        return CompletableFuture.runAsync(() -> {
            try {
                String payload = buildJsonPayload(rule, result, sampleLogs);

                // Send webhook if configured
                if (rule.hasWebhook()) {
                    sendWebhook(rule.getWebhookUrl(), payload);
                }

                // Send email if configured
                if (rule.hasEmail()) {
                    sendEmail(rule.getEmailRecipients(), rule, result, sampleLogs);
                }

                logger.info("Alert '{}' dispatched successfully (webhook={}, email={})",
                        rule.getName(), rule.hasWebhook(), rule.hasEmail());
            } catch (Exception e) {
                logger.error("Failed to dispatch alert '{}': {}", rule.getName(), e.getMessage(), e);
            }
        }, executor);
    }

    private void sendWebhook(String url, String payload) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .header("User-Agent", "LogStream-Alerting/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .timeout(Duration.ofSeconds(webhookTimeoutSeconds))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() >= 400) {
            throw new IOException("Webhook returned status " + response.statusCode() + ": " + response.body());
        }
        logger.debug("Webhook delivered to {}: {}", url, response.statusCode());
    }

    private void sendEmail(String recipients, AlertRule rule, AlertEvaluator.EvaluationResult result,
                           List<LogSearchService.LogHit> sampleLogs) {
        // For production, use a proper email library like Jakarta Mail or Spring Mail
        // This is a placeholder implementation
        logger.warn("Email dispatch not fully implemented. Would send to: {}", recipients);
        logger.debug("Email content: rule={}, count={}, threshold={}, window={}min",
                rule.getName(), result.actualCount(), rule.getThresholdCount(), rule.getWindowMinutes());
    }

    private String buildJsonPayload(AlertRule rule, AlertEvaluator.EvaluationResult result,
                                     List<LogSearchService.LogHit> sampleLogs) {
        StringBuilder sb = new StringBuilder();
        sb.append("{")
                .append("\"alert\":{")
                .append("\"ruleId\":\"").append(escapeJson(rule.getId())).append("\",")
                .append("\"ruleName\":\"").append(escapeJson(rule.getName())).append("\",")
                .append("\"query\":\"").append(escapeJson(rule.getQuery())).append("\",")
                .append("\"threshold\":").append(rule.getThresholdCount()).append(",")
                .append("\"actualCount\":").append(result.actualCount()).append(",")
                .append("\"windowMinutes\":").append(rule.getWindowMinutes()).append(",")
                .append("\"windowStart\":\"").append(Instant.ofEpochMilli(result.windowStartMs()).toString()).append("\",")
                .append("\"windowEnd\":\"").append(Instant.ofEpochMilli(result.windowEndMs()).toString()).append("\",")
                .append("\"firedAt\":\"").append(Instant.now().toString()).append("\"")
                .append("},")
                .append("\"sampleLogs\":[");
        
        if (sampleLogs != null && !sampleLogs.isEmpty()) {
            for (int i = 0; i < Math.min(sampleLogs.size(), 5); i++) {
                LogSearchService.LogHit hit = sampleLogs.get(i);
                if (i > 0) sb.append(",");
                sb.append("{")
                        .append("\"id\":\"").append(escapeJson(hit.id())).append("\",")
                        .append("\"timestamp\":").append(hit.timestamp()).append(",")
                        .append("\"level\":\"").append(escapeJson(hit.level())).append("\",")
                        .append("\"service\":\"").append(escapeJson(hit.service())).append("\",")
                        .append("\"message\":\"").append(escapeJson(hit.message())).append("\",")
                        .append("\"responseTime\":").append(hit.responseTime())
                        .append("}");
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}