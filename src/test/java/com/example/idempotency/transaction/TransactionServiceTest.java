package com.example.idempotency.transaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import org.junit.jupiter.api.Test;

class TransactionServiceTest {

    @Test
    void expiresAnIdempotencyKeyAfterOneHour() {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        MutableClock clock = new MutableClock(start);
        TransactionService service = new TransactionService(clock);
        TransactionRequest request = new TransactionRequest(
                new BigDecimal("12.50"),
                "USD",
                "Order 42");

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
    }

    @Test
    void createsOnlyOneTransactionForConcurrentRequestsWithSameKey() throws Exception {
        int requestCount = 8;
        TransactionService service = new TransactionService();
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
        } finally {
            executor.shutdownNow();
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
