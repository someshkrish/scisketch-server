package com.scisketch.render.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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
 */
@Configuration
public class JpaConfig {

    private static final Logger log = Logger.getLogger(JpaConfig.class.getName());

    @Value("${app.db-init-mode:migrate}")
    private String dbInitMode;

    @Bean
    public FlywayMigrationStrategy flywayMigrationStrategy() {
        return flyway -> {
            switch (dbInitMode.toLowerCase()) {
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
