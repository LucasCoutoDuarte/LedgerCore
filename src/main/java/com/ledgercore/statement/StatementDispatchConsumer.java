package com.ledgercore.statement;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgercore.outbox.LedgerEvent;
import com.ledgercore.outbox.MessagingTopology;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gera os registros de extrato/notificação. Exceções sobem de propósito: o container repete a entrega
 * (spring.rabbitmq.listener.simple.retry) e, esgotadas as tentativas, a mensagem vai para a DLQ.
 */
@Component
public class StatementDispatchConsumer {

    private static final Logger log = LoggerFactory.getLogger(StatementDispatchConsumer.class);

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    StatementDispatchConsumer(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = MessagingTopology.STATEMENTS_QUEUE)
    @Transactional
    public void onEvent(Message message) throws IOException {
        LedgerEvent event = objectMapper.readValue(message.getBody(), LedgerEvent.class);
        Timestamp now = Timestamp.from(Instant.now());

        // Marca e efeitos na mesma transação: ou o evento foi processado por inteiro, ou será repetido.
        int inserted = jdbc.sql("""
                        INSERT INTO processed_events (event_id, processed_at) VALUES (?, ?)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .params(event.eventId(), now)
                .update();
        if (inserted == 0) {
            log.info("Ignoring duplicate event {}", event.eventId());
            return;
        }
        lockAccountsInIdOrder(event);
        for (LedgerEvent.Movement movement : event.movements()) {
            jdbc.sql("""
                            INSERT INTO statement_dispatches (id, event_id, account_id, transaction_id, event_type,
                                                              entry_type, amount, currency, balance_after, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """)
                    .params(UUID.randomUUID(), event.eventId(), movement.accountId(), event.transactionId(),
                            event.getClass().getSimpleName(), movement.entryType().name(), event.amount(),
                            event.currency(), movement.balanceAfter(), now)
                    .update();
        }
    }

    /**
     * As FKs dos INSERTs já travariam as contas (FOR KEY SHARE), mas na ordem dos movimentos, e isso forma
     * deadlock com as movimentações, que usam FOR UPDATE em ordem de id. Aqui vale a mesma ordem.
     */
    private void lockAccountsInIdOrder(LedgerEvent event) {
        jdbc.sql("SELECT id FROM accounts WHERE id IN (:ids) ORDER BY id FOR KEY SHARE")
                .param("ids", event.movements().stream().map(LedgerEvent.Movement::accountId).toList())
                .query(UUID.class)
                .list();
    }
}
