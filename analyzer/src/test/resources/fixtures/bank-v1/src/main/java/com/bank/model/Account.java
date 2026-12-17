package com.bank.model;

/** A bank account. */
public class Account {

    private final long id;
    private double balance;

    public Account(long id, double balance) {
        this.id = id;
        this.balance = balance;
    }

    public void deposit(double amount) {
        // Negative deposits are rejected.
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        balance += amount;
    }

    public void withdraw(double amount) {
        if (amount > balance) {
            throw new IllegalStateException("insufficient funds");
        }
        balance -= amount;
    }

    public double getBalance() {
        return balance;
    }

    public long getId() {
        return id;
    }
}
