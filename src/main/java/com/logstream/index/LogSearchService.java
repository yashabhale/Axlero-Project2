package com.logstream.index;

import com.logstream.ingestion.v1.LogMessage;
import com.logstream.ingestion.TimeSeriesBucket;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedNumericDocValues;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Collector;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.LongValues;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.SortField;
import org.apache.lucene.search.TopFieldDocs;
import org.apache.lucene.search.TopScoreDocCollector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * High-level search service for log queries, pagination, and time-series histograms.
 * Uses IndexManager for NRT search and provides a clean API for gRPC/REST layers.
 */
public final class LogSearchService {
    private static final Logger logger = LoggerFactory.getLogger(LogSearchService.class);

    private final IndexManager indexManager;
    private final QueryParserUtil queryParser;
    private final int defaultPageSize;
    private final int maxPageSize;

    // Cache for histogram buckets (key: "startMs:endMs:intervalMs")
    private final Map<String, List<TimeSeriesBucket>> histogramCache = new ConcurrentHashMap<>();

    public LogSearchService(IndexManager indexManager, QueryParserUtil queryParser, int defaultPageSize, int maxPageSize) {
        this.indexManager = indexManager;
        this.queryParser = queryParser;
        this.defaultPageSize = defaultPageSize;
        this.maxPageSize = maxPageSize;
    }

    /**
     * Search result container with hits, total count, and pagination info.
     */
    public record SearchResult(
            List<LogHit> hits,
            long totalHits,
            int page,
            int pageSize,
            boolean hasMore
    ) {}

    /**
     * Individual log hit with score and stored fields.
     */
    public record LogHit(
            String id,
            long timestamp,
            String level,
            String service,
            String message,
            int responseTime,
            Map<String, String> tags,
            float score
    ) {}

    /**
     * Searches logs with the given LQL query, time range, sorting, and pagination.
     *
     * @param lql LQL query string (e.g., "level:ERROR AND service:billing-api AND response_time:>1000")
     * @param startMs start timestamp (inclusive), 0 for no lower bound
     * @param endMs end timestamp (exclusive), 0 for no upper bound
     * @param sortField field to sort by ("timestamp", "response_time", "level", "service", or "score")
     * @param sortDesc true for descending, false for ascending
     * @param page 0-based page number
     * @param pageSize number of results per page (capped at maxPageSize)
     * @return SearchResult with hits and pagination info
     */
    public SearchResult search(String lql, long startMs, long endMs, String sortField, boolean sortDesc, int page, int pageSize) {
        int effectivePageSize = Math.min(pageSize > 0 ? pageSize : defaultPageSize, maxPageSize);
        int from = page * effectivePageSize;

        try {
            return indexManager.search(searcher -> {
                // Build the combined query
                Query query = buildCombinedQuery(lql, startMs, endMs);
                if (query == null) {
                    return new SearchResult(Collections.emptyList(), 0, page, effectivePageSize, false);
                }

                // Determine sort
                Sort sort = buildSort(sortField, sortDesc);

                // Execute search
                TopFieldDocs topDocs;
                if (sort.getSort().length == 1 && sort.getSort()[0].getType() == SortField.Type.SCORE) {
                    // Relevance sort - use TopScoreDocCollector
                    TopScoreDocCollector collector = TopScoreDocCollector.create(from + effectivePageSize);
                    searcher.search(query, collector);
                    topDocs = new TopFieldDocs(collector.getTotalHits(), collector.topDocs().scoreDocs, sort.getSort());
                } else {
                    // Field sort
                    topDocs = searcher.search(query, from + effectivePageSize, sort);
                }

                long totalHits = topDocs.totalHits.value;
                ScoreDoc[] scoreDocs = topDocs.scoreDocs;

                // Extract page results
                List<LogHit> hits = new ArrayList<>();
                int startIdx = Math.min(from, scoreDocs.length);
                int endIdx = Math.min(from + effectivePageSize, scoreDocs.length);

                for (int i = startIdx; i < endIdx; i++) {
                    ScoreDoc sd = scoreDocs[i];
                    Document doc = searcher.doc(sd.doc);
                    hits.add(documentToLogHit(doc, sd.score));
                }

                boolean hasMore = (from + effectivePageSize) < totalHits;
                return new SearchResult(hits, totalHits, page, effectivePageSize, hasMore);
            });
        } catch (IOException e) {
            logger.error("Search failed for query: {}", lql, e);
            throw new IllegalStateException("Search failed", e);
        }
    }

    /**
     * Builds a combined query from LQL + time range.
     */
    private Query buildCombinedQuery(String lql, long startMs, long endMs) {
        BooleanQuery.Builder builder = new BooleanQuery.Builder();

        // Add LQL query if present
        if (lql != null && !lql.isBlank()) {
            Query lqlQuery = queryParser.parse(lql);
            if (lqlQuery != null) {
                builder.add(lqlQuery, BooleanClause.Occur.MUST);
            }
        }

        // Add time range if specified
        if (startMs > 0 || endMs > 0) {
            long effectiveStart = startMs > 0 ? startMs : Long.MIN_VALUE;
            long effectiveEnd = endMs > 0 ? endMs - 1 : Long.MAX_VALUE;
            if (effectiveStart <= effectiveEnd) {
                builder.add(LongPoint.newRangeQuery("timestamp", effectiveStart, effectiveEnd), BooleanClause.Occur.MUST);
            }
        }

        BooleanQuery query = builder.build();
        return query.clauses().isEmpty() ? null : query;
    }

    /**
     * Builds a Sort object from field name and direction.
     */
    private Sort buildSort(String sortField, boolean sortDesc) {
        String field = sortField != null ? sortField : "timestamp";
        SortField.Type type;
        boolean missingLast = true;

        switch (field) {
            case "timestamp":
                type = SortField.Type.LONG;
                break;
            case "response_time":
                type = SortField.Type.INT;
                break;
            case "level":
            case "service":
                type = SortField.Type.STRING;
                break;
            case "score":
            default:
                return new Sort(SortField.FIELD_SCORE);
        }

        return new Sort(new SortField(field, type, sortDesc, missingLast));
    }

    /**
     * Converts a Lucene Document to a LogHit.
     */
    private LogHit documentToLogHit(Document doc, float score) {
        String id = doc.get("id");
        long timestamp = Long.parseLong(doc.get("timestamp"));
        String level = doc.get("level");
        String service = doc.get("service");
        String message = doc.get("message");
        int responseTime = Integer.parseInt(doc.get("response_time"));

        // Extract tags from stored fields
        Map<String, String> tags = new java.util.HashMap<>();
        for (String fieldName : new String[]{"tag_environment", "tag_region", "tag_sequence"}) {
            String value = doc.get(fieldName);
            if (value != null) {
                tags.put(fieldName.substring(4), value); // Remove "tag_" prefix
            }
        }
        // Also check for generic tags field
        String[] tagValues = doc.getValues("tags");
        if (tagValues != null) {
            for (String tag : tagValues) {
                int colonIdx = tag.indexOf(':');
                if (colonIdx > 0) {
                    tags.put(tag.substring(0, colonIdx), tag.substring(colonIdx + 1));
                }
            }
        }

        return new LogHit(id, timestamp, level, service, message, responseTime, tags, score);
    }

    /**
     * Gets a time-series histogram of log counts over the given range.
     * Uses SortedNumericDocValues on the timestamp field for fast aggregation.
     *
     * @param startMs start timestamp (inclusive)
     * @param endMs end timestamp (exclusive)
     * @param intervalMs bucket interval in milliseconds (e.g., 60000 for 1-minute buckets)
     * @return list of TimeSeriesBucket with minuteStartMs and count
     */
    public List<TimeSeriesBucket> getHistogram(long startMs, long endMs, long intervalMs) {
        if (startMs <= 0 || endMs <= startMs || intervalMs <= 0) {
            throw new IllegalArgumentException("Invalid histogram parameters");
        }

        String cacheKey = startMs + ":" + endMs + ":" + intervalMs;
        List<TimeSeriesBucket> cached = histogramCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        try {
            return indexManager.search(searcher -> {
                Query timeQuery = LongPoint.newRangeQuery("timestamp", startMs, endMs - 1);
                DirectoryReader reader = searcher.getIndexReader();

                // Calculate bucket boundaries
                long bucketCount = (endMs - startMs + intervalMs - 1) / intervalMs;
                if (bucketCount > 10000) {
                    // Too many buckets, cap it
                    bucketCount = 10000;
                    intervalMs = (endMs - startMs + bucketCount - 1) / bucketCount;
                }

                long[] buckets = new long[(int) bucketCount];

                // Iterate through all segments and collect timestamp values
                for (LeafReaderContext ctx : reader.leaves()) {
                    SortedNumericDocValues timestampValues = ctx.reader().getSortedNumericDocValues("timestamp");
                    if (timestampValues == null) {
                        continue;
                    }

                    // Create a collector that aggregates into our buckets
                    Collector collector = new Collector() {
                        private int docBase;

                        @Override
                        public void setScorer(org.apache.lucene.search.Scorer scorer) throws IOException {
                            // No scoring needed
                        }

                        @Override
                        public void collect(int doc) throws IOException {
                            int count = timestampValues.docValueCount(doc + docBase);
                            for (int i = 0; i < count; i++) {
                                long ts = timestampValues.nextValue();
                                if (ts >= startMs && ts < endMs) {
                                    int bucketIdx = (int) ((ts - startMs) / intervalMs);
                                    if (bucketIdx >= 0 && bucketIdx < buckets.length) {
                                        buckets[bucketIdx]++;
                                    }
                                }
                            }
                        }

                        @Override
                        public void setNextReader(LeafReaderContext context) throws IOException {
                            docBase = context.docBase;
                            timestampValues = context.reader().getSortedNumericDocValues("timestamp");
                        }

                        @Override
                        public boolean needsScores() {
                            return false;
                        }
                    };

                    searcher.search(timeQuery, collector);
                }

                // Build result list
                List<TimeSeriesBucket> result = new ArrayList<>();
                for (int i = 0; i < buckets.length; i++) {
                    long bucketStart = startMs + i * intervalMs;
                    result.add(new TimeSeriesBucket(bucketStart, buckets[i]));
                }

                // Cache for subsequent calls (simple LRU would be better for production)
                if (histogramCache.size() < 100) {
                    histogramCache.put(cacheKey, result);
                }

                return result;
            });
        } catch (IOException e) {
            logger.error("Histogram aggregation failed", e);
            throw new IllegalStateException("Histogram aggregation failed", e);
        }
    }

    /**
     * Gets facet counts for a field (e.g., level, service).
     * Uses SortedSetDocValues for fast counting.
     */
    public Map<String, Long> getFacets(String field, Query baseQuery, int maxFacets) {
        // Implementation would use Lucene Facets module
        // For now, return empty map - can be extended later
        return Collections.emptyMap();
    }

    /**
     * Clears the histogram cache.
     */
    public void clearHistogramCache() {
        histogramCache.clear();
    }
}