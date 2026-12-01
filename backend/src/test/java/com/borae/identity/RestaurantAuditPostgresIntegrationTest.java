package com.borae.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class RestaurantAuditPostgresIntegrationTest {

    private static final UUID ACTOR_ID = UUID.fromString("71000000-0000-0000-0000-000000000001");
    private static final UUID RESTAURANT_A_ID = UUID.fromString("72000000-0000-0000-0000-000000000001");
    private static final UUID RESTAURANT_B_ID = UUID.fromString("72000000-0000-0000-0000-000000000002");

    private static PostgreSQLContainer<?> postgres;

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        String externalUrl = System.getProperty("test.postgres.url");
        if (externalUrl != null && !externalUrl.isBlank()) {
            registry.add("spring.datasource.url", () -> externalUrl);
            registry.add("spring.datasource.username", () -> System.getProperty("test.postgres.username", "postgres"));
            registry.add("spring.datasource.password", () -> System.getProperty("test.postgres.password", "postgres"));
        } else {
            if (postgres == null) {
                postgres = new PostgreSQLContainer<>("postgres:16-alpine");
                postgres.start();
            }
            registry.add("spring.datasource.url", postgres::getJdbcUrl);
            registry.add("spring.datasource.username", postgres::getUsername);
            registry.add("spring.datasource.password", postgres::getPassword);
        }
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> true);
    }

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void insertFixtures() {
        jdbc.update("INSERT INTO user_account (id, full_name, email, password_hash) VALUES (?, ?, ?, ?)",
                ACTOR_ID, "Audit Actor", "audit-actor@example.com", "test-hash");
        jdbc.update("INSERT INTO restaurant (id, name, slug, description) VALUES (?, ?, ?, ?)",
                RESTAURANT_A_ID, "Restaurant A", "audit-restaurant-a", "Fixture A");
        jdbc.update("INSERT INTO restaurant (id, name, slug, description) VALUES (?, ?, ?, ?)",
                RESTAURANT_B_ID, "Restaurant B", "audit-restaurant-b", "Fixture B");
    }

    @Test
    void persistsAuditEventsAndKeepsQueriesScopedToOneRestaurant() {
        UUID eventA = UUID.randomUUID();
        UUID eventB = UUID.randomUUID();
        insertEvent(eventA, RESTAURANT_A_ID, "PROFILE_UPDATED", "Campos alterados: phone");
        insertEvent(eventB, RESTAURANT_B_ID, "COVER_UPLOADED", "Imagem de capa enviada.");

        List<String> eventTypes = jdbc.query("""
                SELECT event_type
                FROM restaurant_audit_event
                WHERE restaurant_id = ?
                ORDER BY created_at DESC
                """, (result, row) -> result.getString("event_type"), RESTAURANT_A_ID);

        assertEquals(List.of("PROFILE_UPDATED"), eventTypes);
        assertEquals(ACTOR_ID, jdbc.queryForObject(
                "SELECT actor_user_id FROM restaurant_audit_event WHERE id = ?", UUID.class, eventA));
        assertEquals("Audit Actor", jdbc.queryForObject(
                "SELECT actor_name FROM restaurant_audit_event WHERE id = ?", String.class, eventA));
        assertEquals("MANAGER", jdbc.queryForObject(
                "SELECT actor_role FROM restaurant_audit_event WHERE id = ?", String.class, eventA));
        assertEquals("Campos alterados: phone", jdbc.queryForObject(
                "SELECT summary FROM restaurant_audit_event WHERE id = ?", String.class, eventA));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM restaurant_audit_event WHERE restaurant_id = ?", Integer.class, RESTAURANT_B_ID));
    }

    @Test
    void databaseRejectsAuditEventsForUnknownRestaurants() {
        assertThrows(DataIntegrityViolationException.class,
                () -> insertEvent(UUID.randomUUID(), UUID.randomUUID(), "PROFILE_UPDATED", "Campos alterados: name"));
    }

    @Test
    void auditHistoryIndexSupportsRestaurantAndDescendingTimestampLookup() {
        for (int index = 0; index < 105; index++) {
            jdbc.update("""
                    INSERT INTO restaurant_audit_event
                        (id, restaurant_id, actor_user_id, actor_name, actor_role, event_type, summary, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), RESTAURANT_A_ID, ACTOR_ID, "Audit Actor", "MANAGER",
                    "PROFILE_UPDATED", "Campos alterados: name",
                    java.sql.Timestamp.from(Instant.now().plusSeconds(index)));
        }

        Integer newestEvents = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT id
                    FROM restaurant_audit_event
                    WHERE restaurant_id = ?
                    ORDER BY created_at DESC
                    LIMIT 100
                ) recent
                """, Integer.class, RESTAURANT_A_ID);

        assertEquals(100, newestEvents);
        assertTrue(jdbc.queryForObject("""
                SELECT COUNT(*) FROM pg_indexes
                WHERE schemaname = current_schema()
                  AND indexname = 'idx_restaurant_audit_event_restaurant_created'
                """, Integer.class) > 0);
        assertTrue(jdbc.queryForObject("""
                SELECT COUNT(*) FROM pg_indexes
                WHERE schemaname = current_schema()
                  AND indexname = 'idx_restaurant_audit_event_restaurant_created_id'
                """, Integer.class) > 0);
    }

    private void insertEvent(UUID id, UUID restaurantId, String eventType, String summary) {
        jdbc.update("""
                INSERT INTO restaurant_audit_event
                    (id, restaurant_id, actor_user_id, actor_name, actor_role, event_type, summary, subject_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, restaurantId, ACTOR_ID, "Audit Actor", "MANAGER", eventType, summary, null);
    }
}
