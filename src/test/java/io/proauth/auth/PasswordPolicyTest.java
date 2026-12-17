package io.proauth.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordPolicyTest {
    @Test
    void acceptsSimpleAndComplexPasswordsUpToBcryptLimit() {
        assertTrue(PasswordPolicy.accepts("a"));
        assertTrue(PasswordPolicy.accepts("123456"));
        assertTrue(PasswordPolicy.accepts("Aa1!complex"));
        assertTrue(PasswordPolicy.accepts("a".repeat(72)));
    }

    @Test
    void rejectsEmptyPasswordsAndValuesOverBcryptUtf8Limit() {
        assertFalse(PasswordPolicy.accepts(""));
        assertFalse(PasswordPolicy.accepts("a".repeat(73)));
        assertFalse(PasswordPolicy.accepts("é".repeat(37)));
    }
}
