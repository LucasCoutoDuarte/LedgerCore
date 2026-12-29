package com.ledgercore.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgercore.shared.ErrorCode;
import com.ledgercore.shared.LedgerException;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Idempotência em duas camadas: o Redis barra execuções simultâneas da mesma chave e o PostgreSQL guarda
 * o resultado definitivo, na mesma transação da movimentação.
 */
@Service
public class IdempotencyService {

    static final String REPLAYED_HEADER = "Idempotency-Replayed";
    private static final int MAX_KEY_LENGTH = 100;

    private final InFlightLock inFlightLock;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final ObjectMapper objectMapper;

    IdempotencyService(InFlightLock inFlightLock, EntityManager entityManager,
            PlatformTransactionManager transactionManager, ObjectMapper objectMapper) {
        this.inFlightLock = inFlightLock;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.objectMapper = objectMapper;
    }

    /**
     * Executa {@code action} no máximo uma vez por chave. Só sucesso é registrado: um erro de negócio
     * desfaz a transação e a mesma chave pode ser tentada de novo (por exemplo, após receber saldo).
     */
    public ResponseEntity<String> execute(String key, String operation, Object request, Supplier<?> action) {
        if (key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new LedgerException(ErrorCode.INVALID_REQUEST,
                    "Idempotency-Key must have between 1 and " + MAX_KEY_LENGTH + " characters");
        }
        String requestHash = RequestHasher.hash(operation, toJson(request));
        String token = inFlightLock.tryAcquire(key)
                .orElseThrow(() -> new LedgerException(ErrorCode.REQUEST_IN_PROGRESS,
                        "A request with this Idempotency-Key is still being processed"));
        try {
            return executeOnce(key, requestHash, action);
        } finally {
            inFlightLock.release(key, token);
        }
    }

    private ResponseEntity<String> executeOnce(String key, String requestHash, Supplier<?> action) {
        try {
            return transaction.execute(status ->
                    findCompleted(key, requestHash).orElseGet(() -> runAndRecord(key, requestHash, action)));
        } catch (DataIntegrityViolationException e) {
            // Se o lock do Redis se perdeu, a UNIQUE do PostgreSQL desfez esta execução: devolve a vencedora.
            return transaction.execute(status -> findCompleted(key, requestHash).orElseThrow(() -> e));
        }
    }

    private Optional<ResponseEntity<String>> findCompleted(String key, String requestHash) {
        IdempotencyRecord completed = entityManager.find(IdempotencyRecord.class, key);
        if (completed == null) {
            return Optional.empty();
        }
        if (!completed.getRequestHash().equals(requestHash)) {
            throw new LedgerException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "Idempotency-Key was already used with a different request");
        }
        return Optional.of(ResponseEntity.status(completed.getResponseStatus())
                .header(REPLAYED_HEADER, "true")
                .contentType(MediaType.APPLICATION_JSON)
                .body(completed.getResponseBody()));
    }

    private ResponseEntity<String> runAndRecord(String key, String requestHash, Supplier<?> action) {
        String body = toJson(action.get());
        HttpStatus status = HttpStatus.CREATED;
        entityManager.persist(new IdempotencyRecord(key, requestHash, status.value(), body, Instant.now()));
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize " + value.getClass().getSimpleName(), e);
        }
    }
}
