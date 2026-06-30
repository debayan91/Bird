package dev.debayan.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Monolithic Configuration class for API Gateway.
 * Consolidates Security, CORS, and (later) Rate Limiting configs.
 */
@Configuration
@EnableWebFluxSecurity
public class GatewayConfig {

    @Value("${app.cors.allowed-origins:http://localhost:3000,http://localhost:5173}")
    private String allowedOrigins;
    
    @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri:#{null}}")
    private String jwkSetUri;

    @jakarta.annotation.PostConstruct
    public void validateConfig() {
        org.springframework.util.Assert.hasText(jwkSetUri, "CRITICAL STARTUP FAILURE: spring.security.oauth2.resourceserver.jwt.jwk-set-uri must be configured securely.");
    }

    /**
     * Security Configuration.
     * Configures JWT validation and route-level authorization.
     */
    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable) // Disable CSRF for API endpoints
                // We disable the specific Spring Security CORS handling here because we 
                // handle it globally in the gateway using CorsWebFilter below
                .cors(ServerHttpSecurity.CorsSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers("/api/v1/auth/**").permitAll()
                        .pathMatchers("/actuator/**").permitAll()
                        // TODO: Add role-based or scope-based authorization here in the future if needed
                        .anyExchange().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(org.springframework.security.config.Customizer.withDefaults())
                        .authenticationEntryPoint((exchange, e) -> 
                                writeJsonError(exchange.getResponse(), HttpStatus.UNAUTHORIZED, "Unauthorized", "Authentication failed"))
                        .accessDeniedHandler((exchange, e) -> 
                                writeJsonError(exchange.getResponse(), HttpStatus.FORBIDDEN, "Forbidden", "Access denied"))
                )
                .build();
    }

    /**
     * Global CORS Configuration for the Gateway.
     * Exposes required headers for downstream microservices, specifically for SSE.
     */
    @Bean
    public CorsWebFilter corsWebFilter() {
        CorsConfiguration corsConfig = new CorsConfiguration();
        
        List<String> origins = Arrays.asList(allowedOrigins.split(","));
        corsConfig.setAllowedOrigins(origins);
        
        corsConfig.setMaxAge(3600L);
        corsConfig.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        corsConfig.setAllowedHeaders(Arrays.asList("Authorization", "Content-Type", "Accept"));
        // Exposing headers that downstream clients might need for things like SSE
        corsConfig.setExposedHeaders(Arrays.asList("Authorization", "Content-Type"));
        corsConfig.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", corsConfig);

        return new CorsWebFilter(source);
    }

    /**
     * A lightweight GlobalFilter that extracts verified JWT claims and forwards them
     * as HTTP headers to downstream services. This guarantees downstream services
     * receive validated user context. Critically, it strips incoming X-User-* headers
     * to prevent external spoofing.
     */
    @Bean
    public GlobalFilter headerSanitizationAndPropagationFilter() {
        return (exchange, chain) -> {
            // Unconditionally remove potentially spoofed headers from ALL incoming requests
            org.springframework.http.server.reactive.ServerHttpRequest.Builder requestBuilder = exchange.getRequest().mutate();
            requestBuilder.headers(headers -> {
                headers.remove("X-User-Id");
                headers.remove("X-User-Email");
                headers.remove("X-User-Roles");
            });

            return exchange.getPrincipal()
                    .filter(principal -> principal instanceof JwtAuthenticationToken)
                    .cast(JwtAuthenticationToken.class)
                    .map(JwtAuthenticationToken::getToken)
                    .flatMap(jwt -> {
                        String userId = jwt.getSubject();
                        if (userId != null) {
                            requestBuilder.header("X-User-Id", userId);
                        }
                        
                        String email = jwt.getClaimAsString("email");
                        if (email != null) {
                            requestBuilder.header("X-User-Email", email);
                        }
                        
                        // Future proofing: extract roles if present
                        Object roles = jwt.getClaim("roles");
                        if (roles != null) {
                            requestBuilder.header("X-User-Roles", roles.toString());
                        }
                        
                        return chain.filter(exchange.mutate().request(requestBuilder.build()).build());
                    })
                    .switchIfEmpty(Mono.defer(() -> chain.filter(exchange.mutate().request(requestBuilder.build()).build())));
        };
    }

    /**
     * Resolves the rate limit key based on the authenticated user's ID (sub) extracted from the JWT.
     * Falls back to the client's IP address for unauthenticated requests on public endpoints.
     */
    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .filter(principal -> principal instanceof JwtAuthenticationToken)
                .cast(JwtAuthenticationToken.class)
                .map(token -> token.getToken().getSubject())
                .switchIfEmpty(Mono.justOrEmpty(exchange.getRequest().getRemoteAddress())
                        .map(addr -> addr.getAddress().getHostAddress()))
                .defaultIfEmpty("anonymous");
    }

    /**
     * Decorates the response to return a clean, formatted JSON payload when a
     * rate limit is exceeded (HTTP 429 Too Many Requests), overriding the empty body.
     */
    @Bean
    public GlobalFilter rateLimitResponseFilter() {
        return (exchange, chain) -> {
            ServerHttpResponse originalResponse = exchange.getResponse();
            ServerHttpResponseDecorator decoratedResponse = new ServerHttpResponseDecorator(originalResponse) {
                @Override
                public Mono<Void> setComplete() {
                    if (getStatusCode() == HttpStatus.TOO_MANY_REQUESTS) {
                        return writeJsonError(this, HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", "Rate limit exceeded. Please try again later.");
                    }
                    return super.setComplete();
                }
            };
            return chain.filter(exchange.mutate().response(decoratedResponse).build());
        };
    }

    /**
     * Helper to write consistent JSON error responses directly to the ServerHttpResponse.
     */
    private Mono<Void> writeJsonError(ServerHttpResponse response, HttpStatus status, String error, String message) {
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String json = String.format("{\"error\":\"%s\",\"message\":\"%s\"}", error, message);
        DataBuffer buffer = response.bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    // ==================================================================================================
    // TODO: Future Production Features Pipeline
    // ==================================================================================================
    // 1. Tier-specific Rate Limits (e.g. Free, Pro, Enterprise) based on X-User-Roles.
    // 2. Kafka Cache Invalidation (Listen for configuration updates / blocklists broadcasted via Kafka).
    // 3. Distributed Tracing (Integrate Micrometer / OpenTelemetry for end-to-end request tracing).
    // 4. Metrics (Expose custom prometheus metrics for rate limit rejections and token validation latencies).
}
