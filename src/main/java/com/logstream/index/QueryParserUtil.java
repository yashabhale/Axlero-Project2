package com.logstream.index;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.queryparser.classic.MultiFieldQueryParser;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.LongPoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses Log Query Language (LQL) into Lucene Query objects.
 * LQL syntax examples:
 * - `level:ERROR AND service:billing-api`
 * - `response_time:>1000`
 * - `message:"payment failed" AND level:ERROR`
 * - `service:auth-service AND (level:ERROR OR level:WARN)`
 * - `tags:environment:production`
 *
 * Supported field operators:
 * - `field:value` - exact match (StringField) or full-text (TextField for message)
 * - `field:>N`, `field:>=N`, `field:<N`, `field:<=N` - numeric range (LongPoint)
 * - `field:"phrase"` - phrase query (TextField)
 * - Boolean operators: AND, OR, NOT (case-insensitive)
 * - Parentheses for grouping
 */
public final class QueryParserUtil {
    private static final Logger logger = LoggerFactory.getLogger(QueryParserUtil.class);

    // Pattern for field:operatorValue (e.g., response_time:>1000, level:ERROR)
    private static final Pattern FIELD_OP_PATTERN = Pattern.compile(
            "^(\\w+):([<>]=?)(-?\\d+)$"
    );

    // Pattern for field:"quoted phrase"
    private static final Pattern FIELD_PHRASE_PATTERN = Pattern.compile(
            "^(\\w+):\"([^\"]+)\"$"
    );

    // Pattern for field:value (simple)
    private static final Pattern FIELD_VALUE_PATTERN = Pattern.compile(
            "^(\\w+):(.+)$"
    );

    private final StandardAnalyzer analyzer;
    private final MultiFieldQueryParser multiFieldParser;

    public QueryParserUtil(StandardAnalyzer analyzer) {
        this.analyzer = analyzer;
        // Default fields for full-text search when no field prefix is specified
        this.multiFieldParser = new MultiFieldQueryParser(
                new String[]{"message", "service", "level", "tags"},
                analyzer
        );
        // Allow leading wildcards (e.g., *error*)
        this.multiFieldParser.setAllowLeadingWildcard(true);
    }

    /**
     * Parses an LQL query string into a Lucene Query.
     *
     * @param lql the LQL query string
     * @return Lucene Query object, or null if query is empty/blank
     * @throws IllegalArgumentException if query syntax is invalid
     */
    public Query parse(String lql) {
        if (lql == null || lql.isBlank()) {
            return null;
        }

        String trimmed = lql.trim();
        if (trimmed.isEmpty()) {
            return null;
        }

        try {
            return parseQuery(trimmed);
        } catch (ParseException e) {
            logger.warn("Failed to parse LQL query: {}", lql, e);
            throw new IllegalArgumentException("Invalid query syntax: " + e.getMessage(), e);
        }
    }

    /**
     * Core parsing logic that handles boolean operators, field operators, and numeric ranges.
     */
    private Query parseQuery(String lql) throws ParseException {
        // Split by boolean operators while preserving them
        List<String> tokens = tokenize(lql);
        if (tokens.isEmpty()) {
            return null;
        }

        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        BooleanClause.Occur currentOccur = BooleanClause.Occur.MUST; // Default to AND
        int i = 0;

        while (i < tokens.size()) {
            String token = tokens.get(i);

            // Handle boolean operators
            if (token.equalsIgnoreCase("AND")) {
                currentOccur = BooleanClause.Occur.MUST;
                i++;
                continue;
            } else if (token.equalsIgnoreCase("OR")) {
                currentOccur = BooleanClause.Occur.SHOULD;
                i++;
                continue;
            } else if (token.equalsIgnoreCase("NOT")) {
                currentOccur = BooleanClause.Occur.MUST_NOT;
                i++;
                continue;
            } else if (token.equals("(")) {
                // Find matching closing parenthesis
                int depth = 1;
                int j = i + 1;
                while (j < tokens.size() && depth > 0) {
                    if (tokens.get(j).equals("(")) depth++;
                    else if (tokens.get(j).equals(")")) depth--;
                    j++;
                }
                if (depth != 0) {
                    throw new ParseException("Unmatched parenthesis in query");
                }
                // Recursively parse subquery
                String subQuery = String.join(" ", tokens.subList(i + 1, j - 1));
                Query subQueryObj = parseQuery(subQuery);
                if (subQueryObj != null) {
                    builder.add(subQueryObj, currentOccur);
                }
                currentOccur = BooleanClause.Occur.MUST; // Reset to default
                i = j;
                continue;
            }

            // Parse field:value or field:opN
            Query fieldQuery = parseFieldToken(token);
            if (fieldQuery != null) {
                builder.add(fieldQuery, currentOccur);
                currentOccur = BooleanClause.Occur.MUST; // Reset to default after a term
            } else {
                // Fallback: treat as full-text search across default fields
                Query fullTextQuery = multiFieldParser.parse(QueryParser.escape(token));
                builder.add(fullTextQuery, currentOccur);
                currentOccur = BooleanClause.Occur.MUST;
            }
            i++;
        }

        BooleanQuery query = builder.build();
        // If only SHOULD clauses, require at least one match
        if (query.clauses().stream().allMatch(c -> c.getOccur() == BooleanClause.Occur.SHOULD)) {
            query = new BooleanQuery.Builder()
                    .add(query, BooleanClause.Occur.MUST)
                    .setMinimumNumberShouldMatch(1)
                    .build();
        }
        return query;
    }

    /**
     * Tokenizes the query string preserving boolean operators, parentheses, and field:value tokens.
     * Handles quoted phrases.
     */
    private List<String> tokenize(String query) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        char quoteChar = 0;

        for (int i = 0; i < query.length(); i++) {
            char c = query.charAt(i);

            if ((c == '"' || c == '\'') && (i == 0 || query.charAt(i - 1) != '\\')) {
                if (!inQuotes) {
                    inQuotes = true;
                    quoteChar = c;
                    current.append(c);
                } else if (c == quoteChar) {
                    inQuotes = false;
                    current.append(c);
                    quoteChar = 0;
                } else {
                    current.append(c);
                }
            } else if (Character.isWhitespace(c) && !inQuotes) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else if (!inQuotes && (c == '(' || c == ')')) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add(String.valueOf(c));
            } else {
                current.append(c);
            }
        }

        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }

        return tokens;
    }

    /**
     * Parses a single field token (e.g., "level:ERROR", "response_time:>1000", "message:\"payment failed\"").
     * Returns null if the token doesn't match a known field pattern (caller should fall back to full-text).
     */
    private Query parseFieldToken(String token) {
        // Check for numeric range operator: field:>N, field:>=N, field:<N, field:<=N
        Matcher rangeMatcher = FIELD_OP_PATTERN.matcher(token);
        if (rangeMatcher.matches()) {
            String field = rangeMatcher.group(1);
            String operator = rangeMatcher.group(2);
            long value = Long.parseLong(rangeMatcher.group(3));

            // Only support numeric range on known numeric fields
            if ("response_time".equals(field) || "timestamp".equals(field)) {
                return switch (operator) {
                    case ">" -> LongPoint.newRangeQuery(field, value + 1, Long.MAX_VALUE);
                    case ">=" -> LongPoint.newRangeQuery(field, value, Long.MAX_VALUE);
                    case "<" -> LongPoint.newRangeQuery(field, Long.MIN_VALUE, value - 1);
                    case "<=" -> LongPoint.newRangeQuery(field, Long.MIN_VALUE, value);
                    default -> null;
                };
            }
            // For non-numeric fields, fall through to exact match
        }

        // Check for field:"quoted phrase"
        Matcher phraseMatcher = FIELD_PHRASE_PATTERN.matcher(token);
        if (phraseMatcher.matches()) {
            String field = phraseMatcher.group(1);
            String phrase = phraseMatcher.group(2);
            if ("message".equals(field)) {
                QueryParser parser = new QueryParser("message", analyzer);
                parser.setAllowLeadingWildcard(true);
                try {
                    return parser.parse("\"" + QueryParser.escape(phrase) + "\"");
                } catch (ParseException e) {
                    logger.warn("Failed to parse phrase query: {}", token, e);
                }
            }
            // For other fields, treat as exact match
        }

        // Check for field:value (simple)
        Matcher valueMatcher = FIELD_VALUE_PATTERN.matcher(token);
        if (valueMatcher.matches()) {
            String field = valueMatcher.group(1);
            String value = valueMatcher.group(2);

            // Remove surrounding quotes if present
            if ((value.startsWith("\"") && value.endsWith("\"")) ||
                (value.startsWith("'") && value.endsWith("'"))) {
                value = value.substring(1, value.length() - 1);
            }

            // Known exact-match fields (StringField)
            if ("level".equals(field) || "service".equals(field) || field.startsWith("tag_") || "tags".equals(field)) {
                return new org.apache.lucene.search.TermQuery(
                        new org.apache.lucene.index.Term(field, value)
                );
            }

            // Message field: full-text search
            if ("message".equals(field)) {
                try {
                    return multiFieldParser.parse(value);
                } catch (ParseException e) {
                    logger.warn("Failed to parse message query: {}", token, e);
                }
            }
        }

        return null;
    }

    /**
     * Creates a time-range query for the timestamp field.
     */
    public static Query newTimeRangeQuery(long startMs, long endMs) {
        return LongPoint.newRangeQuery("timestamp", startMs, endMs - 1);
    }

    /**
     * Creates a numeric range query for response_time.
     */
    public static Query newResponseTimeRangeQuery(Long min, Long max) {
        long minVal = min != null ? min : Long.MIN_VALUE;
        long maxVal = max != null ? max : Long.MAX_VALUE;
        return LongPoint.newRangeQuery("response_time", minVal, maxVal);
    }

    /**
     * Creates an exact match query for a StringField.
     */
    public static Query newExactMatchQuery(String field, String value) {
        return new org.apache.lucene.search.TermQuery(new org.apache.lucene.index.Term(field, value));
    }

    /**
     * Creates a terms query for multiple values (OR).
     */
    public static Query newTermsQuery(String field, List<String> values) {
        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (String value : values) {
            builder.add(newExactMatchQuery(field, value), BooleanClause.Occur.SHOULD);
        }
        return builder.build();
    }
}