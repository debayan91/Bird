package dev.debayan.auth.util;

public interface RateLimiter {
    boolean isAllowed(String key);
}
