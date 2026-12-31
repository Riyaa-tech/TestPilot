package com.demoshop.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MoneyTest {

    @Test
    void formatsCents() {
        assertEquals("1234.56", Money.format(123456));
    }
}
