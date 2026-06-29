package dev.debayan.auth.util;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class InMemoryRateLimiter implements RateLimiter {

    private final ConcurrentHashMap<String, WindowInfo> clientMap = new ConcurrentHashMap<>();
    private static final int MAX_REQUESTS = 10;
    private static final long WINDOW_SIZE_MS = 60000;

    @Override
    public boolean isAllowed(String key) {
        long now = System.currentTimeMillis();
        WindowInfo window = clientMap.compute(key, (k, current) -> {
            if (current == null || (now - current.windowStart) > WINDOW_SIZE_MS) {
                return new WindowInfo(now, new AtomicInteger(1));
            }
            current.requests.incrementAndGet();
            return current;
        });

        return window.requests.get() <= MAX_REQUESTS;
    }

    private static class WindowInfo {
        final long windowStart;
        final AtomicInteger requests;

        WindowInfo(long windowStart, AtomicInteger requests) {
            this.windowStart = windowStart;
            this.requests = requests;
        }
    }
}
