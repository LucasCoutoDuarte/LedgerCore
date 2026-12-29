package com.ledgercore.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxWriter {

    private final EntityManager entityManager;
    private final ObjectMapper objectMapper;

    OutboxWriter(EntityManager entityManager, ObjectMapper objectMapper) {
        this.entityManager = entityManager;
        this.objectMapper = objectMapper;
    }

    /** Grava o evento na transação corrente: ele existe se, e somente se, a movimentação for confirmada. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(LedgerEvent event) {
        try {
            entityManager.persist(new OutboxEvent(event.eventId(), event.transactionId(),
                    event.getClass().getSimpleName(), objectMapper.writeValueAsString(event), event.occurredAt()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize event " + event.eventId(), e);
        }
    }
}
