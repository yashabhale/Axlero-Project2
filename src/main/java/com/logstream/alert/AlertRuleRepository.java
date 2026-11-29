package com.logstream.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * SQLite-backed repository for AlertRule persistence.
 */
public final class AlertRuleRepository implements AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(AlertRuleRepository.class);

    private final Connection connection;

    public AlertRuleRepository(String databasePath) throws SQLException {
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        initializeSchema();
    }

    private void initializeSchema() throws SQLException {
        // Schema is initialized by SqliteLogSink from schema.sql
        // This is just a safety check
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = ON");
        }
    }

    public AlertRule create(AlertRule rule) throws SQLException {
        String id = rule.getId() != null ? rule.getId() : UUID.randomUUID().toString();
        long now = System.currentTimeMillis();

        String sql = "INSERT INTO alert_rules (id, name, query, threshold_count, window_minutes, " +
                "schedule_seconds, cooldown_minutes, enabled, webhook_url, email_recipients, created_at_ms, updated_at_ms) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, id);
            stmt.setString(2, rule.getName());
            stmt.setString(3, rule.getQuery());
            stmt.setInt(4, rule.getThresholdCount());
            stmt.setInt(5, rule.getWindowMinutes());
            stmt.setInt(6, rule.getScheduleSeconds());
            stmt.setInt(7, rule.getCooldownMinutes());
            stmt.setInt(8, rule.isEnabled() ? 1 : 0);
            stmt.setString(9, rule.getWebhookUrl());
            stmt.setString(10, rule.getEmailRecipients());
            stmt.setLong(11, now);
            stmt.setLong(12, now);
            stmt.executeUpdate();
        }

        return rule.toBuilder()
                .id(id)
                .createdAtMs(now)
                .updatedAtMs(now)
                .build();
    }

    public Optional<AlertRule> findById(String id) throws SQLException {
        String sql = "SELECT * FROM alert_rules WHERE id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        }
        return Optional.empty();
    }

    public List<AlertRule> findAll() throws SQLException {
        String sql = "SELECT * FROM alert_rules ORDER BY created_at_ms DESC";
        List<AlertRule> rules = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                rules.add(mapRow(rs));
            }
        }
        return rules;
    }

    public List<AlertRule> findEnabled() throws SQLException {
        String sql = "SELECT * FROM alert_rules WHERE enabled = 1 ORDER BY created_at_ms DESC";
        List<AlertRule> rules = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                rules.add(mapRow(rs));
            }
        }
        return rules;
    }

    public AlertRule update(AlertRule rule) throws SQLException {
        long now = System.currentTimeMillis();

        String sql = "UPDATE alert_rules SET name = ?, query = ?, threshold_count = ?, " +
                "window_minutes = ?, schedule_seconds = ?, cooldown_minutes = ?, " +
                "enabled = ?, webhook_url = ?, email_recipients = ?, updated_at_ms = ? " +
                "WHERE id = ?";

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, rule.getName());
            stmt.setString(2, rule.getQuery());
            stmt.setInt(3, rule.getThresholdCount());
            stmt.setInt(4, rule.getWindowMinutes());
            stmt.setInt(5, rule.getScheduleSeconds());
            stmt.setInt(6, rule.getCooldownMinutes());
            stmt.setInt(7, rule.isEnabled() ? 1 : 0);
            stmt.setString(8, rule.getWebhookUrl());
            stmt.setString(9, rule.getEmailRecipients());
            stmt.setLong(10, now);
            stmt.setString(11, rule.getId());
            int updated = stmt.executeUpdate();
            if (updated == 0) {
                throw new IllegalArgumentException("Alert rule not found: " + rule.getId());
            }
        }

        return rule.toBuilder().updatedAtMs(now).build();
    }

    public void delete(String id) throws SQLException {
        String sql = "DELETE FROM alert_rules WHERE id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, id);
            stmt.executeUpdate();
        }
    }

    public void updateLastFired(String ruleId, long firedAtMs) throws SQLException {
        // Could add a last_fired_at_ms column to alert_rules for quick lookup
        // For now, we rely on alert_history table
    }

    private AlertRule mapRow(ResultSet rs) throws SQLException {
        return AlertRule.builder()
                .id(rs.getString("id"))
                .name(rs.getString("name"))
                .query(rs.getString("query"))
                .thresholdCount(rs.getInt("threshold_count"))
                .windowMinutes(rs.getInt("window_minutes"))
                .scheduleSeconds(rs.getInt("schedule_seconds"))
                .cooldownMinutes(rs.getInt("cooldown_minutes"))
                .enabled(rs.getInt("enabled") == 1)
                .webhookUrl(rs.getString("webhook_url"))
                .emailRecipients(rs.getString("email_recipients"))
                .createdAtMs(rs.getLong("created_at_ms"))
                .updatedAtMs(rs.getLong("updated_at_ms"))
                .build();
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (SQLException e) {
            logger.error("Failed to close alert rule repository", e);
        }
    }
}