package dev.debayan.conversation.repository;

import dev.debayan.conversation.domain.Entities.Conversation;
import dev.debayan.conversation.domain.Entities.ConversationState;
import dev.debayan.conversation.domain.Entities.Message;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Consolidated Spring Data JPA repositories.
 */
public class Repositories {

    @Repository
    public interface ConversationRepository extends JpaRepository<Conversation, UUID> {
        List<Conversation> findAllByUserIdOrderByCreatedAtDesc(String userId);
        Optional<Conversation> findByIdAndUserId(UUID id, String userId);
    }

    @Repository
    public interface ConversationStateRepository extends JpaRepository<ConversationState, UUID> {
    }

    @Repository
    public interface MessageRepository extends JpaRepository<Message, UUID> {
    }
}
