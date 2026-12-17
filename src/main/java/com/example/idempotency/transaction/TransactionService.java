package com.example.idempotency.transaction;

import java.time.Instant;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class TransactionService {

    private static final Duration TTL = Duration.ofHours(1);

    private final ConcurrentMap<String, StoredTransaction> transactions = new ConcurrentHashMap<>();
    private final Clock clock;

    public TransactionService() {
        this(Clock.systemUTC());
    }

    TransactionService(Clock clock) {
        this.clock = clock;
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

        StoredTransaction stored = transactions.compute(idempotencyKey, (key, existing) -> {
            if (existing == null || !now.isBefore(existing.expiresAt())) {
                created.set(true);
                return new StoredTransaction(normalizedRequest, newTransaction, now.plus(TTL));
            }
            if (!existing.request().equals(normalizedRequest)) {
                throw new IdempotencyConflictException();
            }
            return existing;
        });

        return new CreateTransactionResult(stored.response(), created.get());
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
