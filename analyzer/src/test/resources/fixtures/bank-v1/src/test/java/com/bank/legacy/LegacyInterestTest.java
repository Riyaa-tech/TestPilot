package com.bank.legacy;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** JUnit 4 test that uses fully qualified class names instead of imports. */
public class LegacyInterestTest {

    @Test
    public void tenPercent() {
        com.bank.model.Account account = new com.bank.model.Account(3L, 200);
        assertEquals(20.0, new com.bank.service.InterestCalculator().calculate(account, 0.1), 0.001);
    }
}
