package com.ledgercore.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import com.ledgercore.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Binding.DestinationType;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxMessagingIT extends IntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    @Autowired
    private RabbitTemplate rabbit;
    @Autowired
    private AmqpAdmin amqpAdmin;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void everyMovementReachesTheStatementConsumer() {
        UUID source = createAccount();
        UUID target = createAccount();
        UUID deposit = transaction(deposit(newKey(), source, "100")).id();
        UUID transfer = transaction(transfer(newKey(), source, target, "40")).id();
        UUID reversal = transaction(reverse(newKey(), transfer)).id();

        awaitDispatches(deposit, 1);
        awaitDispatches(transfer, 2);
        awaitDispatches(reversal, 2);

        assertThat(jdbc.queryForList("""
                SELECT event_type FROM outbox_events
                 WHERE transaction_id IN (?, ?, ?) ORDER BY created_at""", String.class, deposit, transfer, reversal))
                .containsExactly("DepositCompleted", "TransferCompleted", "TransactionReversed");
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(count("""
                SELECT COUNT(*) FROM outbox_events
                 WHERE transaction_id IN (?, ?, ?) AND published_at IS NOT NULL""", deposit, transfer, reversal))
                .isEqualTo(3));
    }

    @Test
    void duplicatedMessagesAreIgnored() {
        UUID account = createAccount();
        UUID deposit = transaction(deposit(newKey(), account, "10")).id();
        awaitDispatches(deposit, 1);
        String payload = jdbc.queryForObject("SELECT payload FROM outbox_events WHERE transaction_id = ?",
                String.class, deposit);

        publish(payload);
        publish(payload);
        // Consumidor único e fila FIFO: quando este chegar, as duplicatas já terão sido tratadas.
        awaitDispatches(transaction(deposit(newKey(), account, "1")).id(), 1);

        assertThat(dispatches(deposit)).isEqualTo(1);
        assertThat(count("""
                SELECT COUNT(*) FROM processed_events
                 WHERE event_id = (SELECT id FROM outbox_events WHERE transaction_id = ?)""", deposit)).isEqualTo(1);
    }

    @Test
    void persistentFailuresGoToTheDeadLetterQueue() {
        String poison = "{\"eventType\":\"Unknown\",\"id\":\"" + UUID.randomUUID() + "\"}";

        publish(poison);

        Message dead = rabbit.receive(MessagingTopology.STATEMENTS_DLQ, TIMEOUT.toMillis());
        assertThat(dead).isNotNull();
        assertThat(new String(dead.getBody(), StandardCharsets.UTF_8)).isEqualTo(poison);
    }

    @Test
    void unroutableEventStaysPendingUntilTheQueueIsBoundAgain() {
        Binding binding = new Binding(MessagingTopology.STATEMENTS_QUEUE, DestinationType.QUEUE,
                MessagingTopology.EVENTS_EXCHANGE, "#", null);
        UUID deposit;
        amqpAdmin.removeBinding(binding);
        try {
            deposit = transaction(deposit(newKey(), createAccount(), "10")).id();
            // Cobre vários ciclos do relay (500 ms): o broker dá ack, mas o evento não pode ser dado como enviado.
            await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> pending(deposit) == 1);
        } finally {
            amqpAdmin.declareBinding(binding);
        }
        awaitDispatches(deposit, 1);
    }

    @Test
    void rejectedMovementLeavesNoEventBehind() {
        int before = count("SELECT COUNT(*) FROM outbox_events");

        transfer(newKey(), createAccount(), createAccount(), "10");

        assertThat(count("SELECT COUNT(*) FROM outbox_events")).isEqualTo(before);
    }

    /** As FKs de statement_dispatches travam as contas: o consumidor precisa seguir a mesma ordem das movimentações. */
    @Test
    void consumerLocksAccountsInTheSameOrderAsTheLedger() {
        UUID first = createAccountWithBalance("100");
        UUID second = createAccountWithBalance("100");
        List<UUID> ordered = jdbc.queryForList("SELECT id FROM accounts WHERE id IN (?, ?) ORDER BY id", UUID.class,
                first, second);
        UUID lower = ordered.get(0);
        UUID higher = ordered.get(1);
        // A conta de id maior é a debitada, logo a primeira nos movimentos do evento.
        UUID transfer = transaction(transfer(newKey(), higher, lower, "10")).id();
        awaitDispatches(transfer, 2);
        String unseenEvent = jdbc.queryForObject("""
                SELECT replace(payload, id::text, gen_random_uuid()::text)
                  FROM outbox_events WHERE transaction_id = ?""", String.class, transfer);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.queryForList("SELECT id FROM accounts WHERE id = ? FOR UPDATE", lower);
            int thisBackend = count("SELECT pg_backend_pid()");
            publish(unseenEvent);
            await().atMost(TIMEOUT).until(() -> blockedBy(thisBackend) > 0);
            // Se o consumidor já segurasse "higher" enquanto espera "lower", o ciclo estaria formado.
            assertThatCode(() -> jdbc.queryForList("SELECT id FROM accounts WHERE id = ? FOR UPDATE NOWAIT", higher))
                    .doesNotThrowAnyException();
        });

        awaitDispatches(transfer, 4);
    }

    private int blockedBy(int backendPid) {
        return count("SELECT COUNT(*) FROM pg_stat_activity WHERE ? = ANY (pg_blocking_pids(pid))", backendPid);
    }

    private void publish(String payload) {
        rabbit.convertAndSend(MessagingTopology.EVENTS_EXCHANGE, "test", payload.getBytes(StandardCharsets.UTF_8));
    }

    private void awaitDispatches(UUID transactionId, int expected) {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(dispatches(transactionId)).isEqualTo(expected));
    }

    private int dispatches(UUID transactionId) {
        return count("SELECT COUNT(*) FROM statement_dispatches WHERE transaction_id = ?", transactionId);
    }

    private int pending(UUID transactionId) {
        return count("SELECT COUNT(*) FROM outbox_events WHERE transaction_id = ? AND published_at IS NULL",
                transactionId);
    }
}
