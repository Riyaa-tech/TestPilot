package com.demoshop.service;

import com.demoshop.model.CartItem;
import com.demoshop.model.Product;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CheckoutServiceTest {

    @Test
    void chargesTotalAndReservesStock() {
        InventoryService inventory = new InventoryService();
        inventory.restock("P1", 10);
        CheckoutService checkout = new CheckoutService(inventory, new PriceCalculator(new TaxRules(1000)));
        assertEquals(1100, checkout.checkout(List.of(new CartItem(new Product("P1", "Pen", 500), 2))));
        assertEquals(8, inventory.available("P1"));
    }

    @Test
    void outOfStockFails() {
        CheckoutService checkout = new CheckoutService(new InventoryService(), new PriceCalculator(new TaxRules(0)));
        assertThrows(IllegalStateException.class,
                () -> checkout.checkout(List.of(new CartItem(new Product("P9", "Lamp", 100), 1))));
    }
}
