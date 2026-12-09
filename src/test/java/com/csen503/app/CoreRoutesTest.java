package com.csen503.app;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.auth.AuthService;
import com.csen503.metrics.Metrics;
import com.csen503.metrics.MetricsSnapshot;
import io.javalin.Javalin;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CoreRoutesTest {
    static class FakeAuth implements AuthService {
        public String register(String u, String p) { return "t"; }
        public String login(String u, String p) { return "t"; }
        public String userForToken(String t) { return null; }
        public boolean userExists(String u) { return false; }
        public List<String> allUsers() { return List.of("alice", "bob"); }
    }

    static class FakeMetrics implements Metrics {
        public void messageIn(int b) {}
        public void messageOut(int b) {}
        public void processingTime(long n) {}
        public MetricsSnapshot snapshot() { return new MetricsSnapshot(3, 7, 1, 2, 3, 4, 0.5); }
    }

    Javalin app;
    HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void up() {
        app = Javalin.create();
        new CoreRoutes(new FakeAuth(), new FakeMetrics(), Config.defaults()).register(app);
        app.start(0); // port 0 = any free port
    }

    @AfterEach void down() { app.stop(); }

    HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + app.port() + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test void configUsersMetrics() throws Exception {
        HttpResponse<String> r = get("/api/config");
        assertEquals("{\"protocols\":[\"A\",\"B\"],\"defaultProtocol\":\"A\"}", r.body());
        // Jetty normalises the header to "application/json;charset=utf-8", so ignore the space.
        assertEquals("application/json;charset=utf-8", r.headers().firstValue("Content-Type").orElse("").replace("; ", ";"));
        assertEquals("[\"alice\",\"bob\"]", get("/api/users").body());
        assertTrue(get("/metrics").body().contains("\"activeConnections\":3"));
    }
}
