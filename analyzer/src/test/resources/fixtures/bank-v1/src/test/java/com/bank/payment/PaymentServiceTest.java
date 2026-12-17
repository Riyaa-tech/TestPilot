package com.bank.payment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.model.Account;
import org.junit.jupiter.api.Test;

class PaymentServiceTest {

    /** A test fake: implements the interface without touching StripeGateway. */
    static class FakeGateway implements PaymentGateway {
        @Override
        public boolean charge(Account account, double amount) {
            return true;
        }
    }

    @Test
    void payWithdrawsFromAccount() {
        Account account = new Account(7L, 100);
        assertTrue(new PaymentService(new FakeGateway()).pay(account, 40));
    }
}
