package com.bank.report;

import com.bank.model.Account;

public class ReportFormatter {

    public String format(Account account) {
        return "Account " + account.getId() + ": " + account.getBalance();
    }
}
