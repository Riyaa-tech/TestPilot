package com.demoshop.service;

import java.util.HashMap;
import java.util.Map;

/** Stock levels per SKU. */
public class InventoryService {

    private final Map<String, Integer> stock = new HashMap<>();

    public void restock(String sku, int quantity) {
        stock.merge(sku, quantity, Integer::sum);
    }

    public int available(String sku) {
        return stock.getOrDefault(sku, 0);
    }

    public boolean reserve(String sku, int quantity) {
        int have = available(sku);
        if (quantity <= 0 || have < quantity) {
            return false;
        }
        stock.put(sku, have - quantity);
        return true;
    }
}
