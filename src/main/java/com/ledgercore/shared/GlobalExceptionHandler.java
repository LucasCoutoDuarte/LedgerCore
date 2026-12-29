package com.ledgercore.shared;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Todos os erros saem como RFC 9457 (application/problem+json); os de negócio incluem {@code code}. */
@RestControllerAdvice
class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler
    ProblemDetail handleLedgerException(LedgerException e) {
        return problem(e.code().status(), e.code().name(), e.getMessage());
    }

    /** Constraint do banco barrou o que a aplicação deixou passar: nada foi gravado. */
    @ExceptionHandler
    ProblemDetail handleIntegrityViolation(DataIntegrityViolationException e) {
        log.error("Database constraint rejected the operation", e);
        return problem(HttpStatus.CONFLICT, "INTEGRITY_VIOLATION", "The operation conflicts with the current state");
    }

    /** Pool esgotado, espera de lock acima do limite ou banco fora: o cliente pode repetir com a mesma chave. */
    @ExceptionHandler({CannotCreateTransactionException.class, TransactionTimedOutException.class,
            TransientDataAccessException.class})
    ProblemDetail handleUnavailable(RuntimeException e) {
        log.warn("Database temporarily unavailable", e);
        ErrorCode code = ErrorCode.SERVICE_UNAVAILABLE;
        return problem(code.status(), code.name(), "Temporarily unavailable, retry with the same Idempotency-Key");
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<String> errors = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .sorted()
                .toList();
        e.getBody().setProperty("errors", errors);
        return super.handleMethodArgumentNotValid(e, headers, status, request);
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}
