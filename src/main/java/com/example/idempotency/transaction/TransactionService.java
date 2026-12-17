package com.example.idempotency.transaction;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Service;

@Service
public class TransactionService {

    private final ConcurrentMap<String, StoredTransaction> transactions = new ConcurrentHashMap<>();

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
        AtomicBoolean created = new AtomicBoolean(false);

        StoredTransaction stored = transactions.compute(idempotencyKey, (key, existing) -> {
            if (existing == null) {
                created.set(true);
                return new StoredTransaction(normalizedRequest, newTransaction);
            }
            if (!existing.request().equals(normalizedRequest)) {
                throw new IdempotencyConflictException();
            }
            return existing;
        });

        return new CreateTransactionResult(stored.response(), created.get());
    }

    private record StoredTransaction(TransactionRequest request, TransactionResponse response) {
    }
}
