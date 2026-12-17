package com.bank.service;

import static com.bank.util.MoneyUtils.round;

import com.bank.model.Account;

public class InterestCalculator {

    public double calculate(Account account, double rate) {
        return round(account.getBalance() * rate);
    }
}
