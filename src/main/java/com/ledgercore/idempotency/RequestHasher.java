package com.ledgercore.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class RequestHasher {

    private RequestHasher() {
    }

    /** A operação entra no hash para que a mesma chave não sirva a endpoints diferentes. */
    static String hash(String operation, String requestJson) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((operation + '\n' + requestJson).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}
