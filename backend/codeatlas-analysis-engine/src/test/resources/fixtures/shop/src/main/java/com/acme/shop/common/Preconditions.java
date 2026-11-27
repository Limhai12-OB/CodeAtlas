package com.acme.shop.common;

public final class Preconditions {

    public static final int MAX_LENGTH = 200;

    private Preconditions() {
    }

    public static String requireNonBlank(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("blank");
        }
        return value;
    }
}
