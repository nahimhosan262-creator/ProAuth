package io.proauth.db;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DatabaseJdbcUrlTest {
    @Test
    void mysqlUsesVerifiedTlsByDefaultConfiguration() {
        assertEquals("jdbc:mysql://db.example:3306/proauth?sslMode=VERIFY_IDENTITY",
                DatabaseJdbcUrl.mysql("db.example", 3306, "proauth", true));
    }

    @Test
    void mariaDbUsesVerifiedTlsAndFormatsIpv6Hosts() {
        assertEquals("jdbc:mariadb://[2001:db8::1]:3306/proauth?sslMode=verify-full",
                DatabaseJdbcUrl.mariaDb("2001:db8::1", 3306, "proauth", true));
    }

    @Test
    void disablingTlsIsRestrictedToLoopbackHosts() {
        DatabaseJdbcUrl.validateSsl("localhost", false);
        DatabaseJdbcUrl.validateSsl("::1", false);
        assertThrows(IllegalArgumentException.class, () -> DatabaseJdbcUrl.validateSsl("db.example", false));
    }
}
