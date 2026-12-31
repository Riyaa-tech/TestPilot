package com.demoshop.service;

import com.demoshop.model.CartItem;
import com.demoshop.model.Product;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PriceCalculatorTest {

    private final List<CartItem> cart = List.of(
            new CartItem(new Product("P1", "Pen", 250), 4),
            new CartItem(new Product("P2", "Notebook", 1000), 1));

    @Test
    void subtotalAddsLines() {
        assertEquals(2000, new PriceCalculator(new TaxRules(1800)).subtotal(cart));
    }

    @Test
    void totalAddsTax() {
        assertEquals(2360, new PriceCalculator(new TaxRules(1800)).total(cart));
    }
}
