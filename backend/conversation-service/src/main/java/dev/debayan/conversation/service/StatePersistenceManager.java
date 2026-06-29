package dev.debayan.conversation.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Accumulates the state of a streaming chat response and handles final persistence.
 * Instantiated per stream request.
 */
public class StatePersistenceManager {

    private static final Logger log = LoggerFactory.getLogger(StatePersistenceManager.class);

    private final ConversationService conversationService;
    private final UUID conversationId;
    private final String userPrompt;

    private final StringBuilder answerBuilder = new StringBuilder();
    private String memoryJson;
    private String sourcesJson;
    private String followupsJson;

    public StatePersistenceManager(ConversationService conversationService, UUID conversationId, String userPrompt) {
        this.conversationService = conversationService;
        this.conversationId = conversationId;
        this.userPrompt = userPrompt;
    }

    public void appendAnswerChunk(String chunk) {
        if (chunk != null) {
            answerBuilder.append(chunk);
        }
    }

    public void captureMemory(String memoryEventData) {
        this.memoryJson = memoryEventData;
    }

    public void captureSources(String sourcesEventData) {
        this.sourcesJson = sourcesEventData;
    }

    public void captureFollowups(String followupsEventData) {
        this.followupsJson = followupsEventData;
    }

    public boolean hasReceivedAllTerminalEvents() {
        return memoryJson != null && sourcesJson != null && followupsJson != null;
    }

    public void persist() {
        log.info("Persistence started for conversation {}", conversationId);
        try {
            conversationService.persistExchange(
                    conversationId,
                    userPrompt,
                    answerBuilder.toString(),
                    sourcesJson,
                    followupsJson,
                    memoryJson
            );
            log.info("Persistence finished for conversation {}", conversationId);
        } catch (Exception e) {
            log.error("Persistence failure for conversation {}: {}", conversationId, e.getMessage());
        }
    }
}
