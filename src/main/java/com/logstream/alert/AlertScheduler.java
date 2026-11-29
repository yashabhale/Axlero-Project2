package com.logstream.alert;

import com.logstream.index.LogSearchService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Schedules and runs alert rule evaluations at configured intervals.
 * Handles cooldown/deduplication to prevent alert spam.
 */
public final class AlertScheduler implements AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(AlertScheduler.class);

    private final AlertRuleRepository ruleRepository;
    private final AlertHistoryRepository historyRepository;
    private final AlertEvaluator evaluator;
    private final AlertDispatcher dispatcher;
    private final LogSearchService searchService;
    private final ScheduledExecutorService scheduler;
    private final Map<String, ScheduledFuture<?>> scheduledTasks = new ConcurrentHashMap<>();
    private final Map<String, Long> lastFiredCache = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);

    public AlertScheduler(AlertRuleRepository ruleRepository,
                          AlertHistoryRepository historyRepository,
                          AlertEvaluator evaluator,
                          AlertDispatcher dispatcher,
                          LogSearchService searchService,
                          int poolSize) {
        this.ruleRepository = ruleRepository;
        this.historyRepository = historyRepository;
        this.evaluator = evaluator;
        this.dispatcher = dispatcher;
        this.searchService = searchService;
        this.scheduler = Executors.newScheduledThreadPool(poolSize, r -> {
            Thread t = new Thread(r, "alert-scheduler");
            t.setDaemon(true);
            return t;
        });
    }

    public AlertRuleRepository getRuleRepository() {
        return ruleRepository;
    }

    public AlertHistoryRepository getHistoryRepository() {
        return historyRepository;
    }

/**
 * Schedules and runs alert rule evaluations at configured intervals.
 * Handles cooldown/deduplication to prevent alert spam.
 */
public final class AlertScheduler implements AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(AlertScheduler.class);

    private final AlertRuleRepository ruleRepository;
    private final AlertHistoryRepository historyRepository;
    private final AlertEvaluator evaluator;
    private final AlertDispatcher dispatcher;
    private final LogSearchService searchService;
    private final ScheduledExecutorService scheduler;
    private final Map<String, ScheduledFuture<?>> scheduledTasks = new ConcurrentHashMap<>();
    private final Map<String, Long> lastFiredCache = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);

    public AlertScheduler(AlertRuleRepository ruleRepository,
                          AlertHistoryRepository historyRepository,
                          AlertEvaluator evaluator,
                          AlertDispatcher dispatcher,
                          LogSearchService searchService,
                          int poolSize) {
        this.ruleRepository = ruleRepository;
        this.historyRepository = historyRepository;
        this.evaluator = evaluator;
        this.dispatcher = dispatcher;
        this.searchService = searchService;
        this.scheduler = Executors.newScheduledThreadPool(poolSize, r -> {
            Thread t = new Thread(r, "alert-scheduler");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * Starts the scheduler and loads all enabled rules.
     */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            logger.warn("Alert scheduler already running");
            return;
        }

        try {
            List<AlertRule> rules = ruleRepository.findEnabled();
            for (AlertRule rule : rules) {
                scheduleRule(rule);
            }
            logger.info("Alert scheduler started with {} rules", rules.size());
        } catch (Exception e) {
            running.set(false);
            logger.error("Failed to start alert scheduler", e);
            throw new IllegalStateException("Failed to start alert scheduler", e);
        }
    }

    /**
     * Stops the scheduler and cancels all scheduled tasks.
     */
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }

        for (ScheduledFuture<?> future : scheduledTasks.values()) {
            future.cancel(false);
        }
        scheduledTasks.clear();
        logger.info("Alert scheduler stopped");
    }

    /**
     * Schedules a single rule for periodic evaluation.
     */
    public void scheduleRule(AlertRule rule) {
        if (!rule.isEnabled()) {
            unscheduleRule(rule.getId());
            return;
        }

        // Cancel existing task if any
        unscheduleRule(rule.getId());

        // Load last fired time from history for cooldown
        try {
            historyRepository.findLastFired(rule.getId()).ifPresent(entry ->
                    lastFiredCache.put(rule.getId(), entry.firedAtMs())
            );
        } catch (Exception e) {
            logger.warn("Failed to load last fired time for rule {}", rule.getId(), e);
        }

        long initialDelay = 0; // Run immediately on start
        long period = rule.getScheduleSeconds();

        ScheduledFuture<?> future = scheduler.scheduleAtFixedRate(
                () -> evaluateAndDispatch(rule),
                initialDelay,
                period,
                TimeUnit.SECONDS
        );

        scheduledTasks.put(rule.getId(), future);
        logger.info("Scheduled alert rule '{}' every {} seconds", rule.getName(), period);
    }

    /**
     * Unschedules a rule.
     */
    public void unscheduleRule(String ruleId) {
        ScheduledFuture<?> future = scheduledTasks.remove(ruleId);
        if (future != null) {
            future.cancel(false);
            lastFiredCache.remove(ruleId);
            logger.info("Unscheduled alert rule {}", ruleId);
        }
    }

    /**
     * Evaluates a rule and dispatches notification if threshold exceeded and not in cooldown.
     */
    private void evaluateAndDispatch(AlertRule rule) {
        if (!running.get()) {
            return;
        }

        try {
            // Check cooldown
            Long lastFired = lastFiredCache.get(rule.getId());
            long now = System.currentTimeMillis();
            long cooldownMs = rule.getCooldownMinutes() * 60_000L;

            if (lastFired != null && (now - lastFired) < cooldownMs) {
                logger.debug("Alert rule '{}' in cooldown ({}ms remaining)",
                        rule.getName(), cooldownMs - (now - lastFired));
                return;
            }

            // Evaluate
            AlertEvaluator.EvaluationResult result = evaluator.evaluate(rule);

            if (result.hasError()) {
                logger.warn("Alert rule '{}' evaluation error: {}", rule.getName(), result.error());
                return;
            }

            if (result.thresholdExceeded()) {
                // Get sample logs for context
                LogSearchService.SearchResult searchResult = searchService.search(
                        rule.getQuery(),
                        result.windowStartMs(),
                        result.windowEndMs(),
                        "timestamp",
                        true,
                        0,
                        5
                );

                // Record in history
                long historyId = historyRepository.recordFiredAlert(
                        rule, result.actualCount(), result.windowStartMs(), result.windowEndMs(),
                        searchResult.hits()
                );

                // Update cooldown cache
                lastFiredCache.put(rule.getId(), now);

                // Dispatch notifications
                dispatcher.dispatch(rule, result, searchResult.hits()).join();

                logger.info("Alert '{}' fired: count={}, threshold={}, historyId={}",
                        rule.getName(), result.actualCount(), rule.getThresholdCount(), historyId);
            }

        } catch (Exception e) {
            logger.error("Error evaluating alert rule '{}': {}", rule.getName(), e.getMessage(), e);
        }
    }

    /**
     * Manually triggers evaluation of a rule (for testing or manual fire).
     */
    public void triggerRule(String ruleId) {
        try {
            ruleRepository.findById(ruleId).ifPresent(rule -> {
                logger.info("Manually triggering alert rule '{}'", rule.getName());
                evaluateAndDispatch(rule);
            });
        } catch (Exception e) {
            logger.error("Failed to trigger rule {}", ruleId, e);
        }
    }

    /**
     * Adds or updates a rule and reschedules it.
     */
    public void addOrUpdateRule(AlertRule rule) {
        try {
            if (ruleRepository.findById(rule.getId()).isPresent()) {
                ruleRepository.update(rule);
            } else {
                ruleRepository.create(rule);
            }
            scheduleRule(rule);
        } catch (Exception e) {
            logger.error("Failed to add/update rule {}", rule.getId(), e);
            throw new IllegalStateException("Failed to add/update rule", e);
        }
    }

    /**
     * Removes a rule and unschedules it.
     */
    public void removeRule(String ruleId) {
        unscheduleRule(ruleId);
        try {
            ruleRepository.delete(ruleId);
        } catch (Exception e) {
            logger.error("Failed to delete rule {}", ruleId, e);
        }
    }

    /**
     * Enables or disables a rule.
     */
    public void setRuleEnabled(String ruleId, boolean enabled) {
        try {
            ruleRepository.findById(ruleId).ifPresent(rule -> {
                AlertRule updated = rule.toBuilder().enabled(enabled).build();
                ruleRepository.update(updated);
                if (enabled) {
                    scheduleRule(updated);
                } else {
                    unscheduleRule(ruleId);
                }
            });
        } catch (Exception e) {
            logger.error("Failed to set rule enabled state", e);
        }
    }

    @Override
    public void close() {
        stop();
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public int getScheduledRuleCount() {
        return scheduledTasks.size();
    }
}