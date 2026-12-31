package com.demoshop.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TaxRulesTest {

    @Test
    void eighteenPercent() {
        assertEquals(180, new TaxRules(1800).taxOn(1000));
    }
}
