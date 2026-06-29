package dev.debayan.ai.dto;

import java.util.List;

/**
 * Represents everything the AI should know from previous conversation.
 */
public record ConversationState(
        List<String> facts,
        List<String> topics
) {}
