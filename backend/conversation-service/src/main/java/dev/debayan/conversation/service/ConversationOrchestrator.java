package dev.debayan.conversation.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.debayan.conversation.domain.Entities.Conversation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orchestrator coordinating Search, AI, and persistence services to fulfill a user prompt.
 */
@Service
public class ConversationOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(ConversationOrchestrator.class);

    private final ConversationService conversationService;
    private final SearchServiceClient searchServiceClient;
    private final AiServiceClient aiServiceClient;
    private final ObjectMapper objectMapper;

    public ConversationOrchestrator(
            ConversationService conversationService,
            SearchServiceClient searchServiceClient,
            AiServiceClient aiServiceClient,
            ObjectMapper objectMapper) {
        this.conversationService = conversationService;
        this.searchServiceClient = searchServiceClient;
        this.aiServiceClient = aiServiceClient;
        this.objectMapper = objectMapper;
    }

    /**
     * Executes the main flow of a user prompt.
     * Validates ownership, performs search, and proxies the AI response stream.
     */
    public Flux<ServerSentEvent<String>> handlePrompt(UUID conversationId, String userPrompt, String jwtToken, String userId) {
        log.info("Orchestrating prompt for conversation: {}", conversationId);

        // 1. & 2. Load conversation and verify ownership
        Conversation conversation = conversationService.getConversation(conversationId, userId)
                .orElseThrow(() -> {
                    log.warn("Conversation {} not found or not owned by user {}", conversationId, userId);
                    return new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
                });

        // 3. Load conversation state
        String rawState = conversation.getState().getState();
        Map<String, Object> stateMap = parseState(rawState);

        // 4. Call SearchServiceClient
        List<SearchServiceClient.SearchResult> searchResults = searchServiceClient.search(userPrompt, jwtToken);

        // 5. Assemble request payload for the AI Service
        AiServiceClient.AiRequest payload = new AiServiceClient.AiRequest(
                userPrompt,
                stateMap,
                searchResults,
                AiServiceClient.ModelType.AUTO
        );

        // 6. Invoke AiServiceClient and intercept events
        StatePersistenceManager stateManager = new StatePersistenceManager(conversationService, conversationId, userPrompt);

        return aiServiceClient.streamChat(payload, jwtToken)
                .handle((ServerSentEvent<String> event, reactor.core.publisher.SynchronousSink<ServerSentEvent<String>> sink) -> {
                    String eventType = event.event();

                    if ("answer".equals(eventType)) {
                        stateManager.appendAnswerChunk(event.data());
                        sink.next(event);
                    } else if ("memory".equals(eventType)) {
                        stateManager.captureMemory(event.data());
                    } else if ("sources".equals(eventType)) {
                        stateManager.captureSources(event.data());
                    } else if ("followups".equals(eventType)) {
                        stateManager.captureFollowups(event.data());
                    } else {
                        log.debug("Ignored unknown event type: {}", eventType);
                    }
                })
                .doFirst(() -> log.info("Chat started for conversation: {}", conversationId))
                .doOnCancel(() -> log.info("Chat cancelled for conversation: {}", conversationId))
                .doOnComplete(() -> {
                    log.info("Chat completed for conversation: {}", conversationId);
                    stateManager.persist();
                })
                .doOnError(e -> log.error("Upstream AI failure for conversation: {}. Reason: {}", conversationId, e.getMessage()));
    }

    private Map<String, Object> parseState(String rawState) {
        try {
            if (rawState == null || rawState.isBlank()) {
                return Map.of();
            }
            return objectMapper.readValue(rawState, new TypeReference<>() {});
        } catch (Exception e) {
            log.error("Failed to parse conversation state", e);
            return Map.of(); // Fallback to empty state
        }
    }
}
