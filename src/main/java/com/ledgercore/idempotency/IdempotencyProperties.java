package com.ledgercore.idempotency;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code lockTtl} só importa se o processo morrer com o lock; deve exceder a duração máxima da requisição. */
@ConfigurationProperties("ledger.idempotency")
record IdempotencyProperties(Duration lockTtl) {
}
