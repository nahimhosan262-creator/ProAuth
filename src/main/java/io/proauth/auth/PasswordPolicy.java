package io.proauth.auth;

import java.nio.charset.StandardCharsets;

final class PasswordPolicy {
    private PasswordPolicy() {
    }

    static boolean accepts(String password) {
        return !password.isEmpty() && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
