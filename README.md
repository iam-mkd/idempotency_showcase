# Idempotency Showcase

A small Spring Boot REST API for creating transactions with an `Idempotency-Key`.

## Run

Requires Java 21 or newer and Maven.

```shell
mvn spring-boot:run
```

## Create a transaction

```http
POST /api/transactions
Content-Type: application/json
Idempotency-Key: checkout-123

{
  "amount": 12.50,
  "currency": "USD",
  "description": "Order 42"
}
```

- A new request returns `201 Created` and a transaction containing a generated ID and creation time.
- Repeating the same request with the same key returns `200 OK` with the original transaction.
- Reusing a key with a different request returns `409 Conflict`.
- Each key expires after one hour; reuse after expiration creates a new transaction.
- Expired entries are swept periodically while remaining available for lazy expiry replacement.
- The key is required and limited to 128 characters. Amounts must be positive with at most two decimal places; currency must be a three-letter uppercase code.

The in-memory store makes same-process concurrent requests with the same key atomic, but it is cleared when the application restarts and is not shared across instances. Use a persistent store with a unique idempotency-key constraint for production.

## Health and readiness

Spring Boot Actuator exposes:

- `GET /actuator/health` for overall application health.
- `GET /actuator/health/readiness` for readiness probe status.

Only the health actuator endpoint is exposed over HTTP. The readiness check reflects whether the application is ready to receive traffic; add dependency-specific health indicators if readiness should also depend on external services.

## Test

```shell
mvn test
```
