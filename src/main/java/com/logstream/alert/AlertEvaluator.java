package com.logstream.alert;

import com.logstream.index.LogSearchService;
import com.logstream.index.QueryParserUtil;

import org.apache.lucene.search.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;

/**
 * Evaluates alert rules by executing queries against the search index
 * and comparing results against thresholds.
 */
public final class AlertEvaluator {
    private static final Logger logger = LoggerFactory.getLogger(AlertEvaluator.class);

    private final LogSearchService searchService;
    private final QueryParserUtil queryParser;

    public AlertEvaluator(LogSearchService searchService, QueryParserUtil queryParser) {
        this.searchService = searchService;
        this.queryParser = queryParser;
    }

    /**
     * Evaluates a single alert rule.
     *
     * @param rule the alert rule to evaluate
     * @return EvaluationResult with the actual count and whether threshold was exceeded
     */
    public EvaluationResult evaluate(AlertRule rule) {
        long now = System.currentTimeMillis();
        long windowStartMs = now - (rule.getWindowMinutes() * 60_000L);
        long windowEndMs = now;

        try {
            // Parse the LQL query
            Query query = queryParser.parse(rule.getQuery());
            if (query == null) {
                logger.warn("Alert rule '{}' has empty query, skipping", rule.getName());
                return new EvaluationResult(rule, 0, windowStartMs, windowEndMs, false, "Empty query");
            }

            // Execute search with time range
            LogSearchService.SearchResult result = searchService.search(
                    rule.getQuery(),
                    windowStartMs,
                    windowEndMs,
                    "timestamp",
                    true, // sort desc (newest first)
                    0,    // page 0
                    10    // only need count + few samples
            );

            int actualCount = (int) result.totalHits();
            boolean thresholdExceeded = actualCount >= rule.getThresholdCount();

            logger.debug("Alert rule '{}': count={}, threshold={}, exceeded={}",
                    rule.getName(), actualCount, rule.getThresholdCount(), thresholdExceeded);

            return new EvaluationResult(
                    rule,
                    actualCount,
                    windowStartMs,
                    windowEndMs,
                    thresholdExceeded,
                    null
            );

        } catch (Exception e) {
            logger.error("Failed to evaluate alert rule '{}': {}", rule.getName(), e.getMessage(), e);
            return new EvaluationResult(rule, 0, windowStartMs, windowEndMs, false, e.getMessage());
        }
    }

    /**
     * Result of an alert rule evaluation.
     */
    public record EvaluationResult(
            AlertRule rule,
            int actualCount,
            long windowStartMs,
            long windowEndMs,
            boolean thresholdExceeded,
            String error
    ) {
        public boolean hasError() { return error != null; }
        public List<LogSearchService.LogHit> getSampleLogs() { return List.of(); } // Would need to be populated from search result
    }
}