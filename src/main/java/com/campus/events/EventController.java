package com.campus.events;

import com.campus.events.EventModels.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/events")
class EventController {
    private final EventService events;
    private final RegistrationService registrations;

    EventController(EventService events, RegistrationService registrations) {
        this.events = events;
        this.registrations = registrations;
    }

    @GetMapping
    Page list(@RequestParam(defaultValue = "0") @Min(0) int page,
              @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        return events.list(page, size);
    }

    @GetMapping("/{id}")
    Details detail(@PathVariable @Positive long id, @AuthenticationPrincipal Student student) {
        return events.detail(id, student);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Event create(@Valid @RequestBody CreateEvent input) {
        return events.create(input);
    }

    @PostMapping("/{id}/registrations")
    Registration register(@PathVariable @Positive long id, @AuthenticationPrincipal Student student) {
        return registrations.register(id, student.id());
    }

    @DeleteMapping("/{id}/registrations/me")
    Registration cancel(@PathVariable @Positive long id, @AuthenticationPrincipal Student student) {
        return registrations.cancel(id, student.id());
    }
}
