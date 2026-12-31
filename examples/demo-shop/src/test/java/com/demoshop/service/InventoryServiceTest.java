package com.demoshop.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryServiceTest {

    @Test
    void reservesWhenInStock() {
        InventoryService inventory = new InventoryService();
        inventory.restock("P1", 5);
        assertTrue(inventory.reserve("P1", 3));
        assertEquals(2, inventory.available("P1"));
    }

    @Test
    void refusesWhenShort() {
        InventoryService inventory = new InventoryService();
        inventory.restock("P1", 1);
        assertFalse(inventory.reserve("P1", 2));
    }
}
