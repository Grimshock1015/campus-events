package com.campus.events;

import com.campus.events.EventModels.Student;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Local teaching login. Replace this demo selector with campus SSO before deployment. */
@RestController
@RequestMapping("/session")
class SessionController {
    private final JdbcClient db;
    private final SecurityContextRepository contexts;
    private final CsrfTokenRepository tokens;

    SessionController(JdbcClient db, SecurityContextRepository contexts, CsrfTokenRepository tokens) {
        this.db = db;
        this.contexts = contexts;
        this.tokens = tokens;
    }

    record SessionView(Student user, List<Student> students, String csrfToken) {}
    record Login(@Positive long userId) {}

    @GetMapping
    SessionView session(@AuthenticationPrincipal Student student, CsrfToken token) {
        List<Student> students = db.sql("SELECT id, name FROM users ORDER BY id")
                .query(Student.class).list();
        return new SessionView(student, students, token.getToken());
    }

    @PostMapping
    SessionView signIn(@Valid @RequestBody Login login, HttpServletRequest request,
                       HttpServletResponse response) {
        Student student = db.sql("SELECT id, name FROM users WHERE id = ?")
                .param(login.userId()).query(Student.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Student not found."));

        request.changeSessionId();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(student, null, List.of()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);

        // After switching students an old tab cannot act for the newly selected student.
        CsrfToken fresh = tokens.generateToken(request);
        tokens.saveToken(fresh, request, response);
        return session(student, fresh);
    }
}
