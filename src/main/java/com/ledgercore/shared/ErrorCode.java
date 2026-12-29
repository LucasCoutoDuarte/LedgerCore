package com.ledgercore.shared;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST),
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND),
    TRANSACTION_NOT_FOUND(HttpStatus.NOT_FOUND),
    REQUEST_IN_PROGRESS(HttpStatus.CONFLICT),
    ALREADY_REVERSED(HttpStatus.CONFLICT),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY),
    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_ENTITY),
    ACCOUNT_BLOCKED(HttpStatus.UNPROCESSABLE_ENTITY),
    CURRENCY_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
    SAME_ACCOUNT(HttpStatus.UNPROCESSABLE_ENTITY),
    ACCOUNT_NOT_ELIGIBLE(HttpStatus.UNPROCESSABLE_ENTITY),
    NOT_REVERSIBLE(HttpStatus.UNPROCESSABLE_ENTITY),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
