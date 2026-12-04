package com.deepwater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The other tests use H2 in PostgreSQL mode; production runs on PostgreSQL. This test starts a real PostgreSQL in
 * Docker, applies schema.sql to it and walks one signed-in journey, so a schema or SQL difference shows up here and
 * not after a deploy. It is skipped where Docker is not running (it runs in CI).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class PostgresIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Test
    void schemaAppliesOnPostgresAndASignedInJourneyWorks() {
        assertThat(db.queryForObject("select version()", String.class)).startsWith("PostgreSQL");

        String email = "pg-" + UUID.randomUUID() + "@example.test";
        var registered = http.postForObject(
                "/api/v1/auth/register",
                Map.of("name", "Postgres Learner", "email", email, "password", "A-good-demo-password-2026"),
                Map.class);
        assertThat(registered).containsKey("token");
        var signedIn = http.postForObject(
                "/api/v1/auth/login", Map.of("email", email, "password", "A-good-demo-password-2026"), Map.class);
        assertThat(signedIn).containsKey("token");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth((String) signedIn.get("token"));
        var history = http.exchange(
                "/api/v1/exam/polish-b1/attempts", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(history.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(history.getBody()).isEqualTo("[]");
    }
}
