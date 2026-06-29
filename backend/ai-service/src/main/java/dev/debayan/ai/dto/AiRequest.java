package dev.debayan.ai.dto;

import java.util.List;

/**
 * Represents the payload received from the Conversation Service.
 */
public record AiRequest(
        String userQuery,
        ConversationState conversationState,
        List<SearchResult> searchResults,
        ModelType preferredModel
) {}
