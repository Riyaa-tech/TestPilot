package com.bank.service;

import com.bank.model.Account;

public class LoanService {

    // Same package: InterestCalculator needs no import.
    private final InterestCalculator calculator = new InterestCalculator();

    public double monthlyInterest(Account account, double yearlyRate) {
        return calculator.calculate(account, yearlyRate / 12);
    }
}
