package com.ledgercore.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RequestNormalizationTest {

    private static final UUID ACCOUNT = UUID.randomUUID();

    @Test
    void equivalentAmountsNormalizeToTheSameRequest() {
        assertThat(deposit("10").normalized())
                .isEqualTo(deposit("10.00").normalized())
                .isEqualTo(deposit("1E+1").normalized());
    }

    @Test
    void currencyDefaultsToBrl() {
        assertThat(deposit("1").currency()).isEqualTo("BRL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.01", "1.00001", "1000000000000000", "1E+1000000000"})
    void rejectsAmountsThatDoNotFitTheLedger(String amount) {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            assertThat(validator.validate(deposit(amount))).isNotEmpty();
        }
    }

    private static DepositRequest deposit(String amount) {
        return new DepositRequest(ACCOUNT, new BigDecimal(amount), null);
    }
}
