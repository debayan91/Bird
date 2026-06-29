package dev.debayan.conversation.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Consolidated JPA Entities for the Conversation Service.
 */
public class Entities {

    @Entity
    @Table(name = "conversations")
    public static class Conversation {
        @Id
        private UUID id;

        private String title;

        @Column(name = "user_id", nullable = false)
        private String userId;

        @Column(name = "created_at", nullable = false, updatable = false)
        private Instant createdAt;

        @Column(name = "updated_at", nullable = false)
        private Instant updatedAt;

        @OneToOne(mappedBy = "conversation", cascade = CascadeType.ALL, fetch = FetchType.LAZY, orphanRemoval = true)
        private ConversationState state;

        @OneToMany(mappedBy = "conversation", cascade = CascadeType.ALL, fetch = FetchType.LAZY, orphanRemoval = true)
        @OrderBy("createdAt ASC")
        private List<Message> messages = new ArrayList<>();

        public Conversation() {}

        @PrePersist
        protected void onCreate() {
            if (this.id == null) {
                this.id = UUID.randomUUID();
            }
            this.createdAt = Instant.now();
            this.updatedAt = this.createdAt;
        }

        @PreUpdate
        protected void onUpdate() {
            this.updatedAt = Instant.now();
        }

        public UUID getId() { return id; }
        public void setId(UUID id) { this.id = id; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getUserId() { return userId; }
        public void setUserId(String userId) { this.userId = userId; }
        public Instant getCreatedAt() { return createdAt; }
        public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
        public Instant getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
        public ConversationState getState() { return state; }
        public void setState(ConversationState state) { this.state = state; }
        public List<Message> getMessages() { return messages; }
        public void setMessages(List<Message> messages) { this.messages = messages; }
    }

    @Entity
    @Table(name = "conversation_states")
    public static class ConversationState {
        @Id
        private UUID id;

        @OneToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "conversation_id", nullable = false)
        private Conversation conversation;

        @JdbcTypeCode(SqlTypes.JSON)
        private String state;

        @Version
        private Integer version;

        @Column(name = "created_at", nullable = false, updatable = false)
        private Instant createdAt;

        @Column(name = "updated_at", nullable = false)
        private Instant updatedAt;

        public ConversationState() {}

        @PrePersist
        protected void onCreate() {
            if (this.id == null) {
                this.id = UUID.randomUUID();
            }
            this.createdAt = Instant.now();
            this.updatedAt = this.createdAt;
        }

        @PreUpdate
        protected void onUpdate() {
            this.updatedAt = Instant.now();
        }

        public UUID getId() { return id; }
        public void setId(UUID id) { this.id = id; }
        public Conversation getConversation() { return conversation; }
        public void setConversation(Conversation conversation) { this.conversation = conversation; }
        public String getState() { return state; }
        public void setState(String state) { this.state = state; }
        public Integer getVersion() { return version; }
        public void setVersion(Integer version) { this.version = version; }
        public Instant getCreatedAt() { return createdAt; }
        public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
        public Instant getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    }

    @Entity
    @Table(name = "messages")
    public static class Message {
        @Id
        private UUID id;

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "conversation_id", nullable = false)
        private Conversation conversation;

        @Column(nullable = false)
        private String role;

        @Column(nullable = false, columnDefinition = "TEXT")
        private String content;

        @JdbcTypeCode(SqlTypes.JSON)
        private String sources;

        @JdbcTypeCode(SqlTypes.JSON)
        private String followups;

        @Column(name = "created_at", nullable = false, updatable = false)
        private Instant createdAt;

        public Message() {}

        @PrePersist
        protected void onCreate() {
            if (this.id == null) {
                this.id = UUID.randomUUID();
            }
            this.createdAt = Instant.now();
        }

        public UUID getId() { return id; }
        public void setId(UUID id) { this.id = id; }
        public Conversation getConversation() { return conversation; }
        public void setConversation(Conversation conversation) { this.conversation = conversation; }
        public String getRole() { return role; }
        public void setRole(String role) { this.role = role; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public String getSources() { return sources; }
        public void setSources(String sources) { this.sources = sources; }
        public String getFollowups() { return followups; }
        public void setFollowups(String followups) { this.followups = followups; }
        public Instant getCreatedAt() { return createdAt; }
        public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    }
}
