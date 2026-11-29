package com.logstream.alert;

import com.logstream.index.LogSearchService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * SQLite-backed repository for alert history (fired alerts).
 */
public final class AlertHistoryRepository implements AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(AlertHistoryRepository.class);

    private final Connection connection;

    public AlertHistoryRepository(String databasePath) throws SQLException {
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        // Schema is initialized by SqliteLogSink from schema.sql
    }

    public long recordFiredAlert(AlertRule rule, int actualCount, long windowStartMs, long windowEndMs,
                                  List<LogSearchService.LogHit> sampleLogs) throws SQLException {
        String sql = "INSERT INTO alert_history (rule_id, rule_name, query, threshold_count, actual_count, " +
                "window_start_ms, window_end_ms, fired_at_ms, sample_logs) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

        String sampleLogsJson = sampleLogsToJson(sampleLogs);
        long firedAtMs = System.currentTimeMillis();

        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, rule.getId());
            stmt.setString(2, rule.getName());
            stmt.setString(3, rule.getQuery());
            stmt.setInt(4, rule.getThresholdCount());
            stmt.setInt(5, actualCount);
            stmt.setLong(6, windowStartMs);
            stmt.setLong(7, windowEndMs);
            stmt.setLong(8, firedAtMs);
            stmt.setString(9, sampleLogsJson);
            stmt.executeUpdate();

            try (ResultSet rs = stmt.getGeneratedKeys()) {
                if (rs.next()) {
                    return rs.getLong(1);
                }
            }
        }
        return -1;
    }

    public List<AlertHistoryEntry> findByRuleId(String ruleId, int limit) throws SQLException {
        String sql = "SELECT * FROM alert_history WHERE rule_id = ? ORDER BY fired_at_ms DESC LIMIT ?";
        List<AlertHistoryEntry> entries = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, ruleId);
            stmt.setInt(2, limit);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    entries.add(mapRow(rs));
                }
            }
        }
        return entries;
    }

    public List<AlertHistoryEntry> findRecent(int limit) throws SQLException {
        String sql = "SELECT * FROM alert_history ORDER BY fired_at_ms DESC LIMIT ?";
        List<AlertHistoryEntry> entries = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setInt(1, limit);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    entries.add(mapRow(rs));
                }
            }
        }
        return entries;
    }

    public Optional<AlertHistoryEntry> findLastFired(String ruleId) throws SQLException {
        String sql = "SELECT * FROM alert_history WHERE rule_id = ? ORDER BY fired_at_ms DESC LIMIT 1";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, ruleId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        }
        return Optional.empty();
    }

    public void acknowledge(long historyId, String acknowledgedBy) throws SQLException {
        String sql = "UPDATE alert_history SET acknowledged = 1, acknowledged_at_ms = ?, acknowledged_by = ? WHERE id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, System.currentTimeMillis());
            stmt.setString(2, acknowledgedBy);
            stmt.setLong(3, historyId);
            stmt.executeUpdate();
        }
    }

    private String sampleLogsToJson(List<LogSearchService.LogHit> logs) {
        if (logs == null || logs.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < Math.min(logs.size(), 5); i++) { // Limit to 5 samples
            LogSearchService.LogHit hit = logs.get(i);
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
        sb.append("]");
        return sb.toString();
    }

    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }

    private AlertHistoryEntry mapRow(ResultSet rs) throws SQLException {
        return new AlertHistoryEntry(
                rs.getLong("id"),
                rs.getString("rule_id"),
                rs.getString("rule_name"),
                rs.getString("query"),
                rs.getInt("threshold_count"),
                rs.getInt("actual_count"),
                rs.getLong("window_start_ms"),
                rs.getLong("window_end_ms"),
                rs.getLong("fired_at_ms"),
                rs.getString("sample_logs"),
                rs.getInt("acknowledged") == 1,
                rs.getLong("acknowledged_at_ms"),
                rs.getString("acknowledged_by")
        );
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (SQLException e) {
            logger.error("Failed to close alert history repository", e);
        }
    }

    /**
     * Alert history entry (fired alert).
     */
    public record AlertHistoryEntry(
            long id,
            String ruleId,
            String ruleName,
            String query,
            int thresholdCount,
            int actualCount,
            long windowStartMs,
            long windowEndMs,
            long firedAtMs,
            String sampleLogsJson,
            boolean acknowledged,
            long acknowledgedAtMs,
            String acknowledgedBy
    ) {}
}