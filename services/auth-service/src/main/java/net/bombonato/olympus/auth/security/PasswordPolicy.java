package net.bombonato.olympus.auth.security;

import net.bombonato.olympus.common.web.ApiException;

public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;

    private PasswordPolicy() {
    }

    public static void check(String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw ApiException.badRequest("Password must be at least 8 characters");
        }
    }
}
