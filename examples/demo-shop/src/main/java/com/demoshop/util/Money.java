package com.demoshop.util;

/** Formats cents for display: 123456 -> "1234.56". */
public final class Money {

    private Money() {
    }

    public static String format(long cents) {
        return String.format("%d.%02d", cents / 100, Math.abs(cents % 100));
    }
}
