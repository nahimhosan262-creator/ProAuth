package io.proauth.db;

import java.util.Locale;

final class DatabaseJdbcUrl {
    private DatabaseJdbcUrl() {
    }

    static String mysql(String host, int port, String database, boolean useSsl) {
        return "jdbc:mysql://" + jdbcHost(host) + ":" + port + "/" + database
                + "?sslMode=" + (useSsl ? "VERIFY_IDENTITY" : "DISABLED");
    }

    static String mariaDb(String host, int port, String database, boolean useSsl) {
        return "jdbc:mariadb://" + jdbcHost(host) + ":" + port + "/" + database
                + "?sslMode=" + (useSsl ? "verify-full" : "disable");
    }

    static boolean isLoopbackHost(String host) {
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("localhost") || normalized.equals("127.0.0.1")
                || normalized.equals("::1") || normalized.equals("[::1]");
    }

    static void validateSsl(String host, boolean useSsl) {
        if (!useSsl && !isLoopbackHost(host)) {
            throw new IllegalArgumentException("TLS may only be disabled for a loopback database host.");
        }
    }

    private static String jdbcHost(String host) {
        String normalized = host.trim();
        return normalized.contains(":") && !normalized.startsWith("[")
                ? "[" + normalized + "]" : normalized;
    }
}
