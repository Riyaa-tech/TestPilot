package com.bank.payment;

import com.bank.model.Account;

public interface PaymentGateway {

    boolean charge(Account account, double amount);
}
