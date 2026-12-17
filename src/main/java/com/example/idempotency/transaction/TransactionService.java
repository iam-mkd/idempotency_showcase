package com.example.idempotency.transaction;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;

@Service
public class TransactionService {

    private final ConcurrentMap<String, StoredTransaction> transactions = new ConcurrentHashMap<>();
    private final Counter createdCounter;
    private final Counter replayedCounter;
    private final Counter conflictedCounter;

    public TransactionService(MeterRegistry meterRegistry) {
        this.createdCounter = meterRegistry.counter("transactions.created");
        this.replayedCounter = meterRegistry.counter("transactions.replayed");
        this.conflictedCounter = meterRegistry.counter("transactions.conflicted");
    }

    public CreateTransactionResult create(String idempotencyKey, TransactionRequest request) {
        TransactionRequest normalizedRequest = new TransactionRequest(
                request.amount().setScale(2),
                request.currency(),
                request.description());
        TransactionResponse newTransaction = new TransactionResponse(
                UUID.randomUUID(),
                normalizedRequest.amount(),
                normalizedRequest.currency(),
                normalizedRequest.description(),
                Instant.now());
        StoredTransaction candidate = new StoredTransaction(normalizedRequest, newTransaction);

        StoredTransaction stored = transactions.compute(idempotencyKey, (key, existing) -> {
            if (existing == null) {
                return candidate;
            }
            return existing;
        });

        if (stored == candidate) {
            createdCounter.increment();
            return new CreateTransactionResult(stored.response(), true);
        }
        if (!stored.request().equals(normalizedRequest)) {
            conflictedCounter.increment();
            throw new IdempotencyConflictException();
        }
        replayedCounter.increment();
        return new CreateTransactionResult(stored.response(), false);
    }

    private record StoredTransaction(TransactionRequest request, TransactionResponse response) {
    }
}
