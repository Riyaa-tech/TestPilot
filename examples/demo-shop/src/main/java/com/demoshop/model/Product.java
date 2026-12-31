package com.demoshop.model;

/** A product with a price in cents. */
public record Product(String sku, String name, long priceCents) {
}
