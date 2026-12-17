package com.bank.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bank.TestData;
import org.junit.jupiter.api.Test;

class AccountTest {

    @Test
    void depositIncreasesBalance() {
        Account account = new Account(1L, 100);
        account.deposit(50);
        assertEquals(150, account.getBalance());
    }

    @Test
    void cannotOverdraw() {
        Account account = TestData.richAccount();
        assertThrows(IllegalStateException.class, () -> account.withdraw(2_000_000));
    }
}
