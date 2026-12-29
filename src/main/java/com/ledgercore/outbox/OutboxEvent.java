package com.ledgercore.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
class OutboxEvent {

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID transactionId;

    @Column(nullable = false, updatable = false, length = 50)
    private String eventType;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String payload;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant publishedAt;

    protected OutboxEvent() {
    }

    OutboxEvent(UUID id, UUID transactionId, String eventType, String payload, Instant createdAt) {
        this.id = id;
        this.transactionId = transactionId;
        this.eventType = eventType;
        this.payload = payload;
        this.createdAt = createdAt;
    }

    void markPublished(Instant at) {
        publishedAt = at;
    }

    UUID getId() {
        return id;
    }

    String getEventType() {
        return eventType;
    }

    String getPayload() {
        return payload;
    }
}
