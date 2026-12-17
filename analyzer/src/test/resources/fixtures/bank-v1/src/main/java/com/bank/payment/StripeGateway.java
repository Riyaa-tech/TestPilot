package com.bank.payment;

import com.bank.model.Account;

public class StripeGateway implements PaymentGateway {

    @Override
    public boolean charge(Account account, double amount) {
        // Fully qualified name, no import.
        double rounded = com.bank.util.MoneyUtils.round(amount);
        return rounded > 0;
    }
}
