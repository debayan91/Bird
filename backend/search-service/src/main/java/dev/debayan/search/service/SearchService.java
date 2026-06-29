package dev.debayan.search.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.debayan.search.dto.SearchModels;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Set;

/**
 * Core business logic service for search operations.
 * Handles query normalization, Redis caching, and delegating to external providers.
 */
@Service
public class SearchService {

    // =====================================================
    // Dependencies
    // =====================================================

    private final RestClient restClient;
    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;
    
    private final String tavilyApiKey;
    private final String braveApiKey;

    /**
     * Injects all required external configuration and dependencies.
     */
    public SearchService(
            RestClient restClient,
            RedisTemplate<String, String> redisTemplate,
            ObjectMapper objectMapper,
            CircuitBreaker circuitBreaker,
            Retry retry,
            @Value("${tavily.api.key:}") String tavilyApiKey,
            @Value("${brave.api.key:}") String braveApiKey) {
        this.restClient = restClient;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.circuitBreaker = circuitBreaker;
        this.retry = retry;
        this.tavilyApiKey = tavilyApiKey;
        this.braveApiKey = braveApiKey;
    }

    // =====================================================
    // Constants
    // =====================================================

    private static final String REDIS_CACHE_PREFIX = "cache:search:";
    private static final Duration CACHE_TTL = Duration.ofHours(24);
    
    private static final String TAVILY_API_URL = "https://api.tavily.com/search";
    private static final String BRAVE_API_URL = "https://api.search.brave.com/res/v1/web/search";

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "of", "to", "is", "are", "what", "when", "where", "why", "how"
    );

    // =====================================================
    // Public API
    // =====================================================

    /**
     * Main entry point for performing a search.
     * Caches responses in Redis to minimize external API calls.
     *
     * @param rawQuery the original user search query
     * @return a standardized internal SearchResponse
     */
    public SearchModels.SearchResponse search(String rawQuery) {
        // 1. Normalize query
        String normalizedQuery = normalizeQuery(rawQuery);
        
        // 2. Generate SHA-256 hash
        String hash = generateSha256Hash(normalizedQuery);
        
        // 3. Build Redis cache key
        String cacheKey = buildCacheKey(hash);
        
        // 4. Check Redis
        SearchModels.SearchResponse cachedResponse = checkCache(cacheKey);
        
        // 5. If cache hit, return immediately
        if (cachedResponse != null) {
            return cachedResponse;
        }
        
        // 6. Otherwise, delegate to a provider search method
        SearchModels.SearchResponse response = performProviderSearch(normalizedQuery);
        
        // 7. Cache successful results
        if (response != null) {
            saveCache(cacheKey, response);
        }
        
        // 8. Return SearchResponse
        return response;
    }

    // =====================================================
    // Cache Helpers
    // =====================================================

    /**
     * Attempts to read a serialized SearchResponse from Redis.
     *
     * @param cacheKey the Redis key
     * @return the deserialized response, or null on cache miss or failure
     */
    private SearchModels.SearchResponse checkCache(String cacheKey) {
        try {
            String json = redisTemplate.opsForValue().get(cacheKey);
            if (json == null) {
                return null;
            }
            return objectMapper.readValue(json, SearchModels.SearchResponse.class);
        } catch (Exception e) {
            // Failsafe: if cache read fails, treat as a cache miss
            return null;
        }
    }

    /**
     * Saves a successful SearchResponse into Redis as JSON.
     *
     * @param cacheKey the Redis key
     * @param response the response to serialize and cache
     */
    private void saveCache(String cacheKey, SearchModels.SearchResponse response) {
        try {
            String json = objectMapper.writeValueAsString(response);
            redisTemplate.opsForValue().set(cacheKey, json, CACHE_TTL);
        } catch (Exception e) {
            // Failsafe: if cache write fails, just skip caching
        }
    }

    /**
     * Constructs the final Redis key using the prefix and query hash.
     */
    private String buildCacheKey(String hash) {
        return REDIS_CACHE_PREFIX + hash;
    }

    // =====================================================
    // Query Normalization
    // =====================================================

    /**
     * Normalizes the raw query by lowercasing, removing punctuation, 
     * removing stop words, and collapsing whitespace.
     */
    private String normalizeQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return "";
        }
        
        // Convert to lowercase
        String normalized = rawQuery.toLowerCase();
        
        // Remove punctuation using regex
        normalized = normalized.replaceAll("\\p{Punct}", "");
        
        // Remove common stop words
        normalized = removeStopWords(normalized);
        
        // Collapse repeated whitespace and trim
        normalized = normalized.replaceAll("\\s+", " ").trim();
        
        return normalized;
    }

    /**
     * Removes pre-defined stop words from the query string.
     */
    private String removeStopWords(String query) {
        String[] words = query.split("\\s+");
        StringBuilder sb = new StringBuilder();
        
        for (String word : words) {
            if (!STOP_WORDS.contains(word)) {
                if (!sb.isEmpty()) {
                    sb.append(" ");
                }
                sb.append(word);
            }
        }
        
        return sb.toString();
    }

    /**
     * Generates a lowercase SHA-256 hexadecimal string for caching.
     */
    private String generateSha256Hash(String normalizedQuery) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(normalizedQuery.getBytes(StandardCharsets.UTF_8));
            
            StringBuilder hexString = new StringBuilder();
            for (byte b : hashBytes) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
            
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm is not available", e);
        }
    }

    // =====================================================
    // Provider Search Providers (To be implemented)
    // =====================================================

    /**
     * Placeholder method for external provider delegation.
     */
    private SearchModels.SearchResponse performProviderSearch(String query) {
        // Left clean for later implementation
        return null;
    }
}
