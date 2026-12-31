package com.demoshop.service;

import com.demoshop.model.CartItem;

import java.util.List;

/** Cart totals: subtotal, tax and grand total. */
public class PriceCalculator {

    private final TaxRules taxRules;

    public PriceCalculator(TaxRules taxRules) {
        this.taxRules = taxRules;
    }

    public long subtotal(List<CartItem> items) {
        long sum = 0;
        for (CartItem item : items) {
            sum += item.lineTotal();
        }
        return sum;
    }

    public long total(List<CartItem> items) {
        long subtotal = subtotal(items);
        return subtotal + taxRules.taxOn(subtotal);
    }
}
