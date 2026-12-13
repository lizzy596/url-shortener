package com.urlshortener;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.urlshortener.cache.UrlCache;
import com.urlshortener.http.Routes;
import com.urlshortener.limit.RollingRateLimiter;
import com.urlshortener.metrics.ServiceMetrics;
import com.urlshortener.service.UrlService;
import com.urlshortener.store.SqliteUrlRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UrlServiceIntegrationTest {
    private static final String PUBLIC_BASE_URL = "https://short.example";
    private static final String DESTINATION = "https://example.com/private-destination";
    private static final String PASSWORD = "correct horse battery staple";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir Path temporaryDirectory;
    private HttpServer server;
    private ExecutorService serverExecutor;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
        if (serverExecutor != null) serverExecutor.shutdownNow();
    }

    @Test
    void createsShortUrlsAndPersistsMappingsAcrossRepositoryRestart() {
        Path database = temporaryDirectory.resolve("urls.db");
        UrlService firstService = newService(database);
        var created = firstService.createUrl("https://example.com/a?x=1");
        assertTrue(created.shortCode().matches("[A-Za-z0-9]{8}"));
        assertEquals(PUBLIC_BASE_URL + "/" + created.shortCode(), created.shortUrl());
        assertEquals("https://example.com/a?x=1", newService(database).redirect(created.shortCode()).orElseThrow());
        assertEquals(1L, newService(database).getStats(created.shortCode()).orElseThrow().totalClicks());
    }

    @Test
    void rejectsUnsupportedOrUnsafeDestinationUrls() {
        UrlService service = newService(temporaryDirectory.resolve("validation.db"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> service.createUrl("javascript:alert(1)"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> service.createUrl("//example.com/path"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> service.createUrl("https://user:pass@example.com/"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> service.createUrl("https://example.com/\nmalicious"));
    }

    @Test
    void unknownCodesDoNotProduceStatsOrRedirects() {
        UrlService service = newService(temporaryDirectory.resolve("unknown.db"));
        assertTrue(service.redirect("AbCd1234").isEmpty());
        assertTrue(service.getStats("AbCd1234").isEmpty());
    }

    @Test
    void legacyLinksContinueToRedirectWithoutCredentials() throws Exception {
        startHttpService("legacy.db");
        String code = createLink("https://example.com/legacy", null, null);

        HttpResponse<String> redirect = get("/" + code);
        assertEquals(302, redirect.statusCode());
        assertEquals("https://example.com/legacy", redirect.headers().firstValue("Location").orElseThrow());
        assertNoStore(redirect);

        HttpResponse<String> stats = get("/api/v1/urls/" + code + "/stats");
        assertEquals(200, stats.statusCode());
        assertEquals(1L, JSON.readTree(stats.body()).get("totalClicks").asLong());
    }

    @Test
    void protectedRedirectAndStatsRequirePasswordHeaderAndRejectedRequestsDoNotCount() throws Exception {
        startHttpService("protected.db");
        String code = createLink(DESTINATION, null, PASSWORD);

        HttpResponse<String> missing = get("/" + code);
        assertEquals(401, missing.statusCode());
        assertNoStore(missing);
        assertNoDestination(missing);

        HttpResponse<String> incorrect = getWithPassword("/" + code, "incorrect password");
        assertEquals(401, incorrect.statusCode());
        assertNoStore(incorrect);
        assertNoDestination(incorrect);

        // Passwords in URLs are not accepted as an alternative to the designated header.
        HttpResponse<String> queryPassword = get("/" + code + "?password=" +
                java.net.URLEncoder.encode(PASSWORD, StandardCharsets.UTF_8));
        assertEquals(401, queryPassword.statusCode());
        assertNoStore(queryPassword);
        assertNoDestination(queryPassword);

        HttpResponse<String> missingStatsPassword = get("/api/v1/urls/" + code + "/stats");
        assertEquals(401, missingStatsPassword.statusCode());
        assertNoStore(missingStatsPassword);
        assertNoDestination(missingStatsPassword);

        HttpResponse<String> incorrectStatsPassword = getWithPassword(
                "/api/v1/urls/" + code + "/stats", "incorrect password");
        assertEquals(401, incorrectStatsPassword.statusCode());
        assertNoStore(incorrectStatsPassword);
        assertNoDestination(incorrectStatsPassword);

        HttpResponse<String> redirect = getWithPassword("/" + code, PASSWORD);
        assertEquals(302, redirect.statusCode());
        assertEquals(DESTINATION, redirect.headers().firstValue("Location").orElseThrow());
        assertNoStore(redirect);

        HttpResponse<String> stats = getWithPassword("/api/v1/urls/" + code + "/stats", PASSWORD);
        assertEquals(200, stats.statusCode());
        assertEquals(1L, JSON.readTree(stats.body()).get("totalClicks").asLong());
        assertFalse(stats.body().contains(PASSWORD));
    }

    @Test
    void expirationTakesPrecedenceOverPasswordAndDoesNotIncrementClicks() throws Exception {
        startHttpService("expired.db");
        String code = createLink(DESTINATION, "2020-01-01T00:00:00Z", PASSWORD);

        HttpResponse<String> noPassword = get("/" + code);
        assertEquals(410, noPassword.statusCode());
        assertNoStore(noPassword);
        assertNoDestination(noPassword);

        HttpResponse<String> correctPassword = getWithPassword("/" + code, PASSWORD);
        assertEquals(410, correctPassword.statusCode());
        assertNoStore(correctPassword);
        assertNoDestination(correctPassword);

        HttpResponse<String> expiredStats = get("/api/v1/urls/" + code + "/stats");
        assertEquals(410, expiredStats.statusCode());
        assertNoStore(expiredStats);
        assertNoDestination(expiredStats);

        HttpResponse<String> unknown = get("/AbCd1234");
        assertEquals(404, unknown.statusCode());
        assertNoStore(unknown);

        // Expiration does not authorize a click; the protected stats endpoint remains unavailable too.
        HttpResponse<String> statsWithPassword = getWithPassword(
                "/api/v1/urls/" + code + "/stats", PASSWORD);
        assertEquals(410, statsWithPassword.statusCode());
        assertNoStore(statsWithPassword);
    }

    @Test
    void malformedExpirationIsRejectedWithoutEchoingPassword() throws Exception {
        startHttpService("invalid-expiration.db");
        HttpResponse<String> response = postCreate("https://example.com/invalid", "not-a-timestamp", PASSWORD);
        assertEquals(400, response.statusCode());
        assertNoStore(response);
        assertFalse(response.body().contains(PASSWORD));
    }

    @Test
    void concurrentAuthorizedRedirectsAreCountedExactlyOnceEach() throws Exception {
        startHttpService("concurrent-http.db");
        String code = createLink("https://example.com/concurrent", null, PASSWORD);
        int requestCount = 48;
        ExecutorService clients = Executors.newFixedThreadPool(12);
        try {
            List<Callable<HttpResponse<String>>> requests = new ArrayList<>();
            for (int i = 0; i < requestCount; i++) {
                requests.add(() -> getWithPassword("/" + code, PASSWORD));
            }
            List<Future<HttpResponse<String>>> results = clients.invokeAll(requests);
            for (Future<HttpResponse<String>> result : results) {
                HttpResponse<String> response = result.get();
                assertEquals(302, response.statusCode());
                assertEquals("https://example.com/concurrent",
                        response.headers().firstValue("Location").orElseThrow());
            }
        } finally {
            clients.shutdownNow();
        }

        HttpResponse<String> stats = getWithPassword("/api/v1/urls/" + code + "/stats", PASSWORD);
        assertEquals(200, stats.statusCode());
        assertEquals(requestCount, JSON.readTree(stats.body()).get("totalClicks").asLong());
    }

    @Test
    void concurrentRedirectsIncrementClickCountWithoutLostUpdates() throws Exception {
        UrlService service = newService(temporaryDirectory.resolve("concurrent-service.db"));
        var created = service.createUrl("https://example.com/concurrent");
        int requestCount = 64;
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> requests = new ArrayList<>();
            for (int i = 0; i < requestCount; i++) {
                requests.add(() -> service.redirect(created.shortCode()).orElseThrow());
            }
            List<Future<String>> results = executor.invokeAll(requests);
            for (Future<String> result : results) assertEquals("https://example.com/concurrent", result.get());
        } finally {
            executor.shutdownNow();
        }
        assertEquals(requestCount, service.getStats(created.shortCode()).orElseThrow().totalClicks());
    }

    @Test
    void cacheMissFallsBackToPersistentStorage() {
        Path database = temporaryDirectory.resolve("cache-fallback.db");
        UrlService service = newService(database);
        var created = service.createUrl("https://example.com/cache-fallback");
        UrlService freshService = newService(database);
        assertEquals("https://example.com/cache-fallback", freshService.redirect(created.shortCode()).orElseThrow());
        assertEquals(1L, freshService.getStats(created.shortCode()).orElseThrow().totalClicks());
    }

    @Test
    void differentConcurrentCreationsReceiveDistinctCodes() throws Exception {
        UrlService service = newService(temporaryDirectory.resolve("unique-codes.db"));
        int creationCount = 40;
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> creations = new ArrayList<>();
            for (int i = 0; i < creationCount; i++) {
                int index = i;
                creations.add(() -> service.createUrl("https://example.com/item/" + index).shortCode());
            }
            var codes = new java.util.HashSet<String>();
            for (Future<String> result : executor.invokeAll(creations)) assertTrue(codes.add(result.get()));
            assertEquals(creationCount, codes.size());
        } finally {
            executor.shutdownNow();
        }
    }

    private void startHttpService(String databaseName) throws Exception {
        Path database = temporaryDirectory.resolve(databaseName);
        SqliteUrlRepository repository = new SqliteUrlRepository(database);
        repository.initialize();
        UrlService service = new UrlService(repository,
                new UrlCache(1_000, Duration.ofMinutes(5)), PUBLIC_BASE_URL);
        Config config = new Config(PUBLIC_BASE_URL, database, 0, 1_000, Duration.ofMinutes(5),
                60, 5_000, 5_000, 5_000, Set.of());
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 128);
        server.createContext("/", new Routes(service, new RollingRateLimiter(100_000),
                new ServiceMetrics(), config).handler());
        serverExecutor = Executors.newFixedThreadPool(16);
        server.setExecutor(serverExecutor);
        server.start();
    }

    private String createLink(String destination, String expiresAt, String password) throws Exception {
        HttpResponse<String> response = postCreate(destination, expiresAt, password);
        assertEquals(201, response.statusCode(), response.body());
        JsonNode body = JSON.readTree(response.body());
        assertTrue(body.hasNonNull("shortCode"));
        assertFalse(response.body().contains(PASSWORD));
        assertFalse(response.body().toLowerCase().contains("password_hash"));
        return body.get("shortCode").asText();
    }

    private HttpResponse<String> postCreate(String destination, String expiresAt, String password) throws Exception {
        var body = JSON.createObjectNode().put("destinationUrl", destination);
        if (expiresAt != null) body.put("expiresAt", expiresAt);
        if (password != null) body.put("password", password);
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri("/api/v1/urls"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                        .build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri(path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getWithPassword(String path, String password) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri(path))
                        .header("X-Link-Password", password).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        assertNotNull(server);
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private static void assertNoStore(HttpResponse<?> response) {
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(null));
    }

    private static void assertNoDestination(HttpResponse<String> response) {
        assertTrue(response.headers().firstValue("Location").isEmpty());
        assertFalse(response.body().contains(DESTINATION));
    }

    private UrlService newService(Path database) {
        SqliteUrlRepository repository = new SqliteUrlRepository(database);
        repository.initialize();
        return new UrlService(repository, new UrlCache(128, Duration.ofMinutes(5)), PUBLIC_BASE_URL);
    }
}
