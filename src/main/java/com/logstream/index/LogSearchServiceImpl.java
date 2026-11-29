package com.logstream.index;

import com.logstream.search.v1.GetHistogramRequest;
import com.logstream.search.v1.GetHistogramResponse;
import com.logstream.search.v1.HistogramBucket;
import com.logstream.search.v1.LogHit;
import com.logstream.search.v1.LogSearchServiceGrpc;
import com.logstream.search.v1.SearchLogsRequest;
import com.logstream.search.v1.SearchLogsResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * gRPC implementation of the LogSearchService.
 * Delegates to LogSearchService for actual search logic.
 */
public final class LogSearchServiceImpl extends LogSearchServiceGrpc.LogSearchServiceImplBase {
    private static final Logger logger = LoggerFactory.getLogger(LogSearchServiceImpl.class);

    private final LogSearchService searchService;
    private final int defaultPageSize;
    private final int maxPageSize;

    public LogSearchServiceImpl(LogSearchService searchService, int defaultPageSize, int maxPageSize) {
        this.searchService = searchService;
        this.defaultPageSize = defaultPageSize;
        this.maxPageSize = maxPageSize;
    }

    @Override
    public void searchLogs(SearchLogsRequest request, StreamObserver<SearchLogsResponse> responseObserver) {
        try {
            String query = request.getQuery();
            long startMs = request.getStartTimestampMs();
            long endMs = request.getEndTimestampMs();
            String sortField = request.getSortField();
            boolean sortDesc = request.getSortDesc();
            int page = request.getPage();
            int pageSize = request.getPageSize();

            // Validate pagination
            if (page < 0) {
                responseObserver.onError(Status.INVALID_ARGUMENT
                        .withDescription("Page must be non-negative")
                        .asRuntimeException());
                return;
            }
            if (pageSize <= 0) {
                pageSize = defaultPageSize;
            }
            if (pageSize > maxPageSize) {
                pageSize = maxPageSize;
            }

            // Validate time range
            if (startMs < 0 || (endMs > 0 && endMs <= startMs)) {
                responseObserver.onError(Status.INVALID_ARGUMENT
                        .withDescription("Invalid time range: start must be >= 0 and end > start")
                        .asRuntimeException());
                return;
            }

            // Execute search
            LogSearchService.SearchResult result = searchService.search(
                    query, startMs, endMs, sortField, sortDesc, page, pageSize
            );

            // Convert to protobuf
            List<LogHit> hitProtos = result.hits().stream()
                    .map(this::toProto)
                    .collect(Collectors.toList());

            SearchLogsResponse response = SearchLogsResponse.newBuilder()
                    .addAllHits(hitProtos)
                    .setTotalHits(result.totalHits())
                    .setPage(result.page())
                    .setPageSize(result.pageSize())
                    .setHasMore(result.hasMore())
                    .build();

            responseObserver.onNext(response);
            responseObserver.onCompleted();

        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (Exception e) {
            logger.error("Search failed", e);
            responseObserver.onError(Status.INTERNAL
                    .withDescription("Search failed: " + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void getHistogram(GetHistogramRequest request, StreamObserver<GetHistogramResponse> responseObserver) {
        try {
            long startMs = request.getStartTimestampMs();
            long endMs = request.getEndTimestampMs();
            long intervalMs = request.getIntervalMs();

            // Validate
            if (startMs < 0 || endMs <= startMs) {
                responseObserver.onError(Status.INVALID_ARGUMENT
                        .withDescription("Invalid time range: start must be >= 0 and end > start")
                        .asRuntimeException());
                return;
            }
            if (intervalMs <= 0) {
                intervalMs = 60_000; // Default to 1 minute
            }
            // Cap interval to reasonable range
            if (intervalMs < 1000) {
                intervalMs = 1000;
            }
            if (intervalMs > 24 * 60 * 60 * 1000) {
                intervalMs = 24 * 60 * 60 * 1000;
            }

            // Execute histogram
            List<TimeSeriesBucket> buckets = searchService.getHistogram(startMs, endMs, intervalMs);

            // Convert to protobuf
            List<HistogramBucket> bucketProtos = buckets.stream()
                    .map(b -> HistogramBucket.newBuilder()
                            .setBucketStartMs(b.minuteStartMs())
                            .setCount(b.count())
                            .build())
                    .collect(Collectors.toList());

            GetHistogramResponse response = GetHistogramResponse.newBuilder()
                    .addAllBuckets(bucketProtos)
                    .build();

            responseObserver.onNext(response);
            responseObserver.onCompleted();

        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (Exception e) {
            logger.error("Histogram failed", e);
            responseObserver.onError(Status.INTERNAL
                    .withDescription("Histogram failed: " + e.getMessage())
                    .asRuntimeException());
        }
    }

    private LogHit toProto(LogSearchService.LogHit hit) {
        return LogHit.newBuilder()
                .setId(hit.id())
                .setTimestamp(hit.timestamp())
                .setLevel(hit.level())
                .setService(hit.service())
                .setMessage(hit.message())
                .setResponseTime(hit.responseTime())
                .putAllTags(hit.tags())
                .setScore(hit.score())
                .build();
    }
}