package com.campus.events;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@Testcontainers
@SpringBootTest(webEnvironment = RANDOM_PORT)
class CampusEventsIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("campus_integration_test");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(50);
    private static final String JOIN = "/events/42/registrations";
    @LocalServerPort int port;
    @Autowired JdbcTemplate sql;

    @AfterAll
    static void shutdown() {
        WORKERS.shutdownNow();
    }

    @BeforeEach
    void clearEvents() {
        // Never clear the developer's database if the test configuration changes.
        assertThat(sql.queryForObject("select current_database()", String.class))
                .isEqualTo(POSTGRES.getDatabaseName());
        sql.execute("truncate events cascade");
    }

    private void event(int id, int capacity, String status) {
        sql.update("""
                insert into events (id, title, capacity, registration_deadline, starts_at, status)
                values (?, ?, ?, now() + interval '1 day', now() + interval '2 days', ?)
                """, id, "Event " + id, capacity, status);
    }

    private CampusClient login(int id) throws Exception {
        return new CampusClient(port).login(id);
    }

    private void fillBoardGameClub() throws Exception {
        event(42, 2, "PUBLISHED");
        for (int id = 101; id <= 104; id++) {
            var result = login(id).join();
            assertThat(result.path("userId").asInt()).isEqualTo(id);
            assertThat(result.path("status").asText()).isEqualTo(id <= 102 ? "CONFIRMED" : "WAITLISTED");
        }
        assertRoster(List.of(101, 102), List.of(103, 104));
    }

    private void assertRoster(List<Integer> seated, List<Integer> waiting) {
        assertThat(sql.queryForList("""
                select user_id from registrations
                where event_id = 42 and status = 'CONFIRMED' order by user_id
                """, Integer.class)).isEqualTo(seated);
        assertThat(sql.queryForList("""
                select user_id from registrations
                where event_id = 42 and status = 'WAITLISTED' order by queue_seq
                """, Integer.class)).isEqualTo(waiting);
        assertThat(sql.queryForObject("select confirmed_count from events where id = 42", Integer.class))
                .isEqualTo(seated.size());
    }

    @Test
    void onlyPublishedEventsAppearInStablePages() throws Exception {
        var browser = new CampusClient(port);
        event(43, 1, "DRAFT");
        var empty = browser.get("/events?page=0&size=10");
        assertThat(empty.path("totalElements").asInt()).isZero();
        assertThat(empty.path("content").size()).isZero();
        event(44, 5, "PUBLISHED");
        event(42, 2, "PUBLISHED");
        var first = browser.get("/events?page=0&size=1");
        assertThat(first.path("totalElements").asInt()).isEqualTo(2);
        assertThat(first.path("totalPages").asInt()).isEqualTo(2);
        assertThat(first.at("/content/0/id").asInt()).isEqualTo(42);
        assertThat(browser.get("/events?page=1&size=1").at("/content/0/id").asInt()).isEqualTo(44);
        assertThat(browser.get("/events?page=2&size=1").path("content").size()).isZero();
        assertThat(browser.get("/events/42").path("capacity").asInt()).isEqualTo(2);
        browser.request("GET", "/events/43", null, 404);
        browser.request("GET", "/events?page=-1", null, 400);
        browser.request("GET", "/events?size=0", null, 400);
        browser.login(101).request("POST", "/events/43/registrations", null, 404);
    }

    @Test
    void eventCreationValidatesCapacityAndDates() throws Exception {
        var amy = login(101);
        var start = Instant.now().plusSeconds(7200);
        amy.request("POST", "/events", eventBody(0, start, start.minusSeconds(600)), 400);
        amy.request("POST", "/events", eventBody(2, start, start.plusSeconds(600)), 400);
        assertThat(sql.queryForObject("select count(*) from events", Integer.class)).isZero();
        amy.request("POST", "/events", eventBody(2, start, start.minusSeconds(600)), 201);
        assertThat(sql.queryForObject("select capacity from events", Integer.class)).isEqualTo(2);
    }

    private static Map<String, Object> eventBody(int capacity, Instant start, Instant deadline) {
        return Map.of("title", "Film club", "description", "Screening", "location", "Room 3",
                "capacity", capacity, "startsAt", start.toString(), "registrationDeadline", deadline.toString());
    }

    @Test
    void mutationsRequireAStudentAndCsrfToken() throws Exception {
        event(42, 1, "PUBLISHED");
        var browser = new CampusClient(port);
        browser.request("POST", JOIN, null, 401);
        browser.login(101).discardToken();
        browser.request("POST", JOIN, null, 403);
        assertRoster(List.of(), List.of());
    }

    @Test
    void registrationAndCancellationUseTheSessionIdentity() throws Exception {
        event(42, 2, "PUBLISHED");
        var amy = login(101);
        var ben = login(102);
        amy.request("POST", JOIN + "?userId=103", Map.of("userId", 103), 200);
        ben.join();
        assertRoster(List.of(101, 102), List.of());
        amy.request("DELETE", JOIN + "/me?userId=102", null, 200);
        assertRoster(List.of(102), List.of());
    }

    @Test
    void postgresEnforcesOneRowPerStudentAndTheCapacityBounds() throws Exception {
        event(42, 1, "PUBLISHED");
        login(101).join();
        assertThatThrownBy(() -> sql.update("""
                insert into registrations (event_id, user_id, status) values (42, 101, 'CANCELLED')
                """)).isInstanceOf(DataIntegrityViolationException.class);
        for (int count : List.of(-1, 2)) {
            assertThatThrownBy(() -> sql.update("update events set confirmed_count = ? where id = 42", count))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertRoster(List.of(101), List.of());
    }

    @Test
    void retriesPreserveQueueTicketsAndPromoteOnlyOnce() throws Exception {
        fillBoardGameClub();
        var chris = login(103);
        var retry = chris.join();
        assertThat(retry.path("queueSeq").asLong()).isEqualTo(1L);
        assertThat(retry.path("position").asInt()).isEqualTo(1);
        assertThat(login(101).join().path("status").asText()).isEqualTo("CONFIRMED");
        assertRoster(List.of(101, 102), List.of(103, 104));

        var amy = login(101);
        assertThat(amy.leave().path("status").asText()).isEqualTo("CANCELLED");
        assertThat(amy.leave().path("status").asText()).isEqualTo("CANCELLED");
        assertRoster(List.of(102, 103), List.of(104));
        assertThat(chris.get("/events/42").at("/myRegistration/status").asText()).isEqualTo("CONFIRMED");
        assertThat(login(104).get("/events/42").at("/myRegistration/position").asInt()).isEqualTo(1);
        assertThat(sql.queryForList("""
                select user_id from notification_outbox where event_id = 42 and kind = 'PROMOTED'
                """, Integer.class)).containsExactly(103);
        assertThat(sql.queryForObject("select count(*) from registrations", Integer.class)).isEqualTo(4);
    }

    @Test
    void leavingAndRejoiningGoesToTheBackOfTheQueue() throws Exception {
        fillBoardGameClub();
        var chris = login(103);
        chris.leave();
        chris.leave();
        assertRoster(List.of(101, 102), List.of(104));
        var rejoined = chris.join();
        assertThat(rejoined.path("queueSeq").asLong()).isEqualTo(3L);
        assertThat(rejoined.path("position").asInt()).isEqualTo(2);
        assertRoster(List.of(101, 102), List.of(104, 103));
    }

    @Test
    void simultaneousSignupCannotJumpAnExistingWaiter() throws Exception {
        event(42, 1, "PUBLISHED");
        var amy = login(101);
        amy.join();
        login(103).join();
        var evan = login(105);
        race(List.of(amy::leave, evan::join));
        assertRoster(List.of(103), List.of(105));
    }

    @Test
    void twoSessionsForTheSameStudentCannotClaimOrReleaseTwoSeats() throws Exception {
        event(42, 1, "PUBLISHED");
        var phone = login(101);
        var laptop = login(101);
        var signups = race(List.of(phone::join, laptop::join));
        assertThat(signups).allSatisfy(result -> assertThat(result.path("status").asText()).isEqualTo("CONFIRMED"));
        assertRoster(List.of(101), List.of());
        login(103).join();
        login(104).join();
        race(List.of(phone::leave, laptop::leave));
        assertRoster(List.of(103), List.of(104));
    }

    @Test
    void afterDeadlineCancellationStillWorksButNoOneMovesUp() throws Exception {
        fillBoardGameClub();
        sql.update("update events set registration_deadline = now() where id = 42");
        login(101).leave();
        login(105).request("POST", JOIN, null, 409);
        assertRoster(List.of(102), List.of(103, 104));
        assertThat(sql.queryForObject("""
                select count(*) from notification_outbox where kind = 'PROMOTED'
                """, Integer.class)).isZero();
    }

    @Test
    void failureDuringPromotionRollsBackTheWholeCancellation() throws Exception {
        fillBoardGameClub();
        // Force a real database failure at the promotion step without modifying application code.
        sql.execute("""
                create function fail_promotion() returns trigger language plpgsql as $$
                begin
                    raise exception 'intentional promotion failure';
                end;
                $$
                """);
        try {
            sql.execute("""
                    create trigger fail_promotion before update on registrations
                    for each row when (old.status = 'WAITLISTED' and new.status = 'CONFIRMED')
                    execute function fail_promotion()
                    """);
            login(101).request("DELETE", JOIN + "/me", null, 500);
            assertRoster(List.of(101, 102), List.of(103, 104));
            assertThat(sql.queryForObject("""
                    select count(*) from notification_outbox where kind = 'PROMOTED'
                    """, Integer.class)).isZero();
        } finally {
            sql.execute("drop function fail_promotion() cascade");
        }
    }

    @Test
    void fiftyStudentsRaceForOneSeatAcrossTwentyFreshRounds() throws Exception {
        sql.update("""
                insert into users (id, name) select i, 'Student ' || i
                from generate_series(1001, 1050) as g(i)
                """);
        List<Callable<JsonNode>> signups = new ArrayList<>();
        for (int id = 1001; id <= 1050; id++) {
            signups.add(login(id)::join);
        }
        for (int round = 1; round <= 20; round++) {
            clearEvents();
            event(42, 1, "PUBLISHED");
            var results = race(signups);
            assertThat(results.stream().filter(r -> r.path("status").asText().equals("CONFIRMED")).count())
                    .as("confirmed HTTP responses, round %d", round).isEqualTo(1L);
            assertThat(results.stream().filter(r -> r.path("status").asText().equals("WAITLISTED")).count())
                    .as("waitlisted HTTP responses, round %d", round).isEqualTo(49L);
            var totals = sql.queryForMap("""
                    select count(*) as records, count(distinct user_id) as students,
                           count(*) filter (where status = 'CONFIRMED') as seated,
                           count(*) filter (where status = 'WAITLISTED') as waiting,
                           count(distinct queue_seq) filter (where status = 'WAITLISTED') as tickets
                    from registrations where event_id = 42
                    """);
            assertThat(totals).as("registrations, round %d", round)
                    .containsEntry("records", 50L).containsEntry("students", 50L)
                    .containsEntry("seated", 1L).containsEntry("waiting", 49L).containsEntry("tickets", 49L);
            assertThat(sql.queryForObject("select confirmed_count from events where id = 42", Integer.class))
                    .as("counter, round %d", round).isEqualTo(1);
        }
    }

    private static List<JsonNode> race(List<Callable<JsonNode>> attempts) throws Exception {
        CountDownLatch ready = new CountDownLatch(attempts.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<JsonNode>> pending = new ArrayList<>();
        for (var attempt : attempts) {
            pending.add(WORKERS.submit(() -> {
                ready.countDown();
                start.await();
                return attempt.call();
            }));
        }
        try {
            assertThat(ready.await(15, TimeUnit.SECONDS)).as("all students ready").isTrue();
        } finally {
            start.countDown();
        }
        var responses = new ArrayList<JsonNode>();
        for (var request : pending) {
            responses.add(request.get(40, TimeUnit.SECONDS));
        }
        return responses;
    }
}
