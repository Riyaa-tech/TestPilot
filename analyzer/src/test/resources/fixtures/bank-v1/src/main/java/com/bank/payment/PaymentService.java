package com.bank.payment;

import com.bank.model.Account;

public class PaymentService {

    private final PaymentGateway gateway;

    public PaymentService(PaymentGateway gateway) {
        this.gateway = gateway;
    }

    public boolean pay(Account from, double amount) {
        if (!gateway.charge(from, amount)) {
            return false;
        }
        from.withdraw(amount);
        return true;
    }
}
