package com.campus.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A browser session with its own login cookie and CSRF token. */
final class CampusClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final ObjectMapper JSON = new ObjectMapper();
    private final URI base;
    private String cookie;
    private String token;

    CampusClient(int port) throws Exception {
        base = URI.create("http://127.0.0.1:" + port);
        get("/session");
    }

    CampusClient login(int userId) throws Exception {
        var session = request("POST", "/session", Map.of("userId", userId), 200);
        assertThat(session.path("user").path("id").asInt()).isEqualTo(userId);
        return this;
    }

    JsonNode get(String path) throws Exception {
        return request("GET", path, null, 200);
    }

    JsonNode join() throws Exception {
        return request("POST", "/events/42/registrations", null, 200);
    }

    JsonNode leave() throws Exception {
        return request("DELETE", "/events/42/registrations/me", null, 200);
    }

    void discardToken() {
        token = null;
    }

    JsonNode request(String method, String path, Object body, int expected)
            throws IOException, InterruptedException {
        var builder = HttpRequest.newBuilder(base.resolve(path))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json");
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        if (token != null && !method.equals("GET")) {
            builder.header("X-CSRF-Token", token);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));

        var response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s returned %s", method, path, response.body())
                .isEqualTo(expected);
        JsonNode result = JSON.readTree(response.body());
        if (path.equals("/session") && expected == 200) {
            // A successful login may rotate both credentials.
            cookie = response.headers().allValues("Set-Cookie").stream()
                    .filter(value -> value.startsWith("CAMPUS_SESSION="))
                    .map(value -> value.split(";", 2)[0])
                    .findFirst().orElse(cookie);
            token = result.path("csrfToken").asText();
            assertThat(cookie).isNotBlank();
            assertThat(token).isNotBlank();
        }
        return result;
    }
}
