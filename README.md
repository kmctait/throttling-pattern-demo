# Throttling Pattern Demo (Java / Spring Boot)

A self-contained Java demo that showcases the
[Azure Architecture Center: Throttling pattern](https://learn.microsoft.com/en-us/azure/architecture/patterns/throttling).

Throttling controls the resources that an application instance, tenant, or service consumes so
that the system keeps meeting its service-level objectives under load. This demo puts four
common responses to saturation side by side:

1. **REJECT** — fail fast with `429` (quota) or `503` (capacity) and a `Retry-After` hint.
2. **BLOCK** — wait a bounded time for capacity, then reject if the wait times out.
3. **DEFER** — accept the work with `202 Accepted`, queue it, and let the client poll for the result.
4. **DEGRADE** — keep serving, but return a cheaper summary once the system passes its soft limit.

It uses **Spring Boot 3.2** and **Java 21** (including virtual threads), with no external
dependencies such as Redis or Resilience4j, so the whole demo runs as a single process.

---

## Architecture

```mermaid
flowchart LR
    UI["Dashboard<br/>http://localhost:8090"] --> API

    subgraph APP["Throttling demo :8090"]
        direction TB
        API["POST /api/reports"] --> TB["Per-tenant token bucket<br/>capacity + refill/s"]
        TB --> SHED{"Above soft limit<br/>and LOW priority?"}
        SHED -->|"REJECT / BLOCK"| R503["503 priority-load-shed"]
        SHED -->|"DEFER / DEGRADE"| MODE["Mode handler"]
        MODE --> GATE["Concurrency gate<br/>resizable, in-flight limit"]
        MODE --> QUEUE["Priority queue<br/>LOW < NORMAL < HIGH"]
        GATE --> WORK["Report generator<br/>virtual threads"]
        QUEUE --> DISPATCH["Dispatcher"] --> GATE
        WORK --> METRICS["Metrics + event log"]
    end
```

Admission control combines three signals:

| Signal | What it protects | Default |
|---|---|---|
| Per-tenant token bucket | Fair use and noisy-neighbour isolation | adatum 30 burst / 15 per s, fabrikam 20 / 10, contoso 6 / 2 |
| Concurrency gate | The resource that saturates first (threads, connections, CPU) | 4 in-flight requests |
| Deferred queue depth | Backlog growth when work is accepted asynchronously | 20 jobs |

Each request also declares a **cost** in `units` (1–5). A larger report consumes more tokens and
takes longer to render, which demonstrates normalising different operations against one quota.

---

## Quick start

Requirements: **JDK 21** and **curl** (used by `run-demo.sh` for the health check). Gradle comes
from the wrapper, so no local install is needed.

```bash
cd throttling-pattern-demo
./run-demo.sh
```

The script builds the jar, starts it on port **8090**, and waits for `/actuator/health`. Then open:

**http://localhost:8090** — the interactive dashboard.

Press `Ctrl+C` to stop the service. Logs are written to `logs/app.log`.

### Manual start

```bash
./gradlew build

java -jar build/libs/throttling-pattern-demo.jar
```

---

## What to try

The dashboard has one-click scenarios, but every behaviour can also be driven with `curl`.

| Scenario | What to run | What it shows |
|---|---|---|
| Tenant quota | 24 rapid `REJECT` requests as `contoso` | Burst of 6, then `429` with `Retry-After` |
| System capacity | 30 rapid `REJECT` requests as `adatum` | Only 4 run at once; the rest get `503` |
| Priority shedding | 20 rapid `LOW` `REJECT` requests as `adatum` | Low-priority work is shed above 75% utilisation |
| Load levelling | 30 rapid `DEFER` requests | The 20-slot queue fills (about 25 accepted with 4 in flight); the rest get `503` queue-full and clients poll jobs |
| Priority deferral | 10 `LOW`, then 6 `HIGH`, then 4 `NORMAL` (`DEFER`) | HIGH jumps the queue, FIFO within a priority |
| Degradation | 24 rapid `DEGRADE` requests with cost 2 | Above the soft limit, responses are short summaries |
| Bounded wait | 20 rapid `BLOCK` requests | Requests wait up to 1 s, then `503` on timeout |
| Runtime limits | Change concurrency, queue, soft limit, or a tenant quota | Limits apply immediately, without a restart |

### curl examples

```bash
# One full report
curl -si -X POST 'http://localhost:8090/api/reports?priority=NORMAL&mode=REJECT&units=1' \
  -H 'X-Tenant-Id: contoso'

# Burst: 12 parallel requests against a 6-token bucket
seq 1 12 | xargs -P 12 -I{} curl -s -o /dev/null -w '%{http_code}\n' \
  -X POST 'http://localhost:8090/api/reports?priority=NORMAL&mode=REJECT&units=1' \
  -H 'X-Tenant-Id: contoso' | sort | uniq -c

# Defer: returns 202 and a job id
curl -s -X POST 'http://localhost:8090/api/reports?priority=HIGH&mode=DEFER&units=2' \
  -H 'X-Tenant-Id: adatum'

# Poll the job
curl -s http://localhost:8090/api/jobs/<job-id>

# Degrade: check the X-Degraded header and the shortened sections list
curl -si -X POST 'http://localhost:8090/api/reports?priority=NORMAL&mode=DEGRADE&units=2' \
  -H 'X-Tenant-Id: adatum'

# Runtime configuration
curl -s -X PUT http://localhost:8090/api/admin/config \
  -H 'Content-Type: application/json' \
  -d '{"maxConcurrent":6,"maxQueue":30,"softLimitPercent":60,"maxWaitMs":800,"baseWorkMs":300,"degradedWorkMs":100}'
```

A ready-to-run IntelliJ HTTP Client file is included at [`requests.http`](requests.http).

---

## API

| Endpoint | Description |
|---|---|
| `GET /` | Interactive dashboard |
| `POST /api/reports?priority=&mode=&units=` | Submit work. Requires the `X-Tenant-Id` header |
| `GET /api/jobs/{jobId}` | Poll a deferred job |
| `GET /api/jobs?limit=20` | Most recent deferred jobs |
| `GET /api/metrics` | Counters, gauges, latency, per-tenant breakdown |
| `GET /api/events?limit=30` | Recent throttling decisions |
| `GET /api/admin/config` | Current system and tenant limits |
| `PUT /api/admin/config` | Replace system limits at runtime |
| `PUT /api/admin/tenants/{tenant}` | Change one tenant's bucket |

`priority` is `LOW`, `NORMAL`, or `HIGH` (default `NORMAL`). `mode` is `REJECT`, `BLOCK`,
`DEFER`, or `DEGRADE` (default `REJECT`). `units` is the cost, 1–5 (default 1).

### Response headers

| Header | When | Meaning |
|---|---|---|
| `X-Request-Id` | Success | Correlation id for the report |
| `X-Tenant-Id` | Always | Tenant that was charged |
| `X-Throttle-Mode` | Always | Strategy that handled the request |
| `X-RateLimit-Limit` / `X-RateLimit-Remaining` | Always | Tenant bucket size and remaining tokens |
| `X-Degraded` | Success | `true` when only a summary was rendered |
| `X-Throttle-Reason` | Rejection | `tenant-rate-limit`, `system-capacity`, `priority-load-shed`, `queue-full`, or `block-timeout` |
| `Retry-After` | Rejection | Seconds to wait before retrying |

Rejections use a stable error body:

```json
{
  "timestamp": "2026-11-26T21:44:38.998Z",
  "status": 429,
  "reason": "tenant-rate-limit",
  "message": "Tenant quota exceeded for contoso (cost 1 units)",
  "retryAfterSeconds": 1,
  "scope": "tenant"
}
```

---

## How the pattern is implemented

### Per-principal limits

[`TokenBucketRateLimiter`](src/main/java/com/example/throttlingdemo/core/TokenBucketRateLimiter.java)
keeps an independent token bucket per tenant. Buckets refill continuously and start full, which
allows a burst up to `capacity` and then a steady rate of `refillPerSecond`. A rejected request
gets `Retry-After` computed from the number of missing tokens.

### Concurrency vs request rate

A token bucket alone is not enough: 10 cheap requests per second can still exhaust a small pool of
worker threads. [`ConcurrencyGate`](src/main/java/com/example/throttlingdemo/core/ConcurrencyGate.java)
therefore limits **in-flight** work separately, and its capacity can be changed while requests are
running. This is the difference between rate limiting and throttling concurrency.

### Load shedding by priority

When the gate is at or above `softLimitPercent` (default 75%), `REJECT` and `BLOCK` requests with
`LOW` priority are rejected with `503 priority-load-shed`. Higher priorities keep their access.
`DEFER` and `DEGRADE` deliberately skip this check: deferred work is bounded by the queue instead,
and degraded work is already cheap.

### Load levelling with a priority queue

`DEFER` puts work on a `PriorityBlockingQueue` ordered by priority, then submission sequence. A
single dispatcher waits for a concurrency slot and hands the job to a virtual thread. The client
receives `202` plus a `Location` header and polls `GET /api/jobs/{id}`. Because the queue is
bounded, a sustained overload still fails fast with `503 queue-full` rather than growing without
limit.

### Graceful degradation

`DEGRADE` checks both concurrency and queue utilisation. Above the soft limit it renders only the
`summary` section in about 120 ms instead of the full five-section report at 400 ms × cost. The
response still succeeds (`200`), with `X-Degraded: true`, so clients can keep working while the
system is busy.

### Cost normalisation

`units` is a stand-in for the real cost of an operation (rows scanned, payload size, downstream
calls). It is charged to the token bucket and multiplied into the simulated work time, which makes
it visible that a few expensive calls can consume the same budget as many cheap ones.

### Runtime configuration

`PUT /api/admin/config` validates and applies new limits immediately: the gate is resized and the
queue limit takes effect for new submissions. `PUT /api/admin/tenants/{tenant}` replaces a bucket,
which also resets it. In production these changes would come from a control plane and be persisted.

---

## Mapping to the Microsoft article

| Article guidance | Where it appears in this demo |
|---|---|
| Throttle different parts of the system independently | Separate tenant bucket, concurrency gate, and queue limit |
| Throttle by tenant / principal | Per-tenant buckets with independent `429`s |
| Use a soft limit and shed low-priority work first | `softLimitPercent` plus `LOW` priority shedding |
| Degrade functionality instead of failing | `DEGRADE` mode with a summary response |
| Use load levelling / queue-based load levelling | `DEFER` mode with a bounded priority queue |
| Prefer asynchronous work for expensive operations | `202` + job polling instead of holding the connection |
| Return `429` with `Retry-After` | Quota rejections and `Retry-After` headers |
| Return `503` when the service cannot handle the request | Capacity, queue-full, and timeout rejections |
| Monitor and tune limits at runtime | Metrics, event log, and the admin endpoints |
| Normalise the cost of different operations | Weighted `units` per request |
| Avoid single-instance in-memory counters in production | Documented caveat below; Redis or a gateway would replace them |

The article also notes that throttling is a complement to, not a replacement for, scaling and
autoscaling. This demo keeps capacity fixed on purpose so the effect of each strategy is visible.

---

## Configuration

Defaults live in [`src/main/resources/application.yml`](src/main/resources/application.yml):

| Property | Default | Meaning |
|---|---|---|
| `server.port` | `8090` | HTTP port |
| `throttling.max-concurrent` | `4` | In-flight request limit |
| `throttling.max-queue` | `20` | Deferred job limit |
| `throttling.soft-limit-percent` | `75` | Utilisation at which degradation and priority shedding start |
| `throttling.max-wait-ms` | `1000` | Maximum `BLOCK` wait |
| `throttling.base-work-ms` | `400` | Simulated work per cost unit |
| `throttling.degraded-work-ms` | `120` | Simulated work for a degraded summary |
| `throttling.tenants.*.capacity` | 30 / 20 / 6 | Burst size per tenant |
| `throttling.tenants.*.refill-per-second` | 15 / 10 / 2 | Sustained rate per tenant |

---

## Tests

```bash
./gradlew test
```

Included tests:

- `ConcurrencyGateTest` — admission, release, timeout, and runtime resize.
- `TokenBucketRateLimiterTest` — burst, weighted cost, refill over time, per-tenant isolation (fake clock).

The end-to-end behaviour is easiest to observe through the dashboard or the curl examples above.

---

## Project structure

```
throttling-pattern-demo/
├── build.gradle
├── settings.gradle
├── gradlew, gradlew.bat
├── run-demo.sh                     # build + start on :8090 + health check
├── requests.http                   # IntelliJ HTTP Client examples
└── src/
    ├── main/
    │   ├── java/com/example/throttlingdemo/
    │   │   ├── ThrottlingDemoApplication.java
    │   │   ├── config/             # configuration properties
    │   │   ├── core/               # gate, token bucket, enums
    │   │   ├── model/              # request/response DTOs
    │   │   ├── service/            # throttling engine, jobs, metrics, events
    │   │   └── web/                # report, metrics, and admin controllers
    │   └── resources/
    │       ├── application.yml
    │       └── static/index.html   # dashboard
    └── test/java/com/example/throttlingdemo/core/
```

---

## Production caveats

This project is intentionally in-memory and single-instance so it is easy to run and read. Before
using the same ideas for real:

- **Share counters across instances.** Put token buckets and concurrency accounting in a shared
  store (Redis, a database, or a managed gateway) so limits are not multiplied by the number of pods.
- **Put throttling at the edge.** An API gateway or service mesh can reject excess traffic before it
  reaches your application; keep application-level limits for business-specific costs.
- **Authenticate the tenant.** `X-Tenant-Id` is trusted here; derive it from a validated token or
  subscription in production.
- **Persist deferred work.** The queue is in memory and jobs are lost on restart. Use a durable queue
  or database-backed outbox, and expose idempotency keys.
- **Tune from measurements.** Set limits from load tests and SLOs, not guesses, and review them as
  capacity and traffic patterns change.
- **Avoid synchronized bottlenecks.** A single shared bucket per tenant is fine for a demo; at high
  throughput use sharded or approximate counters.
- **Add observability.** Export metrics to Micrometer/Prometheus, trace rejected requests, and alert
  on sustained `429`/`503` rates and queue depth.
- **Coordinate with autoscaling.** Throttling protects the system while it scales; it should not be
  used to avoid capacity planning altogether.
