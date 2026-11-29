package com.logstream.index;

import com.logstream.ingestion.LogMessage;
import com.logstream.ingestion.LogSink;
import com.logstream.ingestion.TimeSeriesBucket;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.SortedNumericDocValuesField;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.util.BytesRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lucene-backed LogSink that indexes log messages for full-text search and analytics.
 * Dual-writes to a delegate sink (e.g., SQLite) for durability and to Lucene for search.
 * Thread-safe: delegates to IndexManager's synchronized write operations.
 */
public final class LuceneLogSink implements LogSink {
    private static final Logger logger = LoggerFactory.getLogger(LuceneLogSink.class);

    private final LogSink delegateSink;
    private final IndexManager indexManager;
    private final long flushIntervalDocs;
    private long docsSinceFlush = 0;

    public LuceneLogSink(LogSink delegateSink, IndexManager indexManager, long flushIntervalDocs) {
        this.delegateSink = Objects.requireNonNull(delegateSink, "delegateSink");
        this.indexManager = Objects.requireNonNull(indexManager, "indexManager");
        this.flushIntervalDocs = flushIntervalDocs;
    }

    @Override
    public void accept(LogMessage logMessage) {
        acceptAll(List.of(logMessage));
    }

    @Override
    public void acceptAll(List<LogMessage> logMessages) {
        Objects.requireNonNull(logMessages, "logMessages");
        if (logMessages.isEmpty()) {
            return;
        }

        // First, persist to delegate sink (SQLite) for durability
        delegateSink.acceptAll(logMessages);

        // Then index to Lucene
        try {
            indexManager.write(writer -> {
                for (LogMessage logMessage : logMessages) {
                    Document doc = toDocument(logMessage);
                    writer.addDocument(doc);
                }
            });
            docsSinceFlush += logMessages.size();

            // Periodic commit for durability
            if (docsSinceFlush >= flushIntervalDocs) {
                indexManager.commit();
                docsSinceFlush = 0;
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to index logs to Lucene", exception);
        }
    }

    @Override
    public List<TimeSeriesBucket> countLogsByMinute(long startTimestampMs, long endTimestampMs) {
        // Delegate to SQLite for time-series aggregation (more efficient for this use case)
        return delegateSink.countLogsByMinute(startTimestampMs, endTimestampMs);
    }

    @Override
    public void close() {
        try {
            // Final commit before closing
            if (docsSinceFlush > 0) {
                indexManager.commit();
            }
        } catch (IOException exception) {
            logger.error("Failed to commit final index changes", exception);
        } finally {
            try {
                indexManager.close();
            } catch (IOException exception) {
                logger.error("Failed to close Lucene index", exception);
            }
            delegateSink.close();
        }
    }

    /**
     * Converts a LogMessage protobuf to a Lucene Document with appropriate field types.
     * Field mapping:
     * - id: StringField (stored, not indexed) - unique document identifier
     * - timestamp: LongPoint + SortedNumericDocValues (range queries, sorting, histogram)
     * - level: StringField + SortedSetDocValues (exact filter, faceting)
     * - service: StringField + SortedSetDocValues (exact filter, faceting)
     * - message: TextField (full-text search, analyzed)
     * - response_time: LongPoint + SortedNumericDocValues (numeric range queries)
     * - tags: dynamic StringField per key:value (exact filter)
     */
    private Document toDocument(LogMessage logMessage) {
        Document doc = new Document();

        // Generate a unique ID: timestamp + service + hash of message
        String docId = logMessage.getTimestamp() + "_" + logMessage.getService() + "_" + logMessage.getMessage().hashCode();
        doc.add(new StringField("id", docId, Field.Store.YES));

        // Timestamp: LongPoint for range queries, SortedNumericDocValues for sorting/histogram
        long timestamp = logMessage.getTimestamp();
        doc.add(new LongPoint("timestamp", timestamp));
        doc.add(new SortedNumericDocValuesField("timestamp", timestamp));
        // Also store for retrieval
        doc.add(new StoredField("timestamp", timestamp));

        // Level: StringField for exact match, SortedSetDocValues for faceting
        String level = logMessage.getLevel().name();
        doc.add(new StringField("level", level, Field.Store.YES));
        doc.add(new SortedSetDocValuesField("level", new BytesRef(level)));

        // Service: StringField for exact match, SortedSetDocValues for faceting
        String service = logMessage.getService();
        doc.add(new StringField("service", service, Field.Store.YES));
        doc.add(new SortedSetDocValuesField("service", new BytesRef(service)));

        // Message: TextField for full-text search (analyzed with StandardAnalyzer)
        String message = logMessage.getMessage();
        doc.add(new TextField("message", message, Field.Store.YES));

        // Response time: LongPoint for range queries, SortedNumericDocValues for sorting
        int responseTime = logMessage.getResponseTime();
        doc.add(new LongPoint("response_time", responseTime));
        doc.add(new SortedNumericDocValuesField("response_time", responseTime));
        doc.add(new StoredField("response_time", responseTime));

        // Tags: dynamic fields as "tag_<key>" with StringField for exact match
        for (Map.Entry<String, String> tag : logMessage.getTagsMap().entrySet()) {
            String tagKey = "tag_" + sanitizeFieldName(tag.getKey());
            String tagValue = tag.getValue();
            doc.add(new StringField(tagKey, tagValue, Field.Store.YES));
            // Also add a combined field for key:value search
            String combinedTag = tag.getKey() + ":" + tagValue;
            doc.add(new StringField("tags", combinedTag, Field.Store.YES));
            doc.add(new SortedSetDocValuesField("tags", new BytesRef(combinedTag)));
        }

        return doc;
    }

    /**
     * Sanitizes a tag key to be a valid Lucene field name.
     * Replaces non-alphanumeric characters with underscore.
     */
    private String sanitizeFieldName(String name) {
        return name.replaceAll("[^a-zA-Z0-9_]", "_");
    }
}