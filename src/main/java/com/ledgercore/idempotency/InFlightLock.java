package com.ledgercore.idempotency;

import com.ledgercore.shared.ErrorCode;
import com.ledgercore.shared.LedgerException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Lock de processamento em voo por chave de idempotência (SET NX EX). */
@Component
class InFlightLock {

    private static final Logger log = LoggerFactory.getLogger(InFlightLock.class);

    /** Só remove o lock se ainda for o nosso: ele pode ter expirado e sido adquirido por outra requisição. */
    private static final RedisScript<Long> RELEASE = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final IdempotencyProperties properties;

    InFlightLock(StringRedisTemplate redis, IdempotencyProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** Devolve o token de posse, ou vazio se a chave já estiver em processamento. */
    Optional<String> tryAcquire(String idempotencyKey) {
        String token = UUID.randomUUID().toString();
        try {
            Boolean acquired = redis.opsForValue()
                    .setIfAbsent(redisKey(idempotencyKey), token, properties.lockTtl());
            return Boolean.TRUE.equals(acquired) ? Optional.of(token) : Optional.empty();
        } catch (DataAccessException e) {
            throw new LedgerException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Idempotency store unavailable, retry with the same Idempotency-Key", e);
        }
    }

    /** Falha aqui não pode virar erro para o cliente: a movimentação já foi confirmada e o TTL limpa o lock. */
    void release(String idempotencyKey, String token) {
        try {
            redis.execute(RELEASE, List.of(redisKey(idempotencyKey)), token);
        } catch (DataAccessException e) {
            log.warn("Could not release in-flight lock; it will expire in {}", properties.lockTtl(), e);
        }
    }

    static String redisKey(String idempotencyKey) {
        return "ledgercore:idempotency:" + idempotencyKey;
    }
}
