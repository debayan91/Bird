package dev.debayan.search.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.debayan.search.dto.SearchModels;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Core business logic service for search operations.
 * Handles query normalization, Redis caching, and delegating to external providers.
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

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
            log.info("Cache hit for query hash: {}", hash);
            return cachedResponse;
        }
        
        log.info("Cache miss for query hash: {}. Initiating external provider search.", hash);
        
        // 6. Otherwise, delegate to the primary provider with programmatic resilience
        java.util.function.Supplier<SearchModels.SearchResponse> tavilySupplier = () -> searchWithTavily(normalizedQuery);
        java.util.function.Supplier<SearchModels.SearchResponse> protectedSupplier = CircuitBreaker.decorateSupplier(circuitBreaker, tavilySupplier);
        java.util.function.Supplier<SearchModels.SearchResponse> retryingSupplier = Retry.decorateSupplier(retry, protectedSupplier);
        
        SearchModels.SearchResponse response;
        try {
            response = retryingSupplier.get();
        } catch (Exception e) {
            response = fallbackToBrave(normalizedQuery, e);
        }
        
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
     * Returns null on cache miss or deserialization failure to avoid blocking the request.
     */
    private SearchModels.SearchResponse checkCache(String cacheKey) {
        String json = readFromRedisSafe(cacheKey);
        if (json == null) {
            return null;
        }
        
        try {
            return objectMapper.readValue(json, SearchModels.SearchResponse.class);
        } catch (Exception e) {
            log.warn("Cache deserialization failed for key {}. Reason: {}", cacheKey, e.getMessage());
            return null;
        }
    }

    /**
     * Saves a successful SearchResponse into Redis as JSON.
     */
    private void saveCache(String cacheKey, SearchModels.SearchResponse response) {
        try {
            String json = objectMapper.writeValueAsString(response);
            writeToRedisSafe(cacheKey, json);
        } catch (Exception e) {
            log.warn("Cache serialization failed for key {}. Reason: {}", cacheKey, e.getMessage());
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
        
        String normalized = rawQuery.toLowerCase();
        normalized = normalized.replaceAll("\\p{Punct}", "");
        normalized = removeStopWords(normalized);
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
            log.error("Unexpected exception: SHA-256 algorithm not found", e);
            throw new IllegalStateException("SHA-256 algorithm is not available", e);
        }
    }

    // =====================================================
    // Tavily Search
    // =====================================================

    /**
     * Acts as the entry point for Tavily searching.
     * Calls the HTTP client and maps the provider-specific response into the internal SearchResponse format.
     */
    private SearchModels.SearchResponse searchWithTavily(String query) {
        SearchModels.TavilySearchResponse tavilyResponse = executeTavilyRequest(query);
        SearchModels.SearchResponse mappedResponse = mapTavilyResponse(tavilyResponse);
        log.info("Successful Tavily search completed for query");
        return mappedResponse;
    }

    /**
     * Executes the HTTP request to the Tavily API using the RestClient.
     * Deserializes the JSON response directly into TavilySearchResponse.
     */
    private SearchModels.TavilySearchResponse executeTavilyRequest(String query) {
        return restClient.post()
                .uri(TAVILY_API_URL)
                .headers(buildTavilyHeaders())
                .body(Map.of("query", query))
                .retrieve()
                .body(SearchModels.TavilySearchResponse.class);
    }

    /**
     * Converts a Tavily API response into our internal standardized SearchResponse.
     * Ignores all provider-specific fields.
     */
    private SearchModels.SearchResponse mapTavilyResponse(SearchModels.TavilySearchResponse tavilyResponse) {
        if (tavilyResponse == null || tavilyResponse.results() == null) {
            return new SearchModels.SearchResponse(Collections.emptyList());
        }

        List<SearchModels.SearchResult> mappedResults = new ArrayList<>();
        for (SearchModels.TavilySearchResult result : tavilyResponse.results()) {
            mappedResults.add(new SearchModels.SearchResult(
                    result.title(),
                    result.url(),
                    result.content()
            ));
        }

        return new SearchModels.SearchResponse(mappedResults);
    }

    /**
     * Constructs the HTTP headers required by the Tavily API.
     * Keeps all provider-specific HTTP configuration isolated.
     */
    private Consumer<HttpHeaders> buildTavilyHeaders() {
        return headers -> {
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(tavilyApiKey);
        };
    }

    // =====================================================
    // Brave Search
    // =====================================================

    /**
     * Entry point for Brave searching.
     * Maps the provider response into the internal SearchResponse.
     */
    private SearchModels.SearchResponse searchWithBrave(String query) {
        SearchModels.BraveSearchResponse braveResponse = executeBraveRequest(query);
        SearchModels.SearchResponse mappedResponse = mapBraveResponse(braveResponse);
        log.info("Successful Brave Search fallback completed for query");
        return mappedResponse;
    }

    /**
     * Builds the HTTP request and executes it using RestClient.
     * Authenticates using the configured Brave API key.
     */
    private SearchModels.BraveSearchResponse executeBraveRequest(String query) {
        return restClient.get()
                .uri(BRAVE_API_URL + "?q={query}", query)
                .headers(buildBraveHeaders())
                .retrieve()
                .body(SearchModels.BraveSearchResponse.class);
    }

    /**
     * Converts the Brave response into the internal SearchResponse.
     * Each result becomes a SearchResult ignoring provider-specific fields.
     */
    private SearchModels.SearchResponse mapBraveResponse(SearchModels.BraveSearchResponse braveResponse) {
        if (braveResponse == null || braveResponse.web() == null || braveResponse.web().results() == null) {
            return new SearchModels.SearchResponse(Collections.emptyList());
        }

        List<SearchModels.SearchResult> mappedResults = new ArrayList<>();
        for (SearchModels.BraveSearchResult result : braveResponse.web().results()) {
            mappedResults.add(new SearchModels.SearchResult(
                    result.title(),
                    result.url(),
                    result.description()
            ));
        }

        return new SearchModels.SearchResponse(mappedResults);
    }

    /**
     * Returns the HTTP headers required by Brave Search.
     */
    private Consumer<HttpHeaders> buildBraveHeaders() {
        return headers -> {
            headers.set("Accept", "application/json");
            headers.set("X-Subscription-Token", braveApiKey);
        };
    }

    // =====================================================
    // Resilience and Fallback
    // =====================================================

    /**
     * Fallback method invoked by Resilience4j whenever Tavily fails.
     * Logs the failure reason and delegates immediately to Brave Search.
     *
     * @param query the search query that failed
     * @param t the exception thrown by the failing provider
     * @return the SearchResponse from Brave
     * @throws RuntimeException if both providers fail
     */
    private SearchModels.SearchResponse fallbackToBrave(String query, Throwable t) {
        log.warn("Tavily search failed. Falling back to Brave Search. Reason: {}", t.getMessage());
        try {
            return searchWithBrave(query);
        } catch (Exception e) {
            log.error("Both providers failed. Brave search also threw an exception. Reason: {}", e.getMessage(), e);
            throw new RuntimeException("No search provider is currently available.");
        }
    }
    
    // =====================================================
    // Utility Helpers
    // =====================================================

    /**
     * Safely reads a JSON string from Redis.
     * Returns null instead of throwing an exception to protect the search pipeline.
     */
    private String readFromRedisSafe(String cacheKey) {
        try {
            return redisTemplate.opsForValue().get(cacheKey);
        } catch (Exception e) {
            log.warn("Failed to safely read from Redis for key {}. Reason: {}", cacheKey, e.getMessage());
            return null;
        }
    }

    /**
     * Safely writes a JSON string to Redis.
     * Swallows exceptions so cache failures do not break successful searches.
     */
    private void writeToRedisSafe(String cacheKey, String json) {
        try {
            redisTemplate.opsForValue().set(cacheKey, json, CACHE_TTL);
        } catch (Exception e) {
            log.warn("Failed to safely write to Redis for key {}. Reason: {}", cacheKey, e.getMessage());
        }
    }
}
