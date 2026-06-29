package dev.debayan.conversation.service;

import dev.debayan.conversation.domain.Entities.Conversation;
import dev.debayan.conversation.domain.Entities.ConversationState;
import dev.debayan.conversation.repository.Repositories.ConversationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Service for managing the persistence lifecycle of Conversations.
 */
@Service
@Transactional
public class ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

    private final ConversationRepository conversationRepository;

    public ConversationService(ConversationRepository conversationRepository) {
        this.conversationRepository = conversationRepository;
    }

    /**
     * Creates a new conversation and automatically initializes an empty state.
     */
    public Conversation createConversation(String userId) {
        log.info("Creating new conversation for user: {}", userId);
        
        Conversation conversation = new Conversation();
        conversation.setUserId(userId);
        conversation.setTitle("New Conversation");
        
        ConversationState state = new ConversationState();
        state.setConversation(conversation);
        state.setState("{}"); // Empty initialized state
        
        conversation.setState(state);
        
        return conversationRepository.save(conversation);
    }

    /**
     * Lists all conversations for a user, newest first.
     */
    @Transactional(readOnly = true)
    public List<Conversation> listConversations(String userId) {
        log.info("Listing conversations for user: {}", userId);
        return conversationRepository.findAllByUserIdOrderByCreatedAtDesc(userId);
    }

    /**
     * Gets a specific conversation by ID, ensuring ownership.
     */
    @Transactional(readOnly = true)
    public Optional<Conversation> getConversation(UUID id, String userId) {
        log.info("Fetching conversation {} for user {}", id, userId);
        return conversationRepository.findByIdAndUserId(id, userId);
    }

    /**
     * Deletes a conversation by ID, ensuring ownership.
     * Cascade delete automatically handles messages and state.
     */
    public boolean deleteConversation(UUID id, String userId) {
        log.info("Attempting to delete conversation {} for user {}", id, userId);
        Optional<Conversation> optionalConversation = conversationRepository.findByIdAndUserId(id, userId);
        
        if (optionalConversation.isPresent()) {
            conversationRepository.delete(optionalConversation.get());
            log.info("Successfully deleted conversation {}", id);
            return true;
        } else {
            log.warn("Failed to delete conversation {} - not found or not owned by user {}", id, userId);
            return false;
        }
    }
}
