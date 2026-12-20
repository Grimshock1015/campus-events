# Gather · Campus events

A bilingual campus registration app built with Java 17, Spring Boot, PostgreSQL 17 and Flyway. Students browse events, register, cancel and follow a live waitlist. Each event has its own queue and deadline.

[中文运行与课堂演示指南](docs/walkthrough.zh-CN.md)

![Gather showing Board Game Club and its waitlist](docs/preview.png)

## Run the app

Start Docker Desktop in Linux container mode. On Windows, double-click **Start.cmd** in the extracted project. It builds the application, waits for PostgreSQL and Spring Boot, and opens [Gather](http://127.0.0.1:8080/). **Stop.cmd** stops both services and keeps the data.

On any platform with Docker Compose v2 or later, run these commands from the project folder.

```sh
docker compose up --build -d --wait
docker compose ps
```

Open [http://127.0.0.1:8080/](http://127.0.0.1:8080/). The first build downloads images and Java dependencies. To stop, run `docker compose stop`. The named PostgreSQL volume persists across restarts.

The app and database bind to loopback ports 8080 and 55432. If startup fails, check these ports and run `docker compose logs --tail=80 app db`.

## Try the classroom example

1. Open **Board Game Club**. Amy and Ben have both seats. Chris and Dana are waiting, in that order.
2. As Amy, choose **Cancel registration** and confirm. Chris gets the seat and Dana moves to first in line.
3. Choose **Join waitlist** as Amy. She receives a new ticket behind Dana.
4. Switch to Chris using the student menu in the top right. He now sees a confirmed seat. The language control switches between English and Chinese.
5. To repeat the exercise with a fresh roster, create a two-seat event and register Amy, Ben, Chris and Dana in turn. The example dates are set once on first startup and eventually expire.

Changes show immediately after an action. Another open browser refreshes the roster every 15 seconds. Use separate browser profiles for independent sessions. Tabs in the same profile share a cookie.

## Develop and test

The Maven wrapper needs a JDK (17 recommended) and the test suite needs a running Docker engine. Tests start disposable PostgreSQL containers on random ports, separate from the demo database. Docker Compose does not have to be running.

```powershell
.\mvnw.cmd test
```

On macOS or Linux use `sh mvnw test`. To debug the Java app on the host, stop the Compose app first, then start only PostgreSQL.

```powershell
docker compose stop app
docker compose up -d --wait db
.\mvnw.cmd spring-boot:run
```

Use `sh mvnw spring-boot:run` on macOS or Linux. To use your own empty PostgreSQL database, supply `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD` to the Java process. Flyway applies the schema and example data once.

### What the tests check

- [CampusEventsIntegrationTest](src/test/java/com/campus/events/CampusEventsIntegrationTest.java) exercises HTTP calls with separate student cookies. In each of 20 rounds, 50 students simultaneously request one seat. The test checks the HTTP responses, 50 distinct rows, 1 confirmed seat, 49 different waitlist tickets and the stored event counter.
- Additional cases cover pagination, empty and unpublished events, invalid input, identity, database constraints, duplicate operations, returning to the queue, concurrent cancellation and signup, and the deadline. The rollback test deliberately raises a PostgreSQL error during promotion. A logged `intentional promotion failure` is expected for that test.
- [RestartIntegrationTest](src/test/java/com/campus/events/RestartIntegrationTest.java) starts two successive Spring applications against the same test database. The second reads an event created by the first and checks that Chris kept his promoted seat.

## HTTP API

Try the [published events](http://127.0.0.1:8080/events?page=0&size=10) or [event 42](http://127.0.0.1:8080/events/42) in your browser.

| Method | Path | Result |
| --- | --- | --- |
| GET | `/events?page=0&size=10` | Published events in ascending ID order. Zero-based pages, size 1–100. |
| GET | `/events/42` | Capacity, deadline, roster, waitlist and the current student's registration. |
| POST | `/events` | Create and publish an event with a positive capacity and a deadline at or before the start. |
| POST | `/events/42/registrations` | Return the existing active registration or join as confirmed or waitlisted. |
| DELETE | `/events/42/registrations/me` | Release the current student's seat or waitlist position. Repeating this is safe. |
| GET | `/session` | Get demo students, current identity and a CSRF token. |
| POST | `/session` | Select a demo student with a JSON body such as `{"userId":103}`. Rotates the cookie and token. |

For writes, keep the session cookie and send the latest token in the `X-CSRF-Token` header. Registration and cancellation take their identity from the signed-in session. This PowerShell example reads and then retries Chris's registration on the original roster.

```powershell
$base = 'http://127.0.0.1:8080'
$session = Invoke-RestMethod "$base/session" -SessionVariable browser
$session = Invoke-RestMethod "$base/session" -WebSession $browser -Method Post `
    -Headers @{'X-CSRF-Token'=$session.csrfToken} -ContentType 'application/json' `
    -Body '{"userId":103}'
Invoke-RestMethod "$base/events/42" -WebSession $browser
Invoke-RestMethod "$base/events/42/registrations" -WebSession $browser -Method Post `
    -Headers @{'X-CSRF-Token'=$session.csrfToken}
```

On the initial roster the last response has `status=WAITLISTED`, `queueSeq=1` and `position=1`. For event creation, send JSON with `title`, `capacity`, `registrationDeadline` and `startsAt`. Both times use ISO 8601 including an offset such as `2030-06-15T17:00:00Z`. The `description` and `location` fields are optional.

## How the program keeps the roster consistent

[EventController](src/main/java/com/campus/events/EventController.java) maps the routes. [EventService](src/main/java/com/campus/events/EventService.java) reads counts and names in one database snapshot. [RegistrationService](src/main/java/com/campus/events/RegistrationService.java) runs every change inside a transaction.

- Locking the event row with `SELECT ... FOR UPDATE` serializes conflicting changes for that event. The database checks the deadline after the lock is acquired.
- The [schema](src/main/resources/db/migration/V1__campus_schema.sql) uses a composite primary key on `(event_id, user_id)`. A retry returns the same active row. A student who cancels and later rejoins uses the same row with a new ticket if needed.
- A ticket identifies join order. A position counts the students still waiting up to and including that ticket. A confirmed withdrawal promotes the lowest ticket only while registration is open. A withdrawal from the queue never frees a seat.
- The transaction checks the stored count against the actual roster. A promotion also inserts a row in `notification_outbox`. Any failure rolls back the entire operation.

**Local classroom scope.** The student switcher is a demo login. All demo students may publish events and see the roster. Credentials in Compose are for local use. Replace the selector with campus authentication and assign access permissions before a public deployment. The outbox records pending notifications only. No email is sent.
