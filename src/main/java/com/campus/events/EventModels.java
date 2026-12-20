package com.campus.events;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.constraints.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

/** Immutable HTTP representations shared by the controllers and services. */
public final class EventModels {
    private EventModels() {}

    public record Student(long id, String name) implements Serializable {}

    public record Event(long id, String title, String description, String location,
                        int capacity, int confirmedCount, int waitlistCount,
                        Instant registrationDeadline, Instant startsAt, String status,
                        boolean registrationOpen) {}

    public record Page(List<Event> content, int page, int size, long totalElements, long totalPages) {}

    public record Details(@JsonUnwrapped Event event, List<Student> confirmed,
                          List<Student> waitlist, Registration myRegistration) {}

    public enum Status { CONFIRMED, WAITLISTED, CANCELLED }

    public record Registration(long eventId, long userId, Status status,
                               Long queueSeq, Integer position) {}

    public record CreateEvent(
            @NotBlank @Size(max = 150) String title,
            @Size(max = 1200) String description,
            @Size(max = 150) String location,
            @NotNull @Positive Integer capacity,
            @NotNull Instant registrationDeadline,
            @NotNull Instant startsAt) {}
}
