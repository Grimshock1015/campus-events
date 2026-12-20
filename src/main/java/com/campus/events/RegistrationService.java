package com.campus.events;

import com.campus.events.EventModels.Registration;
import com.campus.events.EventModels.Status;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Types;
import java.util.Optional;

import static com.campus.events.EventModels.Status.*;

@Service
class RegistrationService {
    private final JdbcClient db;

    RegistrationService(JdbcClient db) {
        this.db = db;
    }

    /**
     * Serialize changes to one event across all application instances. Always lock the event
     * before checking the student's row, vacancies or queue. Other events remain independent.
     */
    private void lockEvent(long eventId) {
        db.sql("SELECT id FROM events WHERE id = ? AND status = 'PUBLISHED' FOR UPDATE")
                .param(eventId).query(Long.class).optional().orElseThrow(EventService::notFound);
    }

    private boolean open(long eventId) {
        // A request may have waited on the lock past the deadline. Use database time now.
        return db.sql("SELECT clock_timestamp() < registration_deadline FROM events WHERE id = ?")
                .param(eventId).query(Boolean.class).single();
    }

    @Transactional
    public Registration register(long eventId, long userId) {
        lockEvent(eventId);
        var existing = find(eventId, userId).filter(r -> r.status() != CANCELLED);
        if (existing.isPresent()) {
            return existing.get(); // Retries keep the original ticket, even if signups just closed.
        }
        if (!open(eventId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Registration has closed.");
        }

        boolean confirmed = db.sql("""
                UPDATE events SET confirmed_count = confirmed_count + 1
                WHERE id = ? AND confirmed_count < capacity
                  AND NOT EXISTS (SELECT 1 FROM registrations
                                  WHERE event_id = events.id AND status = 'WAITLISTED')
                """).param(eventId).update() == 1;

        Long ticket = confirmed ? null : db.sql("""
                UPDATE events SET last_queue_seq = last_queue_seq + 1
                WHERE id = ? RETURNING last_queue_seq
                """).param(eventId).query(Long.class).single();

        // Rejoin by reusing the cancelled row, with a fresh ticket if the event is full.
        db.sql("""
                INSERT INTO registrations (event_id, user_id, status, queue_seq)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (event_id, user_id) DO UPDATE
                SET status = EXCLUDED.status, queue_seq = EXCLUDED.queue_seq, updated_at = clock_timestamp()
                """).param(eventId).param(userId).param((confirmed ? CONFIRMED : WAITLISTED).name())
                .param(4, ticket, Types.BIGINT).update();
        verifyCount(eventId);
        return find(eventId, userId).orElseThrow();
    }

    @Transactional
    public Registration cancel(long eventId, long userId) {
        lockEvent(eventId);
        Registration cancelled = new Registration(eventId, userId, CANCELLED, null, null);
        var current = find(eventId, userId);
        if (current.isEmpty() || current.get().status() == CANCELLED) {
            return cancelled;
        }

        db.sql("""
                UPDATE registrations SET status = 'CANCELLED', queue_seq = NULL, updated_at = clock_timestamp()
                WHERE event_id = ? AND user_id = ?
                """).params(eventId, userId).update();

        if (current.get().status() == CONFIRMED) {
            db.sql("UPDATE events SET confirmed_count = confirmed_count - 1 WHERE id = ?")
                    .param(eventId).update();
            if (open(eventId)) {
                promoteFirst(eventId);
            }
        }
        verifyCount(eventId);
        return cancelled;
    }

    private void promoteFirst(long eventId) {
        var next = db.sql("""
                UPDATE registrations SET status = 'CONFIRMED', queue_seq = NULL, updated_at = clock_timestamp()
                WHERE event_id = ? AND user_id = (
                    SELECT user_id FROM registrations
                    WHERE event_id = ? AND status = 'WAITLISTED'
                    ORDER BY queue_seq LIMIT 1
                ) RETURNING user_id
                """).params(eventId, eventId).query(Long.class).optional();
        if (next.isEmpty()) {
            return;
        }
        db.sql("UPDATE events SET confirmed_count = confirmed_count + 1 WHERE id = ?")
                .param(eventId).update();
        db.sql("INSERT INTO notification_outbox (event_id, user_id, kind) VALUES (?, ?, 'PROMOTED')")
                .params(eventId, next.get()).update();
    }

    private void verifyCount(long eventId) {
        boolean correct = db.sql("""
                SELECT e.confirmed_count = (SELECT count(*) FROM registrations r
                                            WHERE r.event_id = e.id AND r.status = 'CONFIRMED')
                FROM events e WHERE e.id = ?
                """).param(eventId).query(Boolean.class).single();
        if (!correct) {
            throw new IllegalStateException("Registration count mismatch for event " + eventId);
        }
    }

    // A ticket never changes while waiting. Position shrinks as earlier students leave the queue.
    Optional<Registration> find(long eventId, long userId) {
        return db.sql("""
                SELECT r.status, r.queue_seq,
                    CASE WHEN r.status = 'WAITLISTED' THEN
                        (SELECT count(*)::integer FROM registrations w
                         WHERE w.event_id = r.event_id AND w.queue_seq <= r.queue_seq)
                    END AS position
                FROM registrations r WHERE r.event_id = ? AND r.user_id = ?
                """).params(eventId, userId).query((row, index) -> new Registration(eventId, userId,
                        Status.valueOf(row.getString("status")), row.getObject("queue_seq", Long.class),
                        row.getObject("position", Integer.class))).optional();
    }
}
