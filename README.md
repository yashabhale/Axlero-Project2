# Axlero Project 2

## LogStream log ingestion

Axlero Project 2 is a full-stack log ingestion and dashboard application. The Java 17 backend accepts streaming and batch logs over gRPC, validates them, persists accepted records and tags in SQLite, and provides an HTTP query API. The React/Vite dashboard reads logs from that HTTP API.

The protobuf and gRPC Java sources are generated from `src/main/proto/log_ingestion.proto` during Maven builds; generated sources do not need to be maintained manually.

## Features

- Client-streaming and batch log ingestion over gRPC
- SQLite persistence with indexed filtering and tag storage
- HTTP log queries with level, service, time-range, and pagination filters
- Minute-level log-count aggregation over a requested time range
- React dashboard with search, pagination, analytics, a page-volume histogram, export, and expandable log details
- Local ingestion verification runner

## Prerequisites

- Java 17 or newer
- Maven
- Node.js 18 or newer and npm

No Maven wrapper is included. Install the prerequisites before following the startup steps.

## Windows PowerShell quick start

Open two PowerShell terminals in the repository root:

```powershell
Set-Location 'C:\Users\patil\Project 2\Axlero-Project2'
```

### Terminal 1: start the backend

```powershell
mvn compile exec:java "-Dexec.mainClass=com.logstream.ingestion.LogIngestionServer"
```

By default, gRPC listens on port `50051`, the HTTP API on port `8080`, and SQLite uses `data/logstream.db` relative to the backend process's working directory. Keep this terminal running.

### Terminal 2: start the dashboard

```powershell
Set-Location 'C:\Users\patil\Project 2\Axlero-Project2\frontend'
npm ci
npm run dev
```

Open the Vite URL shown in the terminal (default `http://localhost:5173`). Vite proxies `/api` requests to `http://localhost:8080`, so the default local setup does not require CORS configuration for the browser.

`npm ci` installs the exact frontend dependencies recorded in `frontend/package-lock.json`. It is only needed when the frontend dependencies are not already installed.

## Optional configuration

[.env.example](./.env.example) lists the optional settings and safe local defaults. It is a reference file and is **not loaded automatically**; set variables in the PowerShell terminal that starts the relevant process. Values set in one terminal do not carry over to another.

| Variable | Used by | Default | Description |
| --- | --- | --- | --- |
| `LOGSTREAM_HTTP_PORT` | Backend | `8080` | HTTP query API port; must be between 1 and 65535 and different from the gRPC port. |
| `LOGSTREAM_DB_PATH` | Backend | `data/logstream.db` | SQLite file path, relative to the backend working directory unless absolute. |
| `LOGSTREAM_CORS_ORIGINS` | Backend | `http://localhost:5173,http://127.0.0.1:5173` | Comma-separated exact browser origins. An empty value disables cross-origin access. |
| `LOGSTREAM_HTTP_PROXY_TARGET` | Vite dev server | `http://localhost:8080` | Backend HTTP origin for Vite's `/api` development proxy. |
| `VITE_API_BASE_URL` | Frontend | Empty | Optional backend origin for direct API requests. Leave empty to use the Vite proxy. |

For example, to use another HTTP port and database location, set these in the backend terminal before starting it:

```powershell
$env:LOGSTREAM_HTTP_PORT = '8081'
$env:LOGSTREAM_DB_PATH = 'C:\logstream\logs.db'
mvn compile exec:java "-Dexec.mainClass=com.logstream.ingestion.LogIngestionServer"
```

Then set the Vite proxy target in the frontend terminal:

```powershell
$env:LOGSTREAM_HTTP_PROXY_TARGET = 'http://localhost:8081'
npm run dev
```

To change the gRPC port, pass it as the first application argument; the HTTP port is configured separately:

```powershell
mvn compile exec:java "-Dexec.mainClass=com.logstream.ingestion.LogIngestionServer" "-Dexec.args=50052"
```

For a frontend that calls a backend origin directly rather than going through the Vite proxy, set `VITE_API_BASE_URL` before starting Vite or building:

```powershell
$env:VITE_API_BASE_URL = 'http://localhost:8081'
```

For a cross-origin browser deployment, include the exact frontend origin in `LOGSTREAM_CORS_ORIGINS`. CORS is not authentication; do not expose the unauthenticated API to an untrusted network.

## HTTP log query API

The browser-accessible query endpoint is:

```text
GET http://localhost:8080/api/logs
```

| Parameter | Optional | Description |
| --- | --- | --- |
| `level` | Yes | `INFO`, `WARN`, `ERROR`, or `DEBUG`. |
| `service` | Yes | Exact service name. |
| `startTime` | Yes | Inclusive Unix timestamp in milliseconds. |
| `endTime` | Yes | Exclusive Unix timestamp in milliseconds. |
| `limit` | Yes | Page size; defaults to `100`, maximum `1000`. |
| `offset` | Yes | Number of matching records to skip; defaults to `0`. |

Example:

```powershell
curl.exe 'http://localhost:8080/api/logs?level=ERROR&service=billing-api&limit=50&offset=0'
```

Successful responses are JSON, ordered chronologically with insertion order breaking timestamp ties. `totalCount` includes all records matching the filters before pagination. Invalid parameters return HTTP `400` with a JSON `error`; unexpected failures return a generic HTTP `500` message while details are logged server-side.

The frontend search accepts `level` and exact `service` filters joined with `AND`. Its 1-hour/24-hour range and pagination are sent to the backend. The histogram and page-level error/response-time metrics describe only the currently loaded page; all-pages metrics not provided by the API are shown as unavailable.

The database starts empty. Logs appear in the dashboard after a gRPC client ingests them; the local verification runner uses an in-memory sink and does not populate the persistent database.

## Database and aggregation

The SQLite schema stores log events and tags in separate tables, with indexes for timestamp, level, service, and tag lookup. SQLite creates the database and enables WAL mode on startup.

The gRPC `GetLogCountsByMinute` endpoint returns minute-start timestamps and counts for the half-open millisecond range `[start_timestamp_ms, end_timestamp_ms)`. Empty minute buckets are returned with count zero, and requests are limited to 31 days.

## Local ingestion verification runner

The runner starts mock clients, concurrently streams generated logs, exercises batch ingestion, and verifies accepted totals. It runs against a temporary in-memory gRPC service; it does not write to the configured SQLite database.

From the repository root:

```powershell
mvn compile exec:java "-Dexec.mainClass=com.logstream.ingestion.IngestionTestRunner"
```

Optional arguments set the service count and logs per service:

```powershell
mvn compile exec:java "-Dexec.mainClass=com.logstream.ingestion.IngestionTestRunner" "-Dexec.args=8 25000"
```

Defaults are four mock services and 10,000 logs per service.

## Tests and production build

Run the frontend's dependency-free Node test suite from the frontend directory:

```powershell
Set-Location 'C:\Users\patil\Project 2\Axlero-Project2\frontend'
npm test
```

Build the frontend for production (requires the dependencies to be installed):

```powershell
npm run build
```

Run backend tests from the repository root (requires Java 17 and Maven):

```powershell
Set-Location 'C:\Users\patil\Project 2\Axlero-Project2'
mvn test
```

The backend tests use JUnit, SQLite JDBC, and real gRPC transport integration tests. See [docs/backend-testing.md](./docs/backend-testing.md) for existing coverage and known test gaps.

## Troubleshooting

- **Maven or Java is not recognized:** install Java 17+ and Maven, then open a new PowerShell terminal and verify `java -version` and `mvn -version`.
- **Frontend dependencies are missing:** run `npm ci` from `frontend` using the checked-in lockfile, then retry `npm run dev`.
- **A port is already in use:** choose a different gRPC argument and/or set `LOGSTREAM_HTTP_PORT`; configure `LOGSTREAM_HTTP_PROXY_TARGET` to match the backend HTTP port. gRPC and HTTP must use different ports.
- **Dashboard reports the backend unavailable:** confirm the backend is running, check its startup output, and verify that the Vite proxy target matches the HTTP API port. Request `http://localhost:8080/api/logs` directly to inspect the HTTP response.
- **Cross-origin request is blocked:** add the exact frontend origin (scheme, host, and port) to `LOGSTREAM_CORS_ORIGINS` before starting the backend. A local Vite proxy avoids this setup.
- **Dashboard has no log rows:** the database is empty until a gRPC client ingests logs. The local verification runner does not seed the persistent database.

## Repository structure

```text
.
├── src/                 # Java backend, protobuf definition, resources, and tests
├── frontend/            # React + Vite dashboard and Node tests
├── docs/                # Backend testing documentation
├── data/                # Local SQLite database output (ignored by Git)
├── .env.example         # Optional environment variable reference
├── pom.xml              # Maven configuration
└── README.md            # Setup and project documentation
```
