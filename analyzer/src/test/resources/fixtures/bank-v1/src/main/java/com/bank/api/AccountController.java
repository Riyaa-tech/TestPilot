package com.bank.api;

import com.bank.model.Account;
import com.bank.service.LoanService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccountController {

    private final LoanService loanService = new LoanService();

    @GetMapping("/interest")
    public double interest(long id, double balance) {
        return loanService.monthlyInterest(new Account(id, balance), 0.05);
    }
}
