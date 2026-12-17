package com.example.idempotency.transaction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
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
}
