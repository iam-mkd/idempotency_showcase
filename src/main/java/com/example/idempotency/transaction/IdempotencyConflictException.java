package com.example.idempotency.transaction;

public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException() {
        super("Idempotency key has already been used with a different request");
    }
}
