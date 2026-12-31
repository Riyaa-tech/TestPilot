package com.demoshop.service;

import com.demoshop.model.CartItem;

import java.util.List;

/** Checks stock, reserves it and returns the amount to charge. */
public class CheckoutService {

    private final InventoryService inventory;
    private final PriceCalculator prices;

    public CheckoutService(InventoryService inventory, PriceCalculator prices) {
        this.inventory = inventory;
        this.prices = prices;
    }

    public long checkout(List<CartItem> items) {
        for (CartItem item : items) {
            if (inventory.available(item.product().sku()) < item.quantity()) {
                throw new IllegalStateException("Out of stock: " + item.product().name());
            }
        }
        items.forEach(item -> inventory.reserve(item.product().sku(), item.quantity()));
        return prices.total(items);
    }
}
