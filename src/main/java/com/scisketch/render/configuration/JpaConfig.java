package com.scisketch.render.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.logging.Logger;

/**
 * Controls local/dev schema bootstrap via app.db-init-mode. Flyway owns every schema
 * change now (see spring.jpa.hibernate.ddl-auto=validate in each profile's properties,
 * matching prod) -- this only decides whether Flyway runs on this startup and how:
 *   cold  - drops the schema (Flyway clean, requires spring.flyway.clean-disabled=false
 *           in dev only -- never enable clean in prod) and replays every migration from
 *           V1, so the DB ends up built entirely from db/migration, not from entities.
 *   warm  - skips Flyway entirely: no create/alter/drop, just app startup against
 *           whatever schema is already there. Only safe once at least one cold run (or
 *           an equivalent existing schema) has already happened -- a brand new DB in
 *           warm mode has no tables and Hibernate's validate will fail fast, which is
 *           the intended signal to run cold instead.
 * Any other value -- notably unset, which is prod's case, since only
 * application-dev.properties sets app.db-init-mode -- falls back to a plain
 * flyway.migrate(): the normal, non-destructive Spring Boot default. This fallback is
 * deliberately NOT "warm": prod must always apply pending migrations on deploy, never
 * silently skip them just because nothing set the mode.
 *
 * application-prod.properties already pins app.db-init-mode=migrate and leaves
 * spring.flyway.clean-disabled at its default (true), so cold/warm should never actually
 * reach this bean under the prod profile -- but that's config, not code, and config can
 * be overridden by a stray env var. The active-profile check below is the code-level
 * backstop: cold/warm refuse to run at all if the 'prod' profile is active, regardless
 * of what app.db-init-mode ends up set to.
 */
@Configuration
public class JpaConfig {

    private static final Logger log = Logger.getLogger(JpaConfig.class.getName());

    @Value("${app.db-init-mode:migrate}")
    private String dbInitMode;

    private final Environment environment;

    public JpaConfig(Environment environment) {
        this.environment = environment;
    }

    @Bean
    public FlywayMigrationStrategy flywayMigrationStrategy() {
        return flyway -> {
            boolean isProd = environment.acceptsProfiles(Profiles.of("prod"));
            String mode = dbInitMode.toLowerCase();

            if (isProd && (mode.equals("cold") || mode.equals("warm"))) {
                throw new IllegalStateException(
                        "app.db-init-mode=" + mode + " is not allowed with the 'prod' profile active -- "
                                + "cold/warm are local-dev-only (cold would drop the schema, warm would silently "
                                + "skip pending migrations). Unset app.db-init-mode or set it to 'migrate' in prod.");
            }

            switch (mode) {
                case "cold" -> {
                    log.info("app.db-init-mode=cold: dropping schema and replaying all Flyway migrations");
                    flyway.clean();
                    flyway.migrate();
                }
                case "warm" -> log.info("app.db-init-mode=warm: skipping Flyway, schema assumed already current");
                default -> {
                    log.info("app.db-init-mode=" + dbInitMode + ": running a normal flyway.migrate()");
                    flyway.migrate();
                }
            }
        };
    }
}
