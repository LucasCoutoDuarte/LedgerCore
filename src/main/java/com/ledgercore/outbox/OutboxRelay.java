package com.ledgercore.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entrega "pelo menos uma vez": se o processo cair entre a confirmação do broker e o commit, o evento é
 * republicado e o consumidor descarta a repetição.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository events;
    private final RabbitTemplate rabbit;
    private final OutboxProperties properties;

    OutboxRelay(OutboxEventRepository events, RabbitTemplate rabbit, OutboxProperties properties) {
        this.events = events;
        this.rabbit = rabbit;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${ledger.outbox.poll-interval}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> pending = events.lockPending(properties.batchSize());
        Map<OutboxEvent, CorrelationData> sent = new LinkedHashMap<>();
        try {
            for (OutboxEvent event : pending) {
                CorrelationData correlation = new CorrelationData(event.getId().toString());
                rabbit.send(MessagingTopology.EVENTS_EXCHANGE, event.getEventType(), toMessage(event), correlation);
                sent.put(event, correlation);
            }
        } catch (AmqpException e) {
            log.warn("Broker unavailable; {} outbox events stay pending", pending.size() - sent.size(), e);
        }

        long deadline = System.nanoTime() + properties.confirmTimeout().toNanos();
        sent.forEach((event, correlation) -> {
            if (isConfirmed(event, correlation, deadline)) {
                event.markPublished(Instant.now());
            }
        });
    }

    /** O prazo é do lote inteiro, para a transação não segurar locks por batchSize x timeout. */
    private static boolean isConfirmed(OutboxEvent event, CorrelationData correlation, long deadline) {
        try {
            CorrelationData.Confirm confirm = correlation.getFuture()
                    .get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            // Mensagem sem fila de destino recebe ack mesmo assim; o "returned" é o que denuncia a perda.
            if (confirm.isAck() && correlation.getReturned() == null) {
                return true;
            }
            log.warn("Outbox event {} was not accepted (ack={}, reason={})", event.getId(), confirm.isAck(),
                    confirm.getReason());
        } catch (TimeoutException | ExecutionException e) {
            log.warn("No confirmation for outbox event {}; it stays pending", event.getId(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    private static Message toMessage(OutboxEvent event) {
        return MessageBuilder.withBody(event.getPayload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setMessageId(event.getId().toString())
                .setType(event.getEventType())
                .build();
    }
}
