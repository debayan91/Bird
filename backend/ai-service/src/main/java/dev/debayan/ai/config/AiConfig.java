package dev.debayan.ai.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration class that provides named ChatClient beans for the AI Service.
 * Uses constructor injection to receive auto-configured ChatModel beans for
 * Groq, Gemini, and Cohere, and exposes them as reusable ChatClients.
 */
@Configuration
public class AiConfig {

    private final ChatModel groqChatModel;
    private final ChatModel geminiChatModel;
    private final ChatModel cohereChatModel;

    public AiConfig(
            @Qualifier("groqChatModel") ChatModel groqChatModel,
            @Qualifier("geminiChatModel") ChatModel geminiChatModel,
            @Qualifier("cohereChatModel") ChatModel cohereChatModel) {
        this.groqChatModel = groqChatModel;
        this.geminiChatModel = geminiChatModel;
        this.cohereChatModel = cohereChatModel;
    }

    @Bean("groqChatClient")
    public ChatClient groqChatClient() {
        return ChatClient.builder(groqChatModel).build();
    }

    @Bean("geminiChatClient")
    public ChatClient geminiChatClient() {
        return ChatClient.builder(geminiChatModel).build();
    }

    @Bean("cohereChatClient")
    public ChatClient cohereChatClient() {
        return ChatClient.builder(cohereChatModel).build();
    }
}
