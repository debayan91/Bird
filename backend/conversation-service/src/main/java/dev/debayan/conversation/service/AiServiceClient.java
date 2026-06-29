package dev.debayan.conversation.service;

import dev.debayan.conversation.service.SearchServiceClient.SearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Client for communicating with the AI Service using WebFlux WebClient.
 */
@Service
public class AiServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AiServiceClient.class);

    private final WebClient webClient;
    private final String aiServiceUrl;

    public AiServiceClient(
            WebClient.Builder builder,
            @Value("${services.ai.url:http://localhost:8081}") String aiServiceUrl) {
        
        HttpClient httpClient = HttpClient.create()
                .responseTimeout(Duration.ofSeconds(60));

        this.webClient = builder
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
        this.aiServiceUrl = aiServiceUrl;
    }

    public enum ModelType { AUTO, GROQ, GEMINI, COHERE }

    public record AiRequest(
            String userQuery,
            Map<String, Object> conversationState,
            List<SearchResult> searchResults,
            ModelType preferredModel
    ) {}

    /**
     * Proxies a stream request to the AI service.
     * Does not buffer the stream, but forwards it immediately as ServerSentEvents.
     */
    public Flux<ServerSentEvent<String>> streamChat(AiRequest payload, String jwtToken) {
        log.info("Proxying stream request to AI service");

        return webClient.post()
                .uri(aiServiceUrl + "/internal/v1/ai/stream")
                .header("Authorization", "Bearer " + jwtToken)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(payload)
                .retrieve()
                .bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() {})
                .doOnError(e -> log.error("Error while proxying stream from AI service: {}", e.getMessage()))
                .doFinally(signalType -> log.info("AI service stream disconnected. Signal: {}", signalType));
    }
}
