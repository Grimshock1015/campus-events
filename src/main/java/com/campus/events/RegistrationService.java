package com.campus.events;

import com.campus.events.EventModels.Registration;
import com.campus.events.EventModels.Status;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Optional;


@Service
class RegistrationService {
    private final JdbcClient db;

    RegistrationService(JdbcClient db) {
        this.db = db;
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
