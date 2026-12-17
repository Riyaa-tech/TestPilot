package com.bank.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.bank.AbstractBankTest;
import org.junit.jupiter.api.Test;

class InterestCalculatorTest extends AbstractBankTest {

    @Test
    void fivePercentOfHundred() {
        assertEquals(5.0, new InterestCalculator().calculate(newAccount(100), 0.05));
    }
}
