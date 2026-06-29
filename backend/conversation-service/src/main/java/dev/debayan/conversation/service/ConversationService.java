package dev.debayan.conversation.service;

import dev.debayan.conversation.domain.Entities.Conversation;
import dev.debayan.conversation.domain.Entities.ConversationState;
import dev.debayan.conversation.repository.Repositories.ConversationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.time.Instant;

import dev.debayan.conversation.domain.Entities.Message;
import dev.debayan.conversation.repository.Repositories.MessageRepository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

/**
 * Service for managing the persistence lifecycle of Conversations.
 */
@Service
@Transactional
public class ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final ObjectMapper objectMapper;

    public ConversationService(ConversationRepository conversationRepository, 
                               MessageRepository messageRepository,
                               ObjectMapper objectMapper) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.objectMapper = objectMapper;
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

    public record MemoryDiff(List<String> addFacts, List<String> removeFacts) {}

    /**
     * Persists a successful chat exchange (user prompt and AI response) into the database.
     * Also updates the conversation's timestamp and applies any memory diff updates.
     */
    public void persistExchange(UUID conversationId, String userPrompt, String assistantResponse, String sourcesJson, String followupsJson, String memoryDiffJson) {
        log.info("State loaded for conversation {}", conversationId);
        
        Conversation conversation = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new IllegalStateException("Conversation not found for persistence: " + conversationId));
        
        // Apply memory diff to conversation state if provided
        if (memoryDiffJson != null && !memoryDiffJson.isBlank()) {
            try {
                MemoryDiff diff = objectMapper.readValue(memoryDiffJson, MemoryDiff.class);
                if ((diff.addFacts() != null && !diff.addFacts().isEmpty()) || (diff.removeFacts() != null && !diff.removeFacts().isEmpty())) {
                    log.info("Memory merge started for conversation {}", conversationId);
                    
                    ConversationState stateEntity = conversation.getState();
                    String currentStateRaw = stateEntity.getState();
                    if (currentStateRaw == null || currentStateRaw.isBlank()) {
                        currentStateRaw = "{}";
                    }
                    
                    JsonNode stateNode = objectMapper.readTree(currentStateRaw);
                    ObjectNode stateObj = stateNode.isObject() ? (ObjectNode) stateNode : objectMapper.createObjectNode();
                    
                    Set<String> currentFacts = new LinkedHashSet<>();
                    if (stateObj.has("facts") && stateObj.get("facts").isArray()) {
                        stateObj.get("facts").forEach(node -> currentFacts.add(node.asText()));
                    }
                    
                    if (diff.removeFacts() != null) {
                        currentFacts.removeAll(diff.removeFacts());
                    }
                    if (diff.addFacts() != null) {
                        currentFacts.addAll(diff.addFacts());
                    }
                    
                    ArrayNode newFactsNode = objectMapper.createArrayNode();
                    currentFacts.forEach(newFactsNode::add);
                    stateObj.set("facts", newFactsNode);
                    
                    stateEntity.setState(objectMapper.writeValueAsString(stateObj));
                    
                    log.info("Memory merge completed for conversation {}", conversationId);
                }
            } catch (Exception e) {
                log.warn("Malformed memory JSON or merge failure, state will remain unchanged. Error: {}", e.getMessage());
            }
        }
        
        try {
            // Touch conversation to update timestamp
            conversation.setUpdatedAt(Instant.now());
            conversationRepository.saveAndFlush(conversation);
            
            Message userMessage = new Message();
            userMessage.setConversation(conversation);
            userMessage.setRole("user");
            userMessage.setContent(userPrompt);
            messageRepository.save(userMessage);
            
            Message aiMessage = new Message();
            aiMessage.setConversation(conversation);
            aiMessage.setRole("assistant");
            aiMessage.setContent(assistantResponse);
            aiMessage.setSources(sourcesJson);
            aiMessage.setFollowups(followupsJson);
            messageRepository.save(aiMessage);
            
            messageRepository.flush(); // Ensure transaction catches DB errors before returning
            log.info("Persistence committed for conversation {}", conversationId);
        } catch (ObjectOptimisticLockingFailureException e) {
            log.warn("Optimistic locking failure for conversation {}", conversationId);
            log.info("Persistence rolled back for conversation {}", conversationId);
            throw e;
        } catch (Exception e) {
            log.info("Persistence rolled back for conversation {}", conversationId);
            throw e;
        }
    }
}
