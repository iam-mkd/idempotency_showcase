package com.example.idempotency.transaction;

public record CreateTransactionResult(TransactionResponse transaction, boolean created) {
}
