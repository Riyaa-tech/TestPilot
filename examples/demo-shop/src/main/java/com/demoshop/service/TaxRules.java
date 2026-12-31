package com.demoshop.service;

/** Sales tax in basis points (1800 = 18%). */
public class TaxRules {

    private final int rateBasisPoints;

    public TaxRules(int rateBasisPoints) {
        this.rateBasisPoints = rateBasisPoints;
    }

    public long taxOn(long amountCents) {
        return amountCents * rateBasisPoints / 10_000;
    }
}
