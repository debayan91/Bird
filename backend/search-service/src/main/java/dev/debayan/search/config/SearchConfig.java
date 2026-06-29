package dev.debayan.search.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;

/**
 * Main configuration class for the Search Service.
 * Centralizes all external dependency configurations.
 */
@Configuration
public class SearchConfig {

    // =====================================================
    // HTTP Client
    // =====================================================

    /**
     * Creates a reusable RestClient for communicating with external search providers.
     * We explicitly set 3-second timeouts to prevent the application from hanging
     * if external APIs are unresponsive.
     */
    @Bean
    public RestClient restClient(RestClient.Builder builder) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); // 3 seconds connection timeout
        factory.setReadTimeout(3000);    // 3 seconds read timeout
        
        return builder
                .requestFactory(factory)
                .build();
    }

    // =====================================================
    // Jackson Configuration
    // =====================================================

    /**
     * Creates a singleton ObjectMapper tuned for production.
     * It automatically registers Java 8 time modules and disables features
     * that commonly cause exceptions when external API structures change.
     */
    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    // =====================================================
    // Redis Configuration
    // =====================================================

    /**
     * Configures a RedisTemplate explicitly for String keys and String values.
     * We use StringRedisSerializer instead of standard JDK serialization because
     * we are storing pure JSON strings in Redis, making it easier to read manually.
     */
    @Bean
    public RedisTemplate<String, String> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, String> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        
        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        template.setKeySerializer(stringSerializer);
        template.setValueSerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setHashValueSerializer(stringSerializer);
        
        return template;
    }

    // =====================================================
    // Resilience4j Configuration
    // =====================================================

    /**
     * Configures the Circuit Breaker instance used by the Search Service.
     * It opens after a 50% failure rate over 10 calls, waiting 30 seconds before trying again.
     */
    @Bean
    public CircuitBreaker searchCircuitBreaker(CircuitBreakerRegistry registry) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .failureRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .minimumNumberOfCalls(10)
                .build();
                
        return registry.circuitBreaker("searchService", config);
    }

    /**
     * Configures the Retry instance used by the Search Service.
     * It attempts a call up to 3 times with exponential backoff,
     * but only retries on transient exceptions like network failures or timeouts.
     */
    @Bean
    public Retry searchRetry(RetryRegistry registry) {
        RetryConfig config = RetryConfig.custom()
                .maxAttempts(3)
                .intervalFunction(IntervalFunction.ofExponentialBackoff())
                .retryExceptions(IOException.class, TimeoutException.class, RestClientException.class)
                .build();
                
        return registry.retry("searchService", config);
    }
}
