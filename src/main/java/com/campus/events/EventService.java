package com.campus.events;

import com.campus.events.EventModels.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;

@Service
class EventService {
    private final JdbcClient db;
    private final RegistrationService registrations;

    EventService(JdbcClient db, RegistrationService registrations) {
        this.db = db;
        this.registrations = registrations;
    }

    private static final String PUBLISHED = """
            SELECT e.*,
                   e.registration_deadline > statement_timestamp() AS registration_open,
                   (SELECT count(*) FROM registrations r
                    WHERE r.event_id = e.id AND r.status = 'WAITLISTED') AS waitlist_count
            FROM events e WHERE e.status = 'PUBLISHED'
            """;

    private static final RowMapper<Event> MAP_EVENT = (row, index) -> new Event(
            row.getLong("id"), row.getString("title"), row.getString("description"),
            row.getString("location"), row.getInt("capacity"), row.getInt("confirmed_count"),
            row.getInt("waitlist_count"), row.getTimestamp("registration_deadline").toInstant(),
            row.getTimestamp("starts_at").toInstant(), row.getString("status"),
            row.getBoolean("registration_open"));

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(int page, int size) {
        long total = db.sql("SELECT count(*) FROM events WHERE status = 'PUBLISHED'")
                .query(Long.class).single();
        List<Event> rows = db.sql(PUBLISHED + " ORDER BY e.id LIMIT ? OFFSET ?")
                .params(size, (long) page * size).query(MAP_EVENT).list();
        return new Page(rows, page, size, total, (total + size - 1) / size);
    }

    // The counts, names and current student's status must come from one consistent snapshot.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Details detail(long id, Student student) {
        Event event = published(id);
        List<Student> confirmed = roster(id, Status.CONFIRMED);
        List<Student> waitlist = roster(id, Status.WAITLISTED);
        Registration mine = student == null ? null : registrations.find(id, student.id()).orElse(null);
        return new Details(event, confirmed, waitlist, mine);
    }

    private List<Student> roster(long id, Status status) {
        return db.sql("""
                SELECT u.id, u.name FROM registrations r JOIN users u ON r.user_id = u.id
                WHERE r.event_id = ? AND r.status = ?
                ORDER BY r.queue_seq, r.updated_at, u.id
                """).params(id, status.name()).query(Student.class).list();
    }

    @Transactional
    public Event create(CreateEvent input) {
        if (input.registrationDeadline().isAfter(input.startsAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Registration cannot close after the event starts.");
        }
        long id = db.sql("""
                INSERT INTO events (title, description, location, capacity, registration_deadline, starts_at, status)
                VALUES (?, ?, ?, ?, ?, ?, 'PUBLISHED') RETURNING id
                """).params(input.title().strip(), Objects.toString(input.description(), "").strip(),
                        Objects.toString(input.location(), "").strip(), input.capacity(),
                        Timestamp.from(input.registrationDeadline()), Timestamp.from(input.startsAt()))
                .query(Long.class).single();
        return published(id);
    }

    private Event published(long id) {
        return db.sql(PUBLISHED + " AND e.id = ?").param(id).query(MAP_EVENT)
                .optional().orElseThrow(EventService::notFound);
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Published event not found.");
    }
}
