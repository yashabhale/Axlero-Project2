package com.logstream.gateway;

import com.logstream.alert.AlertHistoryRepository;
import com.logstream.alert.AlertRule;
import com.logstream.alert.AlertRuleRepository;
import com.logstream.alert.AlertScheduler;
import com.logstream.index.LogSearchService;
import com.logstream.index.LogSearchServiceImpl;
import com.logstream.search.v1.GetHistogramRequest;
import com.logstream.search.v1.GetHistogramResponse;
import com.logstream.search.v1.HistogramBucket;
import com.logstream.search.v1.LogHit;
import com.logstream.search.v1.LogSearchServiceGrpc;
import com.logstream.search.v1.SearchLogsRequest;
import com.logstream.search.v1.SearchLogsResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Simple REST gateway that proxies gRPC services to HTTP/JSON for the frontend.
 * Runs on a separate port from the gRPC server.
 */
public final class RestGateway {
    private static final Logger logger = LoggerFactory.getLogger(RestGateway.class);

    private final HttpServer server;
    private final ManagedChannel grpcChannel;
    private final LogSearchServiceGrpc.LogSearchServiceBlockingStub searchStub;
    private final AlertRuleRepository ruleRepository;
    private final AlertHistoryRepository historyRepository;
    private final AlertScheduler alertScheduler;
    private final Gson gson;

    public RestGateway(int port, String grpcHost, int grpcPort,
                       AlertRuleRepository ruleRepository,
                       AlertHistoryRepository historyRepository,
                       AlertScheduler alertScheduler) throws IOException {
        this.ruleRepository = ruleRepository;
        this.historyRepository = historyRepository;
        this.alertScheduler = alertScheduler;
        this.gson = new GsonBuilder().setPrettyPrinting().create();

        // gRPC channel
        this.grpcChannel = ManagedChannelBuilder.forAddress(grpcHost, grpcPort)
                .usePlaintext()
                .build();
        this.searchStub = LogSearchServiceGrpc.newBlockingStub(grpcChannel);

        // HTTP server
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newCachedThreadPool());

        // Routes
        server.createContext("/api/v1/search", new SearchHandler());
        server.createContext("/api/v1/histogram", new HistogramHandler());
        server.createContext("/api/v1/alerts", new AlertsHandler());
        server.createContext("/api/v1/health", new HealthHandler());

        logger.info("REST gateway started on port {}", port);
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(5);
        grpcChannel.shutdown();
    }

    private void sendResponse(HttpExchange exchange, int statusCode, Object body) throws IOException {
        String json = gson.toJson(body);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sendError(HttpExchange exchange, int statusCode, String message) throws IOException {
        sendResponse(exchange, statusCode, Map.of("error", message));
    }

    private Map<String, String> parseQueryParams(String query) {
        Map<String, String> params = new java.util.HashMap<>();
        if (query == null || query.isEmpty()) return params;
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                params.put(kv[0], kv[1]);
            }
        }
        return params;
    }

    private class SearchHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "POST, OPTIONS");
                exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"POST".equals(exchange.getRequestMethod())) {
                sendError(exchange, 405, "Method not allowed");
                return;
            }

            try {
                String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                SearchRequest request = gson.fromJson(requestBody, SearchRequest.class);

                SearchLogsRequest grpcRequest = SearchLogsRequest.newBuilder()
                        .setQuery(request.query != null ? request.query : "")
                        .setStartTimestampMs(request.startTimeMs != null ? request.startTimeMs : 0)
                        .setEndTimestampMs(request.endTimeMs != null ? request.endTimeMs : 0)
                        .setSortField(request.sortField != null ? request.sortField : "timestamp")
                        .setSortDesc(request.sortDesc != null ? request.sortDesc : true)
                        .setPage(request.page != null ? request.page : 0)
                        .setPageSize(request.pageSize != null ? request.pageSize : 50)
                        .build();

                SearchLogsResponse grpcResponse = searchStub.searchLogs(grpcRequest);

                SearchResponse response = new SearchResponse(
                        grpcResponse.getHitsList().stream().map(this::toHit).collect(Collectors.toList()),
                        grpcResponse.getTotalHits(),
                        grpcResponse.getPage(),
                        grpcResponse.getPageSize(),
                        grpcResponse.getHasMore()
                );

                sendResponse(exchange, 200, response);
            } catch (StatusRuntimeException e) {
                logger.error("gRPC search failed", e);
                sendError(exchange, 500, "Search failed: " + e.getStatus().getDescription());
            } catch (Exception e) {
                logger.error("Search request failed", e);
                sendError(exchange, 400, "Invalid request: " + e.getMessage());
            }
        }

        private SearchHit toHit(LogHit hit) {
            return new SearchHit(
                    hit.getId(),
                    hit.getTimestamp(),
                    hit.getLevel(),
                    hit.getService(),
                    hit.getMessage(),
                    hit.getResponseTime(),
                    hit.getTagsMap(),
                    hit.getScore()
            );
        }
    }

    private class HistogramHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, OPTIONS");
                exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"GET".equals(exchange.getRequestMethod())) {
                sendError(exchange, 405, "Method not allowed");
                return;
            }

            try {
                Map<String, String> params = parseQueryParams(exchange.getRequestURI().getQuery());
                long startMs = Long.parseLong(params.getOrDefault("start", "0"));
                long endMs = Long.parseLong(params.getOrDefault("end", "0"));
                long intervalMs = Long.parseLong(params.getOrDefault("interval", "60000"));

                if (startMs <= 0 || endMs <= startMs) {
                    sendError(exchange, 400, "Invalid time range");
                    return;
                }

                GetHistogramRequest grpcRequest = GetHistogramRequest.newBuilder()
                        .setStartTimestampMs(startMs)
                        .setEndTimestampMs(endMs)
                        .setIntervalMs(intervalMs)
                        .build();

                GetHistogramResponse grpcResponse = searchStub.getHistogram(grpcRequest);

                HistogramResponse response = new HistogramResponse(
                        grpcResponse.getBucketsList().stream()
                                .map(b -> new HistogramBucket(b.getBucketStartMs(), b.getCount()))
                                .collect(Collectors.toList())
                );

                sendResponse(exchange, 200, response);
            } catch (StatusRuntimeException e) {
                logger.error("gRPC histogram failed", e);
                sendError(exchange, 500, "Histogram failed: " + e.getStatus().getDescription());
            } catch (Exception e) {
                logger.error("Histogram request failed", e);
                sendError(exchange, 400, "Invalid request: " + e.getMessage());
            }
        }
    }

    private class AlertsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();

            if ("OPTIONS".equals(method)) {
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
                exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            try {
                if ("GET".equals(method) && path.equals("/api/v1/alerts")) {
                    handleListAlerts(exchange);
                } else if ("POST".equals(method) && path.equals("/api/v1/alerts")) {
                    handleCreateAlert(exchange);
                } else if ("GET".equals(method) && path.matches("/api/v1/alerts/[^/]+")) {
                    handleGetAlert(exchange, path.substring("/api/v1/alerts/".length()));
                } else if ("PUT".equals(method) && path.matches("/api/v1/alerts/[^/]+")) {
                    handleUpdateAlert(exchange, path.substring("/api/v1/alerts/".length()));
                } else if ("DELETE".equals(method) && path.matches("/api/v1/alerts/[^/]+")) {
                    handleDeleteAlert(exchange, path.substring("/api/v1/alerts/".length()));
                } else if ("GET".equals(method) && path.matches("/api/v1/alerts/[^/]+/history")) {
                    handleGetAlertHistory(exchange, path.substring("/api/v1/alerts/".length(), path.length() - "/history".length()));
                } else if ("POST".equals(method) && path.matches("/api/v1/alerts/[^/]+/trigger")) {
                    handleTriggerAlert(exchange, path.substring("/api/v1/alerts/".length(), path.length() - "/trigger".length()));
                } else if ("POST".equals(method) && path.matches("/api/v1/alerts/history/[^/]+/acknowledge")) {
                    handleAcknowledgeAlert(exchange, path.substring("/api/v1/alerts/history/".length(), path.length() - "/acknowledge".length()));
                } else {
                    sendError(exchange, 404, "Not found");
                }
            } catch (Exception e) {
                logger.error("Alert request failed", e);
                sendError(exchange, 500, "Request failed: " + e.getMessage());
            }
        }

        private void handleListAlerts(HttpExchange exchange) throws IOException {
            Map<String, String> params = parseQueryParams(exchange.getRequestURI().getQuery());
            boolean enabledOnly = Boolean.parseBoolean(params.getOrDefault("enabledOnly", "false"));

            List<AlertRule> rules = enabledOnly ? ruleRepository.findEnabled() : ruleRepository.findAll();
            List<AlertRuleResponse> response = rules.stream().map(this::toResponse).collect(Collectors.toList());
            sendResponse(exchange, 200, response);
        }

        private void handleCreateAlert(HttpExchange exchange) throws IOException {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            CreateAlertRequest request = gson.fromJson(requestBody, CreateAlertRequest.class);

            AlertRule rule = AlertRule.builder()
                    .id(java.util.UUID.randomUUID().toString())
                    .name(request.name)
                    .query(request.query)
                    .thresholdCount(request.thresholdCount)
                    .windowMinutes(request.windowMinutes)
                    .scheduleSeconds(request.scheduleSeconds)
                    .cooldownMinutes(request.cooldownMinutes != null ? request.cooldownMinutes : 5)
                    .enabled(request.enabled != null ? request.enabled : true)
                    .webhookUrl(request.webhookUrl)
                    .emailRecipients(request.emailRecipients)
                    .build();

            AlertRule created = ruleRepository.create(rule);
            alertScheduler.addOrUpdateRule(created);

            sendResponse(exchange, 201, toResponse(created));
        }

        private void handleGetAlert(HttpExchange exchange, String id) throws IOException {
            ruleRepository.findById(id)
                    .map(this::toResponse)
                    .ifPresentOrElse(
                            r -> sendResponse(exchange, 200, r),
                            () -> sendError(exchange, 404, "Alert rule not found")
                    );
        }

        private void handleUpdateAlert(HttpExchange exchange, String id) throws IOException {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            UpdateAlertRequest request = gson.fromJson(requestBody, UpdateAlertRequest.class);

            ruleRepository.findById(id).ifPresentOrElse(existing -> {
                AlertRule updated = existing.toBuilder()
                        .name(request.name != null ? request.name : existing.getName())
                        .query(request.query != null ? request.query : existing.getQuery())
                        .thresholdCount(request.thresholdCount > 0 ? request.thresholdCount : existing.getThresholdCount())
                        .windowMinutes(request.windowMinutes > 0 ? request.windowMinutes : existing.getWindowMinutes())
                        .scheduleSeconds(request.scheduleSeconds > 0 ? request.scheduleSeconds : existing.getScheduleSeconds())
                        .cooldownMinutes(request.cooldownMinutes >= 0 ? request.cooldownMinutes : existing.getCooldownMinutes())
                        .enabled(request.enabled != null ? request.enabled : existing.isEnabled())
                        .webhookUrl(request.webhookUrl != null ? request.webhookUrl : existing.getWebhookUrl())
                        .emailRecipients(request.emailRecipients != null ? request.emailRecipients : existing.getEmailRecipients())
                        .build();

                try {
                    AlertRule saved = ruleRepository.update(updated);
                    alertScheduler.addOrUpdateRule(saved);
                    sendResponse(exchange, 200, toResponse(saved));
                } catch (Exception e) {
                    try { sendError(exchange, 500, "Update failed: " + e.getMessage()); } catch (IOException ex) {}
                }
            }, () -> {
                try { sendError(exchange, 404, "Alert rule not found"); } catch (IOException e) {}
            });
        }

        private void handleDeleteAlert(HttpExchange exchange, String id) throws IOException {
            ruleRepository.findById(id).ifPresentOrElse(rule -> {
                ruleRepository.delete(id);
                alertScheduler.removeRule(id);
                try { sendResponse(exchange, 200, Map.of("success", true)); } catch (IOException e) {}
            }, () -> {
                try { sendError(exchange, 404, "Alert rule not found"); } catch (IOException e) {}
            });
        }

        private void handleGetAlertHistory(HttpExchange exchange, String ruleId) throws IOException {
            Map<String, String> params = parseQueryParams(exchange.getRequestURI().getQuery());
            int limit = Integer.parseInt(params.getOrDefault("limit", "100"));

            List<AlertHistoryRepository.AlertHistoryEntry> entries = historyRepository.findByRuleId(ruleId, limit);
            List<AlertHistoryResponse> response = entries.stream().map(this::toHistoryResponse).collect(Collectors.toList());
            sendResponse(exchange, 200, response);
        }

        private void handleTriggerAlert(HttpExchange exchange, String ruleId) throws IOException {
            ruleRepository.findById(ruleId).ifPresentOrElse(rule -> {
                alertScheduler.triggerRule(ruleId);
                try { sendResponse(exchange, 200, Map.of("success", true, "message", "Alert triggered")); } catch (IOException e) {}
            }, () -> {
                try { sendError(exchange, 404, "Alert rule not found"); } catch (IOException e) {}
            });
        }

        private void handleAcknowledgeAlert(HttpExchange exchange, String historyId) throws IOException {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            AcknowledgeRequest request = gson.fromJson(requestBody, AcknowledgeRequest.class);

            try {
                historyRepository.acknowledge(Long.parseLong(historyId), request.acknowledgedBy);
                sendResponse(exchange, 200, Map.of("success", true));
            } catch (Exception e) {
                sendError(exchange, 500, "Acknowledge failed: " + e.getMessage());
            }
        }

        private AlertRuleResponse toResponse(AlertRule rule) {
            return new AlertRuleResponse(
                    rule.getId(), rule.getName(), rule.getQuery(), rule.getThresholdCount(),
                    rule.getWindowMinutes(), rule.getScheduleSeconds(), rule.getCooldownMinutes(),
                    rule.isEnabled(), rule.getWebhookUrl(), rule.getEmailRecipients(),
                    rule.getCreatedAtMs(), rule.getUpdatedAtMs()
            );
        }

        private AlertHistoryResponse toHistoryResponse(AlertHistoryRepository.AlertHistoryEntry entry) {
            return new AlertHistoryResponse(
                    entry.id(), entry.ruleId(), entry.ruleName(), entry.query(),
                    entry.thresholdCount(), entry.actualCount(), entry.windowStartMs(),
                    entry.windowEndMs(), entry.firedAtMs(), entry.sampleLogsJson(),
                    entry.acknowledged(), entry.acknowledgedAtMs(), entry.acknowledgedBy()
            );
        }
    }

    private class HealthHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            sendResponse(exchange, 200, Map.of("status", "ok", "timestamp", System.currentTimeMillis()));
        }
    }

    // Request/Response DTOs
    private static class SearchRequest {
        public String query;
        public Long startTimeMs;
        public Long endTimeMs;
        public String sortField;
        public Boolean sortDesc;
        public Integer page;
        public Integer pageSize;
    }

    private static class SearchResponse {
        public final List<SearchHit> hits;
        public final long totalHits;
        public final int page;
        public final int pageSize;
        public final boolean hasMore;

        public SearchResponse(List<SearchHit> hits, long totalHits, int page, int pageSize, boolean hasMore) {
            this.hits = hits; this.totalHits = totalHits; this.page = page; this.pageSize = pageSize; this.hasMore = hasMore;
        }
    }

    private static class SearchHit {
        public final String id;
        public final long timestamp;
        public final String level;
        public final String service;
        public final String message;
        public final int responseTime;
        public final Map<String, String> tags;
        public final float score;

        public SearchHit(String id, long timestamp, String level, String service, String message,
                         int responseTime, Map<String, String> tags, float score) {
            this.id = id; this.timestamp = timestamp; this.level = level; this.service = service;
            this.message = message; this.responseTime = responseTime; this.tags = tags; this.score = score;
        }
    }

    private static class HistogramResponse {
        public final List<HistogramBucket> buckets;

        public HistogramResponse(List<HistogramBucket> buckets) { this.buckets = buckets; }
    }

    private static class HistogramBucket {
        public final long bucketStartMs;
        public final long count;

        public HistogramBucket(long bucketStartMs, long count) { this.bucketStartMs = bucketStartMs; this.count = count; }
    }

    private static class AlertRuleResponse {
        public final String id, name, query, webhookUrl, emailRecipients;
        public final int thresholdCount, windowMinutes, scheduleSeconds, cooldownMinutes;
        public final boolean enabled;
        public final long createdAtMs, updatedAtMs;

        public AlertRuleResponse(String id, String name, String query, int thresholdCount, int windowMinutes,
                                 int scheduleSeconds, int cooldownMinutes, boolean enabled, String webhookUrl,
                                 String emailRecipients, long createdAtMs, long updatedAtMs) {
            this.id = id; this.name = name; this.query = query; this.thresholdCount = thresholdCount;
            this.windowMinutes = windowMinutes; this.scheduleSeconds = scheduleSeconds;
            this.cooldownMinutes = cooldownMinutes; this.enabled = enabled; this.webhookUrl = webhookUrl;
            this.emailRecipients = emailRecipients; this.createdAtMs = createdAtMs; this.updatedAtMs = updatedAtMs;
        }
    }

    private static class CreateAlertRequest {
        public String name, query, webhookUrl, emailRecipients;
        public int thresholdCount, windowMinutes, scheduleSeconds, cooldownMinutes;
        public Boolean enabled;
    }

    private static class UpdateAlertRequest {
        public String name, query, webhookUrl, emailRecipients;
        public int thresholdCount, windowMinutes, scheduleSeconds, cooldownMinutes;
        public Boolean enabled;
    }

    private static class AlertHistoryResponse {
        public final long id, ruleId, windowStartMs, windowEndMs, firedAtMs, acknowledgedAtMs;
        public final String ruleName, query, sampleLogsJson, acknowledgedBy;
        public final int thresholdCount, actualCount;
        public final boolean acknowledged;

        public AlertHistoryResponse(long id, long ruleId, String ruleName, String query, int thresholdCount,
                                    int actualCount, long windowStartMs, long windowEndMs, long firedAtMs,
                                    String sampleLogsJson, boolean acknowledged, long acknowledgedAtMs, String acknowledgedBy) {
            this.id = id; this.ruleId = ruleId; this.ruleName = ruleName; this.query = query;
            this.thresholdCount = thresholdCount; this.actualCount = actualCount; this.windowStartMs = windowStartMs;
            this.windowEndMs = windowEndMs; this.firedAtMs = firedAtMs; this.sampleLogsJson = sampleLogsJson;
            this.acknowledged = acknowledged; this.acknowledgedAtMs = acknowledgedAtMs; this.acknowledgedBy = acknowledgedBy;
        }
    }

    private static class AcknowledgeRequest {
        public String acknowledgedBy;
    }
}