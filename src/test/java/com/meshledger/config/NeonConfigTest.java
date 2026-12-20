package com.meshledger.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NeonConfigTest {
    private final NeonConfig config = new NeonConfig();

    @Test
    void separatesPoolAndMigrationsAndEnforcesTls() {
        var env = new MockEnvironment()
                .withProperty("DATABASE_URL", "postgresql://app:a%3Ab%40c+1@direct-pooler.invalid/db?sslmode=disable")
                .withProperty("DATABASE_URL_UNPOOLED", "postgresql://owner:test@direct.invalid:5432/db");
        var app = config.applicationDatabase(env);
        var migrations = config.migrationDatabase(env);
        assertThat(app.getUsername()).isEqualTo("app");
        assertThat(app.getPassword()).isEqualTo("a:b@c+1");
        assertThat(app.getJdbcUrl()).startsWith("jdbc:postgresql://direct-pooler.invalid/db?sslmode=verify-full")
                .doesNotContain("disable", "@");
        assertThat(migrations.getUsername()).isEqualTo("owner");
        assertThat(migrations.getJdbcUrl()).startsWith("jdbc:postgresql://direct.invalid/db?sslmode=verify-full");
    }

    @Test
    void preventsMigratingADifferentBranchOrDatabase() {
        var env = new MockEnvironment().withProperty("DATABASE_URL", "postgresql://app:test@one-pooler.invalid/db");
        for (String target : new String[]{"two.invalid/db", "one.invalid/other", "one-pooler.invalid/db"}) {
            env.setProperty("DATABASE_URL_UNPOOLED", "postgresql://owner:test@" + target);
            assertThatThrownBy(() -> config.migrationDatabase(env))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("owner:test");
        }
    }

    @Test
    void rejectsMissingOrMalformedSettingsWithoutLoggingTheUrl() {
        var env = new MockEnvironment();
        assertThatThrownBy(() -> config.migrationDatabase(env)).isInstanceOf(IllegalStateException.class);
        env.setProperty("DATABASE_URL", "malformed input");
        assertThatThrownBy(() -> config.applicationDatabase(env))
                .isInstanceOf(IllegalArgumentException.class).hasNoCause().hasMessageNotContaining("malformed input");
    }
}
