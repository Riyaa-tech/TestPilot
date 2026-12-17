package com.bank;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.model.Account;
import org.junit.jupiter.api.Test;

/** Shared base: not runnable itself, but its test method runs in every subclass. */
public abstract class AbstractBankTest {

    protected Account newAccount(double balance) {
        return new Account(1L, balance);
    }

    @Test
    void setupIsValid() {
        assertTrue(newAccount(10).getBalance() > 0);
    }
}
