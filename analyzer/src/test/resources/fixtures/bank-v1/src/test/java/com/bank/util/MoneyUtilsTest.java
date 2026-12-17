package com.bank.util;

import static com.bank.util.MoneyUtils.round;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MoneyUtilsTest {

    @Test
    void roundsToCents() {
        assertEquals(1.23, round(1.2345));
    }
}
