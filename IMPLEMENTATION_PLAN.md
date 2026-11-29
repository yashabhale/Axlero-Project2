# LogStream Implementation Plan

## Current State Analysis

### ✅ Completed (Module 1: Log Ingestion)
- **gRPC Proto Definition** (`log_ingestion.proto`): LogMessage with timestamp, level, service, message, response_time, tags
- **Streaming Ingestion** (`IngestLog`): Batch-flushing (256), validation, error handling
- **Batch Ingestion** (`IngestBatchLogs`): Validation, bulk accept
- **Time-series Aggregation** (`GetLogCountsByMinute`): Minute-bucket counts with zero-fill
- **SQLite Persistence** (`SqliteLogSink`): WAL mode, indexed schema, transactional writes
- **In-Memory Sink** (`InMemoryLogSink`): For testing
- **Test Coverage**: Unit, integration, validation, batch tests

### ✅ Completed (Module 4: Frontend Shell)
- **React + Vite + ECharts** setup
- **SearchPanel**: Query input, time-range selector, quick filters, LQL syntax hints
- **ResultsTable**: Paginated log table, expandable rows, log volume histogram (client-side)
- **Sidebar/Topbar**: Navigation, workspace picker, stats cards
- **Mock Data**: 18 sample logs with realistic fields

### ❌ Missing / Incomplete

| Module | Component | Status |
|--------|-----------|--------|
| **2. Search & Indexing** | Lucene IndexWriter/Reader lifecycle | ❌ Not started |
| | Field mapping (StringField, TextField, LongPoint, SortedNumericDocValues) | ❌ Not started |
| | Query parser (boolean + numeric range: `level:ERROR AND response_time:>1000`) | ❌ Not started |
| | SearcherManager + NRT (near-real-time) search | ❌ Not started |
| | Sorting, pagination, total hit counts | ❌ Not started |
| | Histogram/bucket aggregations (time-series) | ❌ Not started |
| | REST/gRPC search API endpoint | ❌ Not started |
| **3. Alerting Engine** | Alert rule model (query, threshold, window, schedule) | ❌ Not started |
| | Scheduled task runner (Spring @Scheduled or ScheduledExecutorService) | ❌ Not started |
| | Query evaluation over time windows | ❌ Not started |
| | Cooldown/deduplication logic | ❌ Not started |
| | Webhook/email dispatchers | ❌ Not started |
| | Alert CRUD API + persistence | ❌ Not started |
| **4. Dashboard Integration** | Connect SearchPanel → backend search API | ❌ Not started |
| | Connect ResultsTable → backend search results (server-side pagination) | ❌ Not started |
| | Connect LogVolumeChart → backend histogram API | ❌ Not started |
| | Alert rule management UI (CRUD, status, history) | ❌ Not started |
| | Real-time/live tail via gRPC streaming | ❌ Not started |
| **Integration** | Lucene index sync with SQLite (dual-write or CDC) | ❌ Not started |
| | End-to-end test with synthetic spike (500 errors, billing-api, response_time>1000) | ❌ Not started |

---

## Implementation Order (Dependencies Resolved)

### Phase 1: Lucene Indexing & Search Engine (Foundation for Alerting + Dashboard)
1. **Add Lucene dependencies** to `pom.xml` (lucene-core, lucene-analyzers-common, lucene-queryparser, lucene-queries, lucene-suggest)
2. **Create `LuceneLogSink`** implementing `LogSink` — dual-write to SQLite + Lucene
3. **Define Lucene schema**: Document → Fields mapping
   - `timestamp` → `LongPoint` + `SortedNumericDocValues` (range queries, sorting)
   - `level` → `StringField` (exact filter) + `SortedSetDocValues` (facets)
   - `service` → `StringField` + `SortedSetDocValues`
   - `message` → `TextField` (full-text, StandardAnalyzer)
   - `response_time` → `LongPoint` + `SortedNumericDocValues` (numeric range)
   - `tags` → `StringField` per key:value (dynamic)
   - `id` → `StringField` (stored, for retrieval)
4. **Implement `IndexManager`**: `IndexWriter` (buffered, commit policy), `SearcherManager` (NRT refresh), lifecycle (open/close)
5. **Implement `LogSearchService`**:
   - Query parsing: `QueryParser` for text + custom parser for `field:opN` (numeric range)
   - Boolean query composition (AND/OR/NOT)
   - Search: `TopFieldDocs` for sorting, `TopScoreDocCollector` for relevance
   - Pagination: `searchAfter` (deep paging) or `from/size`
   - Histogram aggregation: `LongValues` + manual bucketing or `Lucene Facets` module
6. **Add gRPC Search Service** (new proto + service):
   - `SearchLogs(SearchRequest) returns (SearchResponse)` — query, time range, sort, page
   - `GetHistogram(HistogramRequest) returns (HistogramResponse)` — buckets over time range
7. **Wire into `LogIngestionServer`**: Start `IndexManager`, inject `LuceneLogSink`, expose search service

### Phase 2: Alerting Engine
1. **Alert Rule Model** (POJO + persistence):
   - `id`, `name`, `query` (LQL), `threshold` (count), `windowMinutes`, `scheduleCron`, `cooldownMinutes`, `enabled`, `webhookUrl`, `emailRecipients`
   - SQLite table `alert_rules` + `alert_history`
2. **`AlertEvaluator`**: 
   - Execute query via `LogSearchService` over `[now-window, now]`
   - Compare count vs threshold
   - Track last fired timestamp per rule (cooldown)
3. **`AlertDispatcher`**: 
   - Webhook: POST JSON payload (rule, count, window, sample logs)
   - Email: SMTP (configurable), template
4. **`AlertScheduler`**: `ScheduledExecutorService` with cron-like scheduling (or Spring `@Scheduled` if Spring Boot added)
5. **gRPC/REST Alert CRUD API**: Create, list, get, update, delete, test-fire, history

### Phase 3: Dashboard Backend Integration
1. **REST Gateway** (Spring WebFlux or simple HttpServer) — proxy gRPC to REST for frontend
   - `POST /api/v1/search` → `SearchLogs`
   - `GET /api/v1/histogram` → `GetHistogram`
   - `GET/POST/PUT/DELETE /api/v1/alerts` → Alert CRUD
2. **Frontend API Client**: `src/api/client.js` with fetch wrappers
3. **Connect SearchPanel** → `onSearch` calls `/api/v1/search`
4. **Connect ResultsTable** → Server-side pagination, loading states
5. **Connect LogVolumeChart** → `/api/v1/histogram` with time-range sync
6. **Add Alerts Page**: List rules, create/edit modal, status badges, history table

### Phase 4: End-to-End Verification
1. **Synthetic Log Generator** enhancements: Spike scenario (500 ERROR, billing-api, response_time>1000)
2. **Integration Test**: Start server → ingest spike → verify search → verify alert fires → verify dashboard
3. **Docker Compose**: Backend, Frontend, (optional) Prometheus/Grafana
4. **Documentation**: API specs, query syntax, deployment guide

---

## Key Design Decisions

| Decision | Rationale |
|----------|-----------|
| **Dual-write SQLite + Lucene** | SQLite = durable source of truth; Lucene = search/index. Both updated transactionally in `LuceneLogSink.acceptAll()`. |
| **NRT Search via `SearcherManager`** | Sub-second index visibility without full commits. `maybeRefresh()` on each search. |
| **Custom Query Parser** | LQL (`level:ERROR AND response_time:>1000`) not standard Lucene syntax. Parse field:opN → `LongPoint.newRangeQuery`. |
| **Histogram via `SortedNumericDocValues`** | Fast in-memory bucketing on `timestamp` field; no separate aggregation engine needed. |
| **ScheduledExecutorService for Alerts** | Zero-framework dependency; cron expression parsing via `cron4j` or simple fixed-rate with drift correction. |
| **REST Gateway over gRPC-Web** | Simpler for React; gRPC-Web adds complexity. Can migrate later. |
| **Alert Cooldown in SQLite** | Persistent across restarts; `alert_history` table tracks `last_fired_at`. |

---

## New Files to Create

### Backend (Java)
```
src/main/java/com/logstream/index/
├── LuceneLogSink.java           # Implements LogSink, dual-writes to Lucene
├── IndexManager.java            # IndexWriter, SearcherManager lifecycle
├── LogSearchService.java        # Query parsing, search, histogram
├── QueryParserUtil.java         # LQL → Lucene Query translation
└── HistogramBuilder.java        # Time-series bucket aggregation

src/main/java/com/logstream/alert/
├── AlertRule.java               # POJO + builder
├── AlertRuleRepository.java     # SQLite CRUD
├── AlertEvaluator.java          # Query execution + threshold check
├── AlertDispatcher.java         # Webhook + Email
├── AlertScheduler.java          # ScheduledExecutorService runner
└── AlertHistoryRepository.java  # Fired alert persistence

src/main/proto/
├── log_search.proto             # SearchLogs, GetHistogram RPCs
└── alert_management.proto       # Alert CRUD RPCs

src/main/resources/db/
├── schema.sql                   # Extended with alert_rules, alert_history
```

### Frontend (React)
```
frontend/src/
├── api/
│   ├── client.js                # Fetch wrapper with error handling
│   ├── searchApi.js             # searchLogs, getHistogram
│   └── alertApi.js              # CRUD for alert rules
├── pages/
│   ├── LogExplorer.jsx          # SearchPanel + ResultsTable (connected)
│   ├── AlertsPage.jsx           # Alert rule list, create/edit, history
│   └── LiveTail.jsx             # (Future) gRPC streaming
├── components/
│   ├── AlertRuleForm.jsx        # Modal form for create/edit
│   ├── AlertHistoryTable.jsx    # Fired alerts table
│   └── TimeRangePicker.jsx      # Shared time range component
└── hooks/
    ├── useSearch.js             # Search state + API calls
    ├── useHistogram.js          # Histogram data fetching
    └── useAlerts.js             # Alert rules state
```

---

## Configuration Keys (application.properties / env vars)

```properties
# Lucene
logstream.lucene.index.path=data/lucene-index
logstream.lucene.writer.ram-buffer-mb=256
logstream.lucene.writer.max-buffered-docs=1000
logstream.lucene.searcher.refresh-interval-ms=1000

# Alerting
logstream.alert.scheduler.pool-size=4
logstream.alert.default-cooldown-minutes=5
logstream.alert.webhook.timeout-seconds=10
logstream.alert.email.smtp.host=smtp.example.com
logstream.alert.email.smtp.port=587
logstream.alert.email.smtp.username=alerts@logstream
logstream.alert.email.smtp.password=${SMTP_PASSWORD}
logstream.alert.email.from=alerts@logstream.local

# Server
logstream.server.grpc.port=50051
logstream.server.rest.port=8080
logstream.db.path=data/logstream.db
```

---

## Next Steps

1. **Update `pom.xml`** with Lucene dependencies
2. **Create `LuceneLogSink`** and `IndexManager` — core of Module 2
3. **Implement query parser** for LQL → Lucene Query
4. **Add gRPC Search service** and wire into server
5. **Build Alerting engine** (Phase 2)
6. **Create REST gateway** and connect frontend (Phase 3)
7. **End-to-end test** with synthetic spike (Phase 4)