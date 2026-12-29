package com.ledgercore.ledger;

import com.ledgercore.shared.Money;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;

public record TransferRequest(
        @NotNull UUID sourceAccountId,
        @NotNull UUID targetAccountId,
        @NotNull @Positive @Digits(integer = Money.INTEGER_DIGITS, fraction = Money.SCALE) BigDecimal amount,
        @Schema(description = "ISO-4217", defaultValue = Money.DEFAULT_CURRENCY)
        @Pattern(regexp = "[A-Z]{3}") String currency) {

    public TransferRequest {
        currency = currency == null ? Money.DEFAULT_CURRENCY : currency;
    }

    /** 10 e 10.00 são o mesmo pedido, então precisam produzir o mesmo hash de idempotência. */
    TransferRequest normalized() {
        return new TransferRequest(sourceAccountId, targetAccountId, Money.normalize(amount), currency);
    }
}
