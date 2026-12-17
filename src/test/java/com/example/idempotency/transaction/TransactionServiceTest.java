package com.example.idempotency.transaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class TransactionServiceTest {

    @Test
    void countsCreatedReplayAndConflictedRequestsByOutcome() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TransactionService service = new TransactionService(registry);
        TransactionRequest original = new TransactionRequest(
                new BigDecimal("12.5"),
                "USD",
                "Order 42");

        try {
            service.create("checkout-outcomes", original);
            service.create("checkout-outcomes", new TransactionRequest(
                    new BigDecimal("12.50"),
                    "USD",
                    "Order 42"));
            assertThrows(IdempotencyConflictException.class, () -> service.create(
                    "checkout-outcomes",
                    new TransactionRequest(new BigDecimal("18.00"), "USD", "Order 42")));

            assertEquals(1.0, registry.get("transactions.created").counter().count());
            assertEquals(1.0, registry.get("transactions.replayed").counter().count());
            assertEquals(1.0, registry.get("transactions.conflicted").counter().count());
        } finally {
            registry.close();
        }
    }

    @Test
    void expiresAnIdempotencyKeyAfterOneHour() {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        MutableClock clock = new MutableClock(start);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TransactionService service = new TransactionService(registry, clock);
        TransactionRequest request = new TransactionRequest(
                new BigDecimal("12.50"),
                "USD",
                "Order 42");

        try {
            CreateTransactionResult original = service.create("checkout-123", request);

            clock.setInstant(start.plusSeconds(59 * 60));
            CreateTransactionResult replay = service.create("checkout-123", request);
            assertFalse(replay.created());
            assertEquals(original.transaction().id(), replay.transaction().id());

            clock.setInstant(start.plusSeconds(60 * 60));
            CreateTransactionResult afterExpiry = service.create("checkout-123", request);
            assertTrue(afterExpiry.created());
            assertNotEquals(
                    original.transaction().id(),
                    afterExpiry.transaction().id());
            assertEquals(2.0, registry.get("transactions.created").counter().count());
            assertEquals(1.0, registry.get("transactions.replayed").counter().count());
        } finally {
            registry.close();
        }
    }

    @Test
    void countsOneCreationAndTheRemainingConcurrentRequestsAsReplays() throws Exception {
        int requestCount = 8;
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TransactionService service = new TransactionService(registry);
        TransactionRequest request = new TransactionRequest(
                new BigDecimal("12.50"),
                "USD",
                "Order 42");
        CyclicBarrier start = new CyclicBarrier(requestCount);
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);

        try {
            List<Future<CreateTransactionResult>> futures = new ArrayList<>();
            for (int i = 0; i < requestCount; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return service.create("checkout-123", request);
                }));
            }

            List<CreateTransactionResult> results = new ArrayList<>();
            for (Future<CreateTransactionResult> future : futures) {
                results.add(future.get());
            }

            Set<UUID> transactionIds = new HashSet<>();
            for (CreateTransactionResult result : results) {
                transactionIds.add(result.transaction().id());
            }
            assertEquals(1, transactionIds.size());
            assertEquals(1, results.stream().filter(CreateTransactionResult::created).count());
            assertEquals(1.0, registry.get("transactions.created").counter().count());
            assertEquals(7.0, registry.get("transactions.replayed").counter().count());
            assertEquals(0.0, registry.get("transactions.conflicted").counter().count());
        } finally {
            executor.shutdownNow();
            registry.close();
        }
    }

    @Test
    void countsEachConcurrentOutcomeExactlyOnceUnderContention() throws Exception {
        int requestsPerOutcome = 8;
        int requestCount = requestsPerOutcome * 2;
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TransactionService service = new TransactionService(registry);
        TransactionRequest original = new TransactionRequest(
                new BigDecimal("12.50"),
                "USD",
                "Order 42");
        TransactionRequest conflicting = new TransactionRequest(
                new BigDecimal("18.00"),
                "USD",
                "Order 42");
        CreateTransactionResult initial = service.create("checkout-contended", original);
        CyclicBarrier start = new CyclicBarrier(requestCount);
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);

        try {
            List<Future<CreateTransactionResult>> futures = new ArrayList<>();
            for (int i = 0; i < requestCount; i++) {
                TransactionRequest request = i < requestsPerOutcome ? original : conflicting;
                futures.add(executor.submit(() -> {
                    start.await();
                    try {
                        return service.create("checkout-contended", request);
                    } catch (IdempotencyConflictException exception) {
                        return null;
                    }
                }));
            }

            int replayed = 0;
            int conflicts = 0;
            for (Future<CreateTransactionResult> future : futures) {
                CreateTransactionResult result = future.get();
                if (result == null) {
                    conflicts++;
                } else {
                    assertFalse(result.created());
                    assertEquals(initial.transaction().id(), result.transaction().id());
                    replayed++;
                }
            }

            assertEquals(requestsPerOutcome, replayed);
            assertEquals(requestsPerOutcome, conflicts);
            assertEquals(1.0, registry.get("transactions.created").counter().count());
            assertEquals((double) requestsPerOutcome, registry.get("transactions.replayed").counter().count());
            assertEquals((double) requestsPerOutcome, registry.get("transactions.conflicted").counter().count());
        } finally {
            executor.shutdownNow();
            registry.close();
        }
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void setInstant(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
