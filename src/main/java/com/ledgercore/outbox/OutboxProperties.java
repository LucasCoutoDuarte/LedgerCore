package com.ledgercore.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("ledger.outbox")
record OutboxProperties(Duration pollInterval, int batchSize, Duration confirmTimeout) {
}
