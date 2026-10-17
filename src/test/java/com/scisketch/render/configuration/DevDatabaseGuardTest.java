package com.scisketch.render.configuration;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DevDatabaseGuardTest {

    private static MockEnvironment env(String profile, String url) {
        MockEnvironment env = new MockEnvironment();
        if (profile != null) {
            env.setActiveProfiles(profile);
        }
        if (url != null) {
            env.setProperty("spring.datasource.url", url);
        }
        return env;
    }

    @Test
    void devAllowsLocalHosts() {
        for (String url : new String[] {
                "jdbc:postgresql://localhost:5433/postgres",
                "jdbc:postgresql://127.0.0.1:5433/postgres",
                "jdbc:postgresql://[::1]:5433/postgres",
                "jdbc:postgresql://db:5432/postgres",
                "jdbc:postgresql://LOCALHOST/postgres?sslmode=disable",
                "jdbc:postgresql://user:pw@localhost:5433/postgres"}) {
            assertDoesNotThrow(() -> DevDatabaseGuard.check(env("dev", url)), url);
        }
    }

    @Test
    void devRejectsRemoteHosts() {
        for (String url : new String[] {
                "jdbc:postgresql://aws-0-ap-southeast-2.pooler.supabase.com:5432/postgres",
                "jdbc:postgresql://db.abcdefgh.supabase.co:5432/postgres",
                "jdbc:postgresql://localhost.evil.com:5432/postgres",
                "jdbc:postgresql://localhost:5433,aws-0.pooler.supabase.com:5432/postgres",
                "jdbc:postgresql://user:pw@aws-0.pooler.supabase.com:5432/postgres",
                "not-a-jdbc-url"}) {
            assertThrows(IllegalStateException.class, () -> DevDatabaseGuard.check(env("dev", url)), url);
        }
    }

    @Test
    void devRejectsTheExactProductionSupabaseUrlWithASpecificMessage() {
        for (String url : new String[] {
                "jdbc:postgresql://aws-0-ap-southeast-2.pooler.supabase.com:5432/postgres",
                "JDBC:POSTGRESQL://AWS-0-AP-SOUTHEAST-2.POOLER.SUPABASE.COM:5432/postgres",
                "jdbc:postgresql://aws-0-ap-southeast-2.pooler.supabase.com:6543/postgres?sslmode=require",
                "jdbc:postgresql://postgres.abcdef:pw@aws-0-ap-southeast-2.pooler.supabase.com:5432/postgres",
                // other pooler numbers / regions are matched by the regex too
                "jdbc:postgresql://aws-1-us-east-1.pooler.supabase.com:5432/postgres",
                "jdbc:postgresql://aws-0-eu-central-1.pooler.supabase.com:6543/postgres"}) {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> DevDatabaseGuard.check(env("dev", url)), url);
            assertTrue(e.getMessage().contains("PRODUCTION Supabase"), url);
            assertTrue(!e.getMessage().contains("pw@"), "credentials must not be echoed");
        }
    }

    @Test
    void supabaseHostPatternMatchesSupabaseOnly() {
        for (String host : new String[] {
                "aws-0-ap-southeast-2.pooler.supabase.com", "db.abcdefgh.supabase.co", "supabase.co", "x.supabase.com"}) {
            assertTrue(DevDatabaseGuard.SUPABASE_HOST.matcher(host).matches(), host);
        }
        for (String host : new String[] {"localhost", "db", "notsupabase.co", "supabase.co.evil.com", "supabase.example"}) {
            assertTrue(!DevDatabaseGuard.SUPABASE_HOST.matcher(host).matches(), host);
        }
    }

    @Test
    void otherSupabaseHostsGetTheSupabaseMessage() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> DevDatabaseGuard.check(
                env("dev", "jdbc:postgresql://db.abcdefgh.supabase.co:5432/postgres")));
        assertTrue(e.getMessage().contains("Supabase host 'db.abcdefgh.supabase.co'"));
    }

    @Test
    void devRejectsRemoteFlywayUrlEvenWhenDatasourceIsLocal() {
        MockEnvironment env = env("dev", "jdbc:postgresql://localhost:5433/postgres");
        env.setProperty("spring.flyway.url", "jdbc:postgresql://aws-0.pooler.supabase.com:5432/postgres");
        assertThrows(IllegalStateException.class, () -> DevDatabaseGuard.check(env));
    }

    @Test
    void messageNamesHostButNotCredentials() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> DevDatabaseGuard.check(
                env("dev", "jdbc:postgresql://user:s3cret@aws-0.pooler.supabase.com:5432/postgres")));
        assertTrue(e.getMessage().contains("aws-0.pooler.supabase.com"));
        assertTrue(!e.getMessage().contains("s3cret"));
    }

    @Test
    void otherProfilesAreNotChecked() {
        String remote = "jdbc:postgresql://aws-0.pooler.supabase.com:5432/postgres";
        assertDoesNotThrow(() -> DevDatabaseGuard.check(env("prod", remote)));
        assertDoesNotThrow(() -> DevDatabaseGuard.check(env("test", remote)));
        assertDoesNotThrow(() -> DevDatabaseGuard.check(env(null, remote)));
    }

    @Test
    void devWithNoDatasourceUrlIsIgnored() {
        assertDoesNotThrow(() -> DevDatabaseGuard.check(env("dev", null)));
    }
}
