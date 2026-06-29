package dev.debayan.conversation.controller;

import dev.debayan.conversation.domain.Entities.Conversation;
import dev.debayan.conversation.service.ConversationService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Controller for Conversation CRUD operations.
 */
@RestController
@RequestMapping("/api/v1/conversations")
public class ConversationController {

    private final ConversationService conversationService;

    public ConversationController(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    // =====================================================
    // DTOs
    // =====================================================

    public record ConversationResponse(
            UUID id,
            String title,
            Instant createdAt,
            Instant updatedAt
    ) {}

    // =====================================================
    // Helper Methods
    // =====================================================

    private ConversationResponse mapToResponse(Conversation conversation) {
        return new ConversationResponse(
                conversation.getId(),
                conversation.getTitle(),
                conversation.getCreatedAt(),
                conversation.getUpdatedAt()
        );
    }

    private String extractUserId(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User must be authenticated");
        }
        return jwt.getSubject();
    }

    // =====================================================
    // Endpoints
    // =====================================================

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationResponse createConversation(@AuthenticationPrincipal Jwt jwt) {
        String userId = extractUserId(jwt);
        Conversation conversation = conversationService.createConversation(userId);
        return mapToResponse(conversation);
    }

    @GetMapping
    public List<ConversationResponse> listConversations(@AuthenticationPrincipal Jwt jwt) {
        String userId = extractUserId(jwt);
        List<Conversation> conversations = conversationService.listConversations(userId);
        
        return conversations.stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @GetMapping("/{id}")
    public ConversationResponse getConversation(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        String userId = extractUserId(jwt);
        
        return conversationService.getConversation(id, userId)
                .map(this::mapToResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConversation(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        String userId = extractUserId(jwt);
        boolean deleted = conversationService.deleteConversation(id, userId);
        
        if (!deleted) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
    }
}
