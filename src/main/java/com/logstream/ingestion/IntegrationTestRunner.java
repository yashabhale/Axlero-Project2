package com.logstream.ingestion;

import com.logstream.alert.AlertDispatcher;
import com.logstream.alert.AlertEvaluator;
import com.logstream.alert.AlertHistoryRepository;
import com.logstream.alert.AlertRule;
import com.logstream.alert.AlertRuleRepository;
import com.logstream.alert.AlertScheduler;
import com.logstream.index.IndexManager;
import com.logstream.index.LogSearchService;
import com.logstream.index.QueryParserUtil;
import com.logstream.index.LuceneLogSink;
import com.logstream.search.v1.LogSearchServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end integration test runner.
 * Generates synthetic logs including a spike scenario to verify alerts and queries.
 */
public final class IntegrationTestRunner {
    private static final String DB_PATH = "data/integration-test.db";
    private static final String LUCENE_PATH = "data/integration-test-index";
    private static final int GRPC_PORT = 50051;
    private static final int REST_PORT = 8080;

    public static void main(String[] args) throws Exception {
        System.out.println("=== LogStream Integration Test ===");

        // Initialize components
        SqliteLogSink sqliteSink = new SqliteLogSink(Path.of(DB_PATH));
        IndexManager indexManager = IndexManager.create(Path.of(LUCENE_PATH), 256, 1000);
        LuceneLogSink luceneSink = new LuceneLogSink(sqliteSink, indexManager, 1000);

        QueryParserUtil queryParser = new QueryParserUtil(indexManager.getAnalyzer());
        LogSearchService searchService = new LogSearchService(indexManager, queryParser, 50, 500);

        AlertRuleRepository ruleRepository = new AlertRuleRepository(DB_PATH);
        AlertHistoryRepository historyRepository = new AlertHistoryRepository(DB_PATH);
        AlertEvaluator evaluator = new AlertEvaluator(searchService, queryParser);
        AlertDispatcher dispatcher = new AlertDispatcher("", 587, "", "", "test@logstream.local", 10);
        AlertScheduler alertScheduler = new AlertScheduler(ruleRepository, historyRepository, evaluator, dispatcher, searchService, 2);

        // Create test alert rule: ERROR count > 5 in 1 minute
        AlertRule testRule = AlertRule.builder()
                .id("test-alert-1")
                .name("Test Error Spike Alert")
                .query("level:ERROR")
                .thresholdCount(5)
                .windowMinutes(1)
                .scheduleSeconds(10)
                .cooldownMinutes(1)
                .enabled(true)
                .webhookUrl("http://localhost:9999/webhook") // Will fail but that's OK for test
                .build();

        ruleRepository.create(testRule);
        alertScheduler.addOrUpdateRule(testRule);
        alertScheduler.start();

        System.out.println("Created test alert rule: " + testRule.getName());

        // Generate baseline logs
        System.out.println("\n--- Generating baseline logs (normal traffic) ---");
        generateLogs(luceneSink, 100, "normal");

        // Wait for indexing
        Thread.sleep(2000);

        // Test search
        System.out.println("\n--- Testing search ---");
        testSearch(searchService);

        // Generate spike: 10 ERROR logs from billing-api with response_time > 1000
        System.out.println("\n--- Generating ERROR spike (billing-api, response_time > 1000) ---");
        generateErrorSpike(luceneSink, 10);

        // Wait for indexing
        Thread.sleep(2000);

        // Test search with spike
        System.out.println("\n--- Testing search after spike ---");
        testSearch(searchService);

        // Manually trigger alert evaluation
        System.out.println("\n--- Manually triggering alert evaluation ---");
        alertScheduler.triggerRule(testRule.getId());

        // Wait for alert processing
        Thread.sleep(3000);

        // Check alert history
        System.out.println("\n--- Checking alert history ---");
        List<AlertHistoryRepository.AlertHistoryEntry> history = historyRepository.findByRuleId(testRule.getId(), 10);
        for (AlertHistoryRepository.AlertHistoryEntry entry : history) {
            System.out.printf("  Alert fired: count=%d, threshold=%d, time=%s%n",
                    entry.actualCount(), entry.thresholdCount(), Instant.ofEpochMilli(entry.firedAtMs()));
        }

        // Test histogram
        System.out.println("\n--- Testing histogram ---");
        testHistogram(searchService);

        // Cleanup
        alertScheduler.close();
        dispatcher.close();
        historyRepository.close();
        ruleRepository.close();
        luceneSink.close();

        System.out.println("\n=== Integration Test Complete ===");
    }

    private static void generateLogs(LuceneLogSink sink, int count, String type) {
        Random random = new Random();
        String[] services = {"billing-api", "user-service", "order-service", "notification-service", "auth-service"};
        String[] levels = {"INFO", "WARN", "DEBUG"};
        String[] messages = {
                "Request processed successfully",
                "Cache hit for key",
                "Database query executed",
                "External API call completed",
                "Background job finished"
        };

        for (int i = 0; i < count; i++) {
            String service = services[random.nextInt(services.length)];
            String level = levels[random.nextInt(levels.length)];
            String message = messages[random.nextInt(messages.length)];
            int responseTime = 50 + random.nextInt(200);

            sink.accept(new LogMessage(
                    System.currentTimeMillis() - random.nextInt(3600000),
                    level,
                    service,
                    message,
                    responseTime,
                    java.util.Map.of("traceId", "trace-" + random.nextInt(10000), "host", "host-" + random.nextInt(5))
            ));
        }
        System.out.println("Generated " + count + " " + type + " logs");
    }

    private static void generateErrorSpike(LuceneLogSink sink, int count) {
        Random random = new Random();
        String[] messages = {
                "Database connection timeout",
                "Payment gateway returned 500",
                "Circuit breaker opened",
                "Retry exhausted for payment",
                "Transaction rollback failed"
        };

        long now = System.currentTimeMillis();
        for (int i = 0; i < count; i++) {
            String message = messages[random.nextInt(messages.length)];
            int responseTime = 1000 + random.nextInt(5000); // > 1000ms

            sink.accept(new LogMessage(
                    now - random.nextInt(30000), // Within last 30 seconds
                    "ERROR",
                    "billing-api",
                    message,
                    responseTime,
                    java.util.Map.of("traceId", "trace-error-" + random.nextInt(1000), "host", "billing-host-1")
            ));
        }
        System.out.println("Generated " + count + " ERROR spike logs for billing-api with response_time > 1000");
    }

    private static void testSearch(LogSearchService searchService) {
        // Test 1: All ERROR logs
        var result1 = searchService.search("level:ERROR", 0, System.currentTimeMillis(), "timestamp", true, 0, 10);
        System.out.println("  Query 'level:ERROR': " + result1.totalHits() + " hits");

        // Test 2: billing-api errors
        var result2 = searchService.search("level:ERROR AND service:billing-api", 0, System.currentTimeMillis(), "timestamp", true, 0, 10);
        System.out.println("  Query 'level:ERROR AND service:billing-api': " + result2.totalHits() + " hits");

        // Test 3: response_time > 1000
        var result3 = searchService.search("response_time:>1000", 0, System.currentTimeMillis(), "timestamp", true, 0, 10);
        System.out.println("  Query 'response_time:>1000': " + result3.totalHits() + " hits");

        // Test 4: Combined query
        var result4 = searchService.search("level:ERROR AND service:billing-api AND response_time:>1000", 0, System.currentTimeMillis(), "timestamp", true, 0, 10);
        System.out.println("  Query 'level:ERROR AND service:billing-api AND response_time:>1000': " + result4.totalHits() + " hits");
    }

    private static void testHistogram(LogSearchService searchService) {
        long end = System.currentTimeMillis();
        long start = end - 3600000; // Last hour
        var histogram = searchService.getHistogram(start, end, 60000); // 1-minute buckets
        System.out.println("  Histogram buckets: " + histogram.size());
        long total = histogram.stream().mapToLong(b -> b.count()).sum();
        System.out.println("  Total events in histogram: " + total);
    }
}