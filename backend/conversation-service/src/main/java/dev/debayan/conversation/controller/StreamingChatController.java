package dev.debayan.conversation.controller;

import dev.debayan.conversation.service.ConversationOrchestrator;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.util.UUID;

/**
 * Controller for handling the streaming WebFlux chat endpoint.
 */
@RestController
@RequestMapping("/api/v1/conversations")
public class StreamingChatController {

    private final ConversationOrchestrator conversationOrchestrator;

    public StreamingChatController(ConversationOrchestrator conversationOrchestrator) {
        this.conversationOrchestrator = conversationOrchestrator;
    }

    // =====================================================
    // DTOs
    // =====================================================

    public record ChatRequest(String prompt) {}

    // =====================================================
    // Endpoints
    // =====================================================

    /**
     * Accepts a user prompt and returns a transparent Server-Sent Events stream from the AI service.
     */
    @PostMapping(value = "/{conversationId}/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(
            @PathVariable UUID conversationId,
            @RequestBody ChatRequest request,
            @AuthenticationPrincipal Jwt jwt) {
            
        if (jwt == null || jwt.getSubject() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User must be authenticated");
        }
        
        if (request == null || request.prompt() == null || request.prompt().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Prompt must not be empty");
        }

        String userId = jwt.getSubject();
        String jwtToken = jwt.getTokenValue();

        return conversationOrchestrator.handlePrompt(conversationId, request.prompt(), jwtToken, userId);
    }
}
