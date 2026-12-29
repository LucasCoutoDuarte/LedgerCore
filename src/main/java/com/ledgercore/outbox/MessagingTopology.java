package com.ledgercore.outbox;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MessagingTopology {

    public static final String EVENTS_EXCHANGE = "ledger.events";
    public static final String DEAD_LETTER_EXCHANGE = "ledger.events.dlx";
    public static final String STATEMENTS_QUEUE = "ledger.statements";
    public static final String STATEMENTS_DLQ = "ledger.statements.dlq";

    @Bean
    Declarables ledgerTopology() {
        TopicExchange events = new TopicExchange(EVENTS_EXCHANGE);
        DirectExchange deadLetters = new DirectExchange(DEAD_LETTER_EXCHANGE);
        Queue statements = QueueBuilder.durable(STATEMENTS_QUEUE)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(STATEMENTS_DLQ)
                .build();
        Queue statementsDlq = QueueBuilder.durable(STATEMENTS_DLQ).build();
        Binding toStatements = BindingBuilder.bind(statements).to(events).with("#");
        Binding toDlq = BindingBuilder.bind(statementsDlq).to(deadLetters).with(STATEMENTS_DLQ);
        return new Declarables(events, deadLetters, statements, statementsDlq, toStatements, toDlq);
    }
}
