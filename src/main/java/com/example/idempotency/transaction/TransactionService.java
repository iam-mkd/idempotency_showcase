package com.example.idempotency.transaction;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class TransactionService {

    private static final Duration TTL = Duration.ofHours(1);

    private final ConcurrentMap<String, StoredTransaction> transactions = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Counter createdCounter;
    private final Counter replayedCounter;
    private final Counter conflictedCounter;

    @Autowired
    public TransactionService(MeterRegistry meterRegistry) {
        this(meterRegistry, Clock.systemUTC());
    }

    TransactionService(MeterRegistry meterRegistry, Clock clock) {
        this.clock = clock;
        this.createdCounter = meterRegistry.counter("transactions.created");
        this.replayedCounter = meterRegistry.counter("transactions.replayed");
        this.conflictedCounter = meterRegistry.counter("transactions.conflicted");
    }

    public CreateTransactionResult create(String idempotencyKey, TransactionRequest request) {
        TransactionRequest normalizedRequest = new TransactionRequest(
                request.amount().setScale(2),
                request.currency(),
                request.description());
        Instant now = clock.instant();
        TransactionResponse newTransaction = new TransactionResponse(
                UUID.randomUUID(),
                normalizedRequest.amount(),
                normalizedRequest.currency(),
                normalizedRequest.description(),
                now);
        AtomicBoolean created = new AtomicBoolean(false);

        StoredTransaction stored;
        try {
            stored = transactions.compute(idempotencyKey, (key, existing) -> {
                if (existing == null || !now.isBefore(existing.expiresAt())) {
                    created.set(true);
                    return new StoredTransaction(normalizedRequest, newTransaction, now.plus(TTL));
                }
                if (!existing.request().equals(normalizedRequest)) {
                    throw new IdempotencyConflictException();
                }
                return existing;
            });
        } catch (IdempotencyConflictException exception) {
            conflictedCounter.increment();
            throw exception;
        }

        if (created.get()) {
            createdCounter.increment();
            return new CreateTransactionResult(stored.response(), true);
        }
        replayedCounter.increment();
        return new CreateTransactionResult(stored.response(), false);
    }

    @Scheduled(fixedRate = 300000)
    void removeExpiredTransactions() {
        Instant now = clock.instant();
        transactions.forEach((key, existing) -> {
            if (!now.isBefore(existing.expiresAt())) {
                transactions.computeIfPresent(key, (presentKey, present) ->
                        present == existing ? null : present);
            }
        });
    }

    private record StoredTransaction(
            TransactionRequest request,
            TransactionResponse response,
            Instant expiresAt) {
    }
}
