# News Ingestion Service

Automated and on-demand technology news ingestion microservice for the **TechPulse** platform. Fetches headlines from NewsAPI, validates and normalizes metadata and UTC timestamps, prevents duplicate persistence, and writes structured articles into the shared **Neon PostgreSQL** database.

---

## Architecture Overview

```
  ┌────────────────────────┐
  │      NewsAPI.org       │
  │  (/v2/top-headlines)   │
  └───────────┬────────────┘
              │ HTTPS + X-Api-Key header
              ▼
  ┌──────────────────────────────────────────────────┐
  │         News Ingestion Service (Port 8081)       │
  │  • @Scheduled Polling + Manual Trigger (/fetch)  │
  │  • Rate Limit (429) & Error Handling             │
  │  • URL SHA-256 Deduplication + Concurrency Guard │
  │  • UTC Timestamp Normalization                   │
  │  • OpenAPI / Swagger UI (/swagger-ui.html)       │
  └───────────────────┬──────────────────────────────┘
                      │ JDBC / JPA
                      ▼
  ┌──────────────────────────────────────────────────┐
  │        PostgreSQL Database (Neon Cloud)          │
  │         (Shared with Delivery Service)           │
  └──────────────────────────────────────────────────┘
```

---

## Technology Stack

- **Java 17**
- **Spring Boot 4.1.0** (Web MVC, Data JPA, Security, Validation, Scheduling, Actuator)
- **PostgreSQL** (Neon Serverless in production) & **H2** (test profile)
- **Springdoc OpenAPI 3.0.0** (Swagger UI)
- **JUnit 5 & Mockito**
- **Docker** (multi-stage Temurin 17 build for Render)

---

## Features

- **Scheduled & On-Demand Ingestion**:
  - `@EnableScheduling` enabled via `SchedulingConfig` (configurable interval and toggle).
  - Non-overlapping concurrency guard prevents duplicate concurrent runs.
- **Secure NewsAPI Integration**:
  - Sends `X-Api-Key` via HTTP headers rather than query strings and never logs API keys.
  - Supports both base URLs (`https://newsapi.org/v2/top-headlines`) and legacy URLs containing query parameters.
  - Handles HTTP `429 Too Many Requests` (extracts `Retry-After`), `401/403`, NewsAPI `"status": "error"` payloads, and connection/read timeouts.
- **Validation, Normalization & Deduplication**:
  - Filters `[Removed]`, blank titles, and missing/invalid URLs; handles missing descriptions, authors, and images safely.
  - Normalizes ISO-8601 `publishedAt` timestamps to UTC (`LocalDateTime`).
  - Deduplicates via in-batch tracking, `existsByUrlHash` / `existsByUrl`, and a unique database index on `url_hash`.
- **Health, Status & OpenAPI**:
  - `/api/ingestion/health` and `/actuator/health` verify database connectivity without exposing credentials or stack traces.
  - `/api/ingestion/status` reports the latest run summary (`fetchedCount`, `savedCount`, `skippedCount`, `failedCount`, `rateLimited`).

---

## Prerequisites

- **Java 17+**
- **Maven 3.9+** (or `./mvnw` / `mvnw.cmd`)
- **PostgreSQL** (Neon Cloud or local PostgreSQL 15+)
- **NewsAPI Key** from [newsapi.org](https://newsapi.org)

---

## Local Installation & Setup

1. **Clone the repository**
   ```bash
   git clone https://github.com/priyagupta35/news-ingestion-service.git
   cd news-ingestion-service
   ```

2. **Configure local properties or environment variables**
   ```bash
   cp src/main/resources/application.properties.example src/main/resources/application.properties
   ```
   Fill in your database credentials and `newsapi.key` in the gitignored `src/main/resources/application.properties`, or export environment variables.

3. **Run locally**
   ```bash
   # Linux / macOS
   ./mvnw spring-boot:run

   # Windows
   .\mvnw.cmd spring-boot:run
   ```
   Service starts at `http://localhost:8081`.

---

## Environment Variables (Placeholders)

| Variable | Description | Example / Default |
| :--- | :--- | :--- |
| `PORT` | HTTP server port | `8081` |
| `SPRING_DATASOURCE_URL` | PostgreSQL JDBC URL | `jdbc:postgresql://your-neon-host.neon.tech:5432/neondb?sslmode=require` |
| `SPRING_DATASOURCE_USERNAME` | Database username | `your_db_username` |
| `SPRING_DATASOURCE_PASSWORD` | Database password | `your_db_password` |
| `NEWSAPI_KEY` | NewsAPI key (sent in `X-Api-Key` header) | `your_newsapi_key_here` |
| `NEWSAPI_URL` | NewsAPI endpoint URL | `https://newsapi.org/v2/top-headlines` |
| `NEWSAPI_COUNTRY` | Country code filter | `us` |
| `NEWSAPI_CATEGORY` | Category filter | `technology` |
| `NEWSAPI_PAGE_SIZE` | Articles per request (1–100) | `25` |
| `INGESTION_SCHEDULER_ENABLED` | Enable background polling | `true` |
| `INGESTION_FIXED_RATE_MS` | Poll interval in ms | `1800000` |
| `INGESTION_INITIAL_DELAY_MS` | Initial delay before first poll | `15000` |
| `INGESTION_DEFAULT_CATEGORY` | Default TechPulse category name | `Technology` |
| `INGESTION_INTERNAL_API_KEY` | Optional `X-Ingestion-Key` for `POST /fetch` | *(empty by default)* |

---

## API Endpoints

Interactive OpenAPI docs: `GET /swagger-ui.html` and `GET /v3/api-docs`.

| Method | Path | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/` | Public | Service status metadata |
| `GET` | `/api/ingestion/health` | Public | Database & service health check |
| `GET` | `/api/ingestion/status` | Public | Last ingestion run summary & state |
| `GET` | `/api/ingestion/articles` | Public | List all ingested articles |
| `GET` | `/api/ingestion/articles/paged` | Public | Paginated & sorted ingested articles |
| `POST` | `/api/ingestion/fetch` | Public / Optional `X-Ingestion-Key` | Trigger NewsAPI ingestion run |
| `GET` | `/actuator/health` | Public | Spring Boot Actuator health probe |

---

## Testing & Building

Tests run against an isolated H2 in-memory database (`test` profile) with mocked HTTP calls:

```bash
# Run unit and integration tests
./mvnw test

# Build executable JAR
./mvnw clean package
```

---

## Docker & Render Deployment

```bash
docker build -t news-ingestion-service .
docker run -p 8081:8081 \
  -e PORT=8081 \
  -e SPRING_DATASOURCE_URL="jdbc:postgresql://your-neon-host.neon.tech:5432/neondb?sslmode=require" \
  -e SPRING_DATASOURCE_USERNAME="your_db_username" \
  -e SPRING_DATASOURCE_PASSWORD="your_db_password" \
  -e NEWSAPI_KEY="your_newsapi_key_here" \
  news-ingestion-service
```

---

## Known Limitations

- **Metadata-only ingestion**: NewsAPI `/v2/top-headlines` provides article titles, short descriptions, author/source metadata, image URLs, and links—not full article body text.
- **NewsAPI free-tier rate limits**: Frequent manual triggers or tight polling intervals can hit NewsAPI daily/hourly quotas (`429 Too Many Requests`).
- **Render free-tier spin-down**: Inactive instances sleep and may take 30–60 seconds on the first wake-up request.
