package com.ledgercore.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/** Convenções monetárias: escala fixa de {@code NUMERIC(19,4)} e moeda ISO-4217. */
public final class Money {

    public static final int SCALE = 4;
    public static final int INTEGER_DIGITS = 15;
    public static final String DEFAULT_CURRENCY = "BRL";

    private Money() {
    }

    /** Nunca arredonda: mais de 4 casas decimais é erro do chamador, não motivo para perder centavos. */
    public static BigDecimal normalize(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY);
    }

    public static String requireIsoCurrency(String code) {
        try {
            return Currency.getInstance(code).getCurrencyCode();
        } catch (IllegalArgumentException e) {
            throw new LedgerException(ErrorCode.INVALID_REQUEST, "Unknown ISO-4217 currency: " + code, e);
        }
    }
}
