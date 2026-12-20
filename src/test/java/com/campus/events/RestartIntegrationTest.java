package com.campus.events;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RestartIntegrationTest {
    @Test
    void createdEventsAndPromotionsSurviveRestart() throws Exception {
        // Two independent Spring applications use one isolated PostgreSQL data store.
        try (var postgres = new PostgreSQLContainer<>("postgres:17")) {
            postgres.start();
            long createdId;
            try (var first = start(postgres)) {
                var amy = new CampusClient(first.getWebServer().getPort()).login(101);
                var boardGames = amy.get("/events/42");
                assertThat(boardGames.at("/confirmed/0/name").asText()).isEqualTo("Amy");
                assertThat(boardGames.at("/waitlist/0/name").asText()).isEqualTo("Chris");
                amy.leave();
                var now = Instant.now();
                var created = amy.request("POST", "/events", Map.of("title", "Chess night",
                        "capacity", 12, "startsAt", now.plusSeconds(7200).toString(),
                        "registrationDeadline", now.plusSeconds(3600).toString()), 201);
                createdId = created.get("id").asLong();
            }
            try (var second = start(postgres)) {
                var chris = new CampusClient(second.getWebServer().getPort()).login(103);
                assertThat(chris.get("/events/" + createdId).get("title").asText()).isEqualTo("Chess night");
                var boardGames = chris.get("/events/42");
                assertThat(boardGames.at("/myRegistration/status").asText()).isEqualTo("CONFIRMED");
                assertThat(boardGames.at("/waitlist/0/name").asText()).isEqualTo("Dana");
                assertThat(boardGames.get("confirmedCount").asInt()).isEqualTo(2);
            }
        }
    }

    private ServletWebServerApplicationContext start(PostgreSQLContainer<?> postgres) {
        return (ServletWebServerApplicationContext) SpringApplication.run(CampusEventsApplication.class,
                "--server.port=0", "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword());
    }
}
