package com.scisketch.render.configuration;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Refuses to start under the {@code dev} profile when the database is anywhere other than the
 * local Postgres (localhost / 127.0.0.1 / ::1 from a host-run app, or {@code db}, the compose
 * service name). Dev has Flyway {@code clean-disabled=false} and {@code app.db-init-mode=cold}
 * drops the whole schema, so a stray {@code SPRING_DATASOURCE_URL} pointing at the production
 * Supabase pooler would wipe production data -- this check makes that impossible.
 *
 * <p>It is an {@link EnvironmentPostProcessor} rather than a bean so it fails before any
 * DataSource, Hibernate or Flyway bean opens a connection. It reads the same resolved
 * {@code spring.datasource.url} (and {@code spring.flyway.url}, which overrides it for Flyway)
 * that those beans will use, so system env vars, command-line args and properties files are all
 * covered. The {@code prod} and {@code test} profiles are untouched. There is deliberately no
 * override switch.</p>
 *
 * <p>Two checks run per URL, strictest first: (1) a regex for the exact production Supabase URL
 * ({@link #PROD_SUPABASE_URL}) and any other Supabase host ({@link #SUPABASE_HOST}) give a
 * specific error, then (2) the allow-list rejects every remaining non-local host.</p>
 */
public class DevDatabaseGuard implements EnvironmentPostProcessor, Ordered {

    static final Set<String> ALLOWED_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "db");
    private static final List<String> URL_PROPERTIES = List.of("spring.datasource.url", "spring.flyway.url");
    private static final Pattern JDBC_AUTHORITY = Pattern.compile("^jdbc:postgresql://([^/?]+)", Pattern.CASE_INSENSITIVE);

    /**
     * A Supabase pooler JDBC URL for the {@code postgres} database, in any AWS region or pooler number
     * (e.g. {@code aws-0-ap-southeast-2}, {@code aws-1-us-east-1}); optionally with credentials, another
     * port, or a query string. Covers the production URL.
     */
    static final Pattern PROD_SUPABASE_URL = Pattern.compile(
            "jdbc:postgresql://([^/@]*@)?aws-\\d+-[a-z0-9-]+\\.pooler\\.supabase\\.com(:\\d+)?/postgres",
            Pattern.CASE_INSENSITIVE);
    /** Any Supabase host (pooler, db.<ref>.supabase.co, other regions) -- never valid for dev. */
    static final Pattern SUPABASE_HOST = Pattern.compile("(^|.*\\.)supabase\\.(co|com|net|in)$", Pattern.CASE_INSENSITIVE);

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        check(environment);
    }

    /** Runs after ConfigDataEnvironmentPostProcessor so application-dev.properties and active profiles are loaded. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    static void check(Environment environment) {
        if (!environment.acceptsProfiles(Profiles.of("dev"))) {
            return;
        }
        for (String property : URL_PROPERTIES) {
            String url = environment.getProperty(property);
            if (url == null || url.isBlank()) {
                continue;
            }
            if (PROD_SUPABASE_URL.matcher(url).find()) {
                throw new IllegalStateException(
                        "Refusing to start: " + property + " is a PRODUCTION Supabase pooler database "
                                + "(aws-N-<region>.pooler.supabase.com). The 'dev' profile must never use it -- "
                                + "app.db-init-mode=cold would run Flyway clean and wipe production. Unset the variable "
                                + "(check your shell, IDE run config and .env) so dev uses jdbc:postgresql://localhost:5433/...");
            }
            for (String host : hostsOf(url)) {
                if (SUPABASE_HOST.matcher(host).matches()) {
                    throw new IllegalStateException(
                            "Refusing to start: " + property + " points at the Supabase host '" + host + "'. "
                                    + "The 'dev' profile must only use the local Postgres (localhost, 127.0.0.1, ::1 or db).");
                }
                if (!ALLOWED_HOSTS.contains(host)) {
                    throw new IllegalStateException(
                            "Refusing to start: the 'dev' profile may only use the local Postgres, but " + property
                                    + " points at host '" + host + "'. Allowed hosts: localhost, 127.0.0.1, ::1, db. "
                                    + "dev can run Flyway clean (app.db-init-mode=cold), so it must never touch a "
                                    + "remote/production database such as Supabase. Unset the variable or point it "
                                    + "at the local db container (jdbc:postgresql://localhost:5433/...).");
                }
            }
        }
    }

    /** Hosts in a {@code jdbc:postgresql://h1:p1,h2:p2/db?...} URL; an unparseable URL yields a sentinel so it is rejected. */
    private static List<String> hostsOf(String url) {
        Matcher m = JDBC_AUTHORITY.matcher(url.trim());
        if (!m.find()) {
            return List.of("<unparseable: " + url.replaceAll("//[^@/]*@", "//***@") + ">");
        }
        String authority = m.group(1);
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        return java.util.Arrays.stream(authority.split(","))
                .map(DevDatabaseGuard::stripPort)
                .map(h -> h.toLowerCase(Locale.ROOT))
                .toList();
    }

    private static String stripPort(String hostPort) {
        String h = hostPort.trim();
        if (h.startsWith("[")) {
            int end = h.indexOf(']');
            return end > 0 ? h.substring(1, end) : h;
        }
        int colon = h.lastIndexOf(':');
        return colon >= 0 ? h.substring(0, colon) : h;
    }
}
