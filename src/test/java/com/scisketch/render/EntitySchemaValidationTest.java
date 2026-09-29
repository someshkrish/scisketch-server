package com.scisketch.render;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import jakarta.persistence.EntityManagerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boots the real EntityManagerFactory (ddl-auto=validate) against a Postgres container
 * that Flyway migrates from V1 through V10 on an empty schema -- proves every @Entity in
 * com.scisketch.render.modal matches exactly what the migrations produce, independent of
 * any developer's local Postgres state. If an entity drifts (missing column, missing
 * table, wrong type), context load itself throws SchemaManagementException and this test
 * fails before the assertion below even runs -- this is the guard against the class of
 * bug that let org_id/revoked_tokens/user_session_state/user_preferences.language drift
 * silently for a long time under dev's old ddl-auto=update.
 */
@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class EntitySchemaValidationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void entityMappingsMatchFlywayMigratedSchema() {
        assertThat(entityManagerFactory).isNotNull();
    }
}
