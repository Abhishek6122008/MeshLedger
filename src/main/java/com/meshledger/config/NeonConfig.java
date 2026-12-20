package com.meshledger.config;

import java.net.URI;
import org.springframework.boot.autoconfigure.jdbc.JdbcConnectionDetails;
import org.springframework.boot.autoconfigure.liquibase.LiquibaseConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("neon")
class NeonConfig {
    @Bean
    JdbcConnectionDetails applicationDatabase(Environment env) {
        return new Pooled(env.getRequiredProperty("DATABASE_URL"));
    }

    @Bean
    LiquibaseConnectionDetails migrationDatabase(Environment env) {
        var direct = new Direct(env.getRequiredProperty("DATABASE_URL_UNPOOLED"));
        var pooled = new Pooled(env.getRequiredProperty("DATABASE_URL"));
        if (!pooled.getJdbcUrl().equals(direct.getJdbcUrl().replaceFirst("^(jdbc:postgresql://[^.]+)\\.", "$1-pooler."))
                || direct.getJdbcUrl().matches("^jdbc:postgresql://[^.]+-pooler\\..*")) {
            throw new IllegalArgumentException("Expected pooled and direct URLs for the same Neon endpoint and database");
        }
        return direct;
    }

    private static final class Pooled extends Connection implements JdbcConnectionDetails {
        Pooled(String url) { super(url); }
    }

    private static final class Direct extends Connection implements LiquibaseConnectionDetails {
        Direct(String url) { super(url); }
    }

    // Keep credentials out of JDBC URLs and exception messages. Enforce TLS independently
    // of the libpq options supplied by the CLI.
    private abstract static class Connection {
        private final String jdbcUrl;
        private final String username;
        private final String password;

        Connection(String url) {
            URI uri;
            try {
                uri = URI.create(url);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("Malformed Neon database URL");
            }
            if (!("postgresql".equals(uri.getScheme()) || "postgres".equals(uri.getScheme()))
                    || uri.getHost() == null || uri.getRawPath().length() < 2
                    || uri.getUserInfo() == null || !uri.getUserInfo().matches("[^:]+:.+")) {
                throw new IllegalArgumentException("Expected a Neon PostgreSQL URL with credentials and database");
            }
            String[] credentials = uri.getUserInfo().split(":", 2);
            username = credentials[0];
            password = credentials[1];
            jdbcUrl = "jdbc:postgresql://" + uri.getHost() + (uri.getPort() == -1 || uri.getPort() == 5432 ? "" : ":" + uri.getPort())
                    + uri.getRawPath() + "?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&connectTimeout=8&socketTimeout=15";
        }

        public String getJdbcUrl() { return jdbcUrl; }
        public String getUsername() { return username; }
        public String getPassword() { return password; }
    }
}
