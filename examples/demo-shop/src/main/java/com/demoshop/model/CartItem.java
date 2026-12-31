package com.demoshop.model;

/** A product and how many of it are in the cart. */
public record CartItem(Product product, int quantity) {

    public long lineTotal() {
        return product.priceCents() * quantity;
    }
}
