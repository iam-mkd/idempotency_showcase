# PRD: Idempotency Metrics

## Introduction / Overview

Add Micrometer counters to the transaction creation flow so operators can observe how many requests create transactions, replay an existing transaction, or conflict with an existing idempotency key. The application already depends on Spring Boot Actuator, but its HTTP exposure is currently limited to health endpoints. The counters should be queryable through the existing Actuator setup without changing transaction API responses or idempotency behavior.

## Goals

- Register the exact counter names `transactions.created`, `transactions.replayed`, and `transactions.conflicted`.
- Increment exactly one corresponding counter for each valid transaction request that reaches the idempotency decision and produces one of those outcomes.
- Make the counters queryable through the application's Actuator metrics endpoint.
- Preserve existing transaction, concurrency, HTTP status, and error-response contracts.

## User Stories

### US-001: Count transaction creation outcomes
**Description:** As an operator, I want counters for created transactions, idempotent replays, and idempotency conflicts so that I can understand the outcomes of transaction creation requests.

**Acceptance Criteria:**
- [ ] The Micrometer registry contains counters named exactly `transactions.created`, `transactions.replayed`, and `transactions.conflicted`.
- [ ] A request that inserts a new transaction increments `transactions.created` exactly once and does not increment either other counter.
- [ ] A request with an existing key and an equal normalized request increments `transactions.replayed` exactly once and does not increment either other counter.
- [ ] A request with an existing key and a different normalized request increments `transactions.conflicted` exactly once and does not increment either other counter.
- [ ] Conflict counting does not change the existing `409 Conflict` response; replay and creation responses retain their existing status codes and bodies.
- [ ] Invalid requests that fail validation before the transaction service's idempotency decision do not increment any of these counters.
- [ ] Concurrent requests with the same key and same request produce exactly one `transactions.created` increment; every other successful request is counted as a replay.
- [ ] Automated tests verify the counter values for each outcome and the concurrent same-key case; `mvn test` passes.

### US-002: Query transaction counters through Actuator
**Description:** As an operator, I want to query the transaction outcome counters over the application's existing Actuator interface so that I can inspect the metrics without adding a separate monitoring system.

**Acceptance Criteria:**
- [ ] The Actuator `metrics` endpoint is exposed alongside the existing `health` endpoint; no other Actuator endpoints are exposed as part of this change.
- [ ] `GET /actuator/metrics/transactions.created`, `GET /actuator/metrics/transactions.replayed`, and `GET /actuator/metrics/transactions.conflicted` each return a successful response containing the corresponding metric name and current counter measurement.
- [ ] A request through the metrics endpoint does not change transaction behavior or increment any transaction outcome counter.
- [ ] An integration test verifies each metric can be queried through MockMvc and that its measurement reflects the outcomes exercised by the test; `mvn test` passes.

## Functional Requirements

- **FR-1:** The application must register three Micrometer counters with these exact names: `transactions.created`, `transactions.replayed`, and `transactions.conflicted`.
- **FR-2:** `transactions.created` must increase by one only when an idempotency key has no stored transaction and the request creates one.
- **FR-3:** `transactions.replayed` must increase by one only when a stored transaction exists for the key and its normalized request equals the incoming normalized request.
- **FR-4:** `transactions.conflicted` must increase by one only when a stored transaction exists for the key and its normalized request differs from the incoming normalized request, resulting in the existing idempotency conflict.
- **FR-5:** One request must increment at most one of the three counters. Counters must not include request-specific tags such as idempotency keys.
- **FR-6:** The application must expose Actuator's metrics endpoint over HTTP, while retaining the current health exposure and not broadening exposure to unrelated endpoints.
- **FR-7:** The metrics endpoint must support querying each counter by its exact metric name and return its current measurement.
- **FR-8:** Counter instrumentation must not alter transaction persistence, concurrency handling, response codes, response bodies, or validation behavior.

## Non-Goals (Out of Scope)

- Adding Prometheus, OpenTelemetry, a dashboard, alerting rules, or an external metrics backend.
- Adding per-key, per-currency, per-status, or other metric tags.
- Persisting or aggregating counters across process restarts or application instances.
- Changing the in-memory transaction store or making it durable/distributed.
- Counting malformed or invalid requests as transaction outcomes.

## Design Considerations

- Keep the counters untagged to avoid unbounded metric cardinality and keep their names stable.
- Counter values are process-local and reset when the application restarts. Multiple application instances will each report their own counters; aggregation is outside this scope.
- Only `health` and `metrics` should be HTTP-exposed through Actuator. Do not expose all Actuator endpoints.

## Technical Considerations

- **Existing flow:** `TransactionController.create` accepts validated `Idempotency-Key` and `TransactionRequest` input, calls `TransactionService.create`, and selects `201 Created` or `200 OK` from `CreateTransactionResult.created()`.
- **Idempotency decision:** `TransactionService.create` normalizes request amounts and uses `ConcurrentMap.compute` for an atomic per-key decision. It creates a new stored transaction when the key is absent, returns the original transaction for an equal normalized request, and throws `IdempotencyConflictException` for a different normalized request. Instrumentation must align counts with these decisions, including concurrent same-key requests.
- **Conflict handling:** `TransactionExceptionHandler.handleIdempotencyConflict` maps the existing exception to `409 Conflict`. Preserve that exception and response contract while ensuring the conflict outcome is counted once.
- **Validation contract:** Controller validation rejects invalid keys and request bodies before the service outcome is determined. Those requests are not created, replayed, or conflicted outcomes.
- **Callers and tests:** `TransactionController` is the HTTP caller of `TransactionService`; `TransactionServiceTest` constructs the service directly and exercises concurrency; `TransactionApiIntegrationTest` verifies replay, conflict, validation, and health/readiness endpoints. Update or extend these tests as needed, retaining their current contracts.
- **Dependencies and observability:** `pom.xml` already includes `spring-boot-starter-actuator`, which supplies Spring Boot's Micrometer integration. `src/main/resources/application.properties` currently exposes only `health` over HTTP. Configure the metrics endpoint for exposure and use the application's Micrometer `MeterRegistry`; do not add a separate exporter unless the existing dependency setup proves insufficient for querying Actuator metrics.
- **Endpoint contract:** Use the standard Actuator metric query path `/actuator/metrics/{metric.name}`. Keep the existing API route `/api/transactions` unchanged.

## Success Metrics

- The three exact counter names are present and each reflects its specified outcome increments.
- Automated unit and integration tests verify exact increments for creation, replay, conflict, and concurrent same-key requests, and verify Actuator queryability.
- Existing transaction API tests continue to pass without changes to their expected HTTP contracts.

## Open Questions

- None. Scope and counter semantics are defined above.
