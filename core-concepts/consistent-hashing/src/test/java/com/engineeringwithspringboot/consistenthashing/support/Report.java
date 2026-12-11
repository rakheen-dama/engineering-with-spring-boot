package com.engineeringwithspringboot.consistenthashing.support;

/** Prints a contract's measured numbers, pass or fail, so the README can quote them (build/test-results XML keeps them). */
public final class Report {

    private Report() {
    }

    public static String line(String format, Object... args) {
        var text = format.formatted(args);
        System.out.println("[result] " + text);
        return text;
    }
}
