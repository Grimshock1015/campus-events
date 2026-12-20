package com.campus.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
class ApiErrors {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    record Error(String message) {}

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Error> businessError(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(new Error(ex.getReason()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Error invalidBody(MethodArgumentNotValidException ex) {
        var field = ex.getBindingResult().getFieldError();
        return new Error(field == null ? "Invalid request." : field.getField() + " " + field.getDefaultMessage());
    }

    @ExceptionHandler({HandlerMethodValidationException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Error invalidRequest() {
        return new Error("Invalid input. Use positive IDs, page >= 0, size 1–100 and ISO timestamps.");
    }

    @ExceptionHandler({DataAccessException.class, IllegalStateException.class})
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    Error databaseFailure(Exception ex) {
        log.error("Could not complete database operation", ex);
        return new Error("The operation failed. No changes were saved.");
    }
}
