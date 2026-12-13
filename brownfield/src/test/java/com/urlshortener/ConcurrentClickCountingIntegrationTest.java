package com.urlshortener;

import com.urlshortener.cache.UrlCache;
import com.urlshortener.service.UrlService;
import com.urlshortener.store.SqliteUrlRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ConcurrentClickCountingIntegrationTest {
    private static final String PUBLIC_BASE_URL = "https://short.example";
    private static final String DESTINATION = "https://example.com/concurrent-redirect";
    private static final int REPOSITORY_COUNT = 8;
    private static final int REDIRECTS_PER_REPOSITORY = 12;

    @TempDir
    Path temporaryDirectory;

    @Test
    void concurrentRedirectsAcrossIndependentRepositoriesDoNotLoseClickUpdates() throws Exception {
        Path database = temporaryDirectory.resolve("shared-urls.db");
        List<UrlService> services = new ArrayList<>();
        for (int i = 0; i < REPOSITORY_COUNT; i++) {
            SqliteUrlRepository repository = new SqliteUrlRepository(database);
            repository.initialize();
            services.add(new UrlService(repository,
                    new UrlCache(128, Duration.ofMinutes(1)), PUBLIC_BASE_URL));
        }

        UrlService creator = services.getFirst();
        var created = creator.createUrl(DESTINATION);
        int initialClicks = 5;
        for (int i = 0; i < initialClicks; i++) {
            assertEquals(DESTINATION, creator.redirect(created.shortCode()).orElseThrow());
        }

        int redirectCount = REPOSITORY_COUNT * REDIRECTS_PER_REPOSITORY;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService clients = Executors.newFixedThreadPool(redirectCount);
        try {
            List<Future<String>> responses = new ArrayList<>(redirectCount);
            for (int i = 0; i < redirectCount; i++) {
                UrlService service = services.get(i % REPOSITORY_COUNT);
                responses.add(clients.submit(() -> {
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting to start concurrent redirects");
                    }
                    return service.redirect(created.shortCode()).orElseThrow();
                }));
            }

            start.countDown();
            for (Future<String> response : responses) {
                assertEquals(DESTINATION, response.get(30, TimeUnit.SECONDS));
            }
        } finally {
            clients.shutdownNow();
            clients.awaitTermination(10, TimeUnit.SECONDS);
        }

        var finalStats = creator.getStats(created.shortCode()).orElseThrow();
        assertNotNull(finalStats);
        assertEquals(initialClicks + redirectCount, finalStats.totalClicks());
    }
}
