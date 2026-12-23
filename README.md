<p align="center">
  <img src="src/main/resources/static/runner.svg" alt="Linksmith mascot" width="146">
</p>

# Linksmith

**[Open the live demo](https://linksmith-vs.onrender.com) · [System design](#architecture) · [Performance](#performance) · [Run locally](#run-locally)**

Linksmith turns long web addresses into short links and downloadable QR codes. A link can have a custom alias and an optional expiry. The browser remembers the last 20 links on the current device.

The design starts from a simple workload. For every link we create, we expect about 100 redirects. At 50 requests per second, about 49.5 are reads and 0.5 are writes. We can keep the common read path entirely in memory and leave uniqueness to PostgreSQL.

> The live demo runs on [Render’s free tier](https://render.com/docs/free). The web service sleeps after 15 idle minutes, and the database expires 30 days after creation. Use the demo for testing. Keep important links on a persistent installation.

## Architecture

This is the local Docker Compose topology. Only the gateway publishes a host port.

```mermaid
flowchart TD
    B["Browser or API client"] --> H["HAProxy · localhost:8091"]
    H --> A["Spring Boot A"]
    H --> C["Spring Boot B"]
    A --> R1["Caffeine · RAM A"]
    C --> R2["Caffeine · RAM B"]
    R1 -- "Miss" --> DB[("PostgreSQL 17")]
    R2 -- "Miss" --> DB
    A -- "Insert" --> DB
    C -- "Insert" --> DB
    DB --- V["Persistent volume"]
```

### Creating a link

1. Validate the HTTP or HTTPS destination, alias and optional expiry. The server never fetches the destination.
2. Use the requested alias or draw eight Base62 characters with Java’s `SecureRandom`. That gives 218,340,105,584,896 possible generated codes.
3. Insert the mapping with `ON CONFLICT DO NOTHING`. The primary key settles races between instances. A duplicate alias gets HTTP 409. Generated collisions get up to five attempts.
4. After the database commit, add the link to the writer’s cache and return HTTP 201 with the short URL.

### Following a link

Caffeine looks up the code in the selected JVM. On a miss, one loader per key per instance queries the indexed PostgreSQL row. Other callers for that key share the load. Missing codes are never cached. An active link returns HTTP 302 with the stored destination in the Location header. The response uses `no-store` so the server can enforce expiry on the next click.

Each instance uses a 15-minute cache lifetime and a 16 MiB estimated weight budget. The weigher accounts for the code and destination length plus an allowance for overhead. Actual JVM memory use is higher. Immutable mappings avoid distributed invalidations during normal operations. The service checks the expiry timestamp on every hit. Expired rows retain their codes so an old QR code cannot later lead to someone else's destination.

At a sustained 50 QPS and a 100-to-1 mix, the model gives about 42,772 new rows per day. At an assumed 500 bytes per row including indexes, that is about 7.8 GB per year before backups and WAL. Measure actual URL sizes and retention before sizing a production database.

### Failure behavior

| Event | Expected behavior |
| --- | --- |
| One application instance stops | HAProxy routes to the surviving instance after the health checks detect the failure. Requests in flight can still fail. |
| PostgreSQL is unavailable | Already cached, unexpired redirects keep working locally. New writes and cold lookups return 503. |
| A replica restarts | Its empty cache fills on demand from the shared database. |
| A code is missing or expired | The caller gets the same 404 page in either case. |

HAProxy checks liveness every two seconds and drops an instance after two consecutive failures. Database readiness is separate. Local Compose uses a single host, gateway and database, so a host or gateway failure can still interrupt traffic. Render uses one web instance and one database, with readiness checks that include the database.

For production availability, put replicas in separate fault domains behind a redundant load balancer. Use managed PostgreSQL with automatic failover, point-in-time recovery and tested restores. Monitor p95 latency, errors, pool saturation and cache hit rates. If links become editable, invalidate each replica on changes or move to a shared cache.

## Performance

The local run used two Spring Boot containers, HAProxy and PostgreSQL on Docker Desktop. Node sent one request every 20 ms for 60.6 seconds after a single setup write. It checked each redirect target without following it. The read set grew from one to 31 links, so this measures a hot working set.

| Operation | Requests | p50 | p95 | p99 |
| --- | ---: | ---: | ---: | ---: |
| Redirect | 3,000 | 3.41 ms | 5.78 ms | 8.01 ms |
| Create | 30 | 9.15 ms | 18.58 ms | 19.13 ms |

**50.00 QPS overall, 100 reads per write, zero errors.** These are local client timings. Internet latency, a larger working set and cold starts can change the results.

The local failover test stopped one instance and waited for the gateway to remove it. All 100 redirects and a write succeeded. With PostgreSQL stopped too, 20 cached redirects succeeded and a new write returned 503. After recovery, both reads and writes succeeded.

## Run locally

Install Docker with Compose. The image builds and tests the application using Maven and Java 17, then runs it as a non-root user. Flyway applies the [schema](src/main/resources/db/migration/V1__links.sql) at startup.

1. Clone the repository and enter the project directory.
2. Copy `.env.example` to `.env`. Set `DB_PASSWORD` to a new random password before the first start. Keep it private.
3. Run the following commands and open [localhost:8091](http://localhost:8091).

```sh
docker compose build api1
docker compose up -d --no-build --wait
docker compose ps
```

Both application services use the same image. To stop the stack while keeping the data volume, run `docker compose down`. The local origin is intended for use on the same device. For links that other people can open, use a publicly reachable HTTPS origin.

### Checks

With Node.js 22 or later and the local stack running, use these scripts from the repository root.

```sh
node smoke.mjs
node load.mjs
node failover.mjs
```

The smoke test races eight requests for the same alias and checks URL rejection, HTTP headers, expiry options, QR output and request limits. The benchmark writes test links with one-day expiry. The failover test intentionally stops a local replica and the local database. Run it only on an isolated demo stack. It restores services in a finally block. Run `docker compose up -d --no-build --wait` after an interrupted test.

Run `mvn test` to check the destination policy independently with JDK 17 and Maven. The Docker build also runs these tests.

## HTTP API

```sh
curl -i http://localhost:8091/api/links -H 'Content-Type: application/json' -d '{"url":"https://example.org/docs/getting-started","alias":"start-here","expiresInDays":7}'
```

```json
{
  "code": "start-here",
  "shortUrl": "http://localhost:8091/start-here",
  "destination": "https://example.org/docs/getting-started",
  "expiresAt": "2027-01-15T12:00:00Z"
}
```

The example timestamp illustrates the response format. The actual value is calculated on creation. Omit the optional fields for a generated code and no application-level expiry.

| Endpoint | Success | Other responses |
| --- | --- | --- |
| `POST /api/links` | 201 with JSON and Location | 400 invalid input, 409 alias conflict, 413 body limit, 415 media type, 429 rate limited, 503 unavailable |
| `GET /{code}` | 302 to destination | 404 missing or expired, 503 unavailable |
| `GET /api/links/{code}/qr` | 512 × 512 PNG of the short URL | 404, 429, 503 |
| `GET /actuator/health/liveness` | JVM health | 503 on failure |
| `GET /actuator/health/readiness` | Application and database ready | 503 on failure |

Aliases are case-sensitive and accept 3–32 ASCII letters, numbers, hyphens and underscores. Expiry accepts 1, 7 or 30 days.

## Security and configuration

- SQL statements use bound parameters. PostgreSQL enforces primary key, length, URL scheme, code format and timestamp constraints.
- Destination checks reject credentials, literal IPs, custom ports, obvious local names and links to this service. The service does no DNS lookup and cannot establish that an arbitrary website is safe. Public shorteners can be abused for phishing. For a restricted deployment set `ALLOWED_HOSTS` to a comma-separated list of exact hostnames. For wide public use, add abuse reports, reputation checks, takedowns and distributed throttling.
- Write and QR requests use separate bounded counters. The default is 60 requests per minute per observed client address per JVM. Compose overwrites `X-Real-IP` at its private gateway. The Render service leaves proxy header trust off, so users behind a shared proxy may share a limit. JSON posts require a known body length up to 12 KiB.
- Short links are public. Treat the code as a reference and keep sensitive data out of URLs. Removing a link from browser history has no effect on the server mapping. No third-party analytics, font calls or QR generation services are needed.
- Use `PUBLIC_ORIGIN` for the canonical external URL. On Render the default comes from `RENDER_EXTERNAL_URL`. The service never constructs links from an untrusted Host header. Configure the database with `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` and `DB_PASSWORD`.
- [render.yaml](render.yaml) defines the demo web service and a free PostgreSQL database with external database access disabled. Render injects the database settings. Keep secrets out of Git.

## Project map

| Path | Purpose |
| --- | --- |
| [Java source](src/main/java/dev/linksmith) | Route handling, URL validation, rate limits, code generation and cache |
| [Web assets](src/main/resources/static) | Responsive English interface, custom SVG illustrations and QR downloads |
| [Database migrations](src/main/resources/db/migration) | Constraints and indexes |
| [Compose](compose.yaml) and [HAProxy](haproxy.cfg) | Local load balancing, health checks and persistent storage |

The interface uses the locally hosted Plus Jakarta Sans typeface under the [SIL Open Font License](src/main/resources/static/fonts/OFL.txt).
