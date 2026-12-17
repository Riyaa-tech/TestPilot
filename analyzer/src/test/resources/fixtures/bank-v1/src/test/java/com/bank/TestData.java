package com.bank;

import com.bank.model.Account;

/** Helper with no test methods: must not be discovered as a test class. */
public final class TestData {

    public static Account richAccount() {
        return new Account(42L, 1_000_000);
    }
}
