package dev.debayan.ai.service;

import dev.debayan.ai.dto.AiRequest;
import dev.debayan.ai.dto.ModelType;
import dev.debayan.ai.dto.SearchResult;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.debayan.ai.dto.FollowUpResponse;
import dev.debayan.ai.dto.MemoryDiff;
import reactor.core.publisher.Mono;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Core AI Service responsible for orchestrating LLM interactions.
 * Handles model routing, validation, and stream processing.
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);

    // =====================================================
    // Fields
    // =====================================================

    private final ChatClient groqChatClient;
    private final ChatClient geminiChatClient;
    private final ChatClient cohereChatClient;
    private final ObjectMapper objectMapper;
    private final String systemPromptTemplate;
    private final String memoryPromptTemplate;

    public AiService(
            @Qualifier("groqChatClient") ChatClient groqChatClient,
            @Qualifier("geminiChatClient") ChatClient geminiChatClient,
            @Qualifier("cohereChatClient") ChatClient cohereChatClient,
            ResourceLoader resourceLoader,
            ObjectMapper objectMapper) {
        this.groqChatClient = groqChatClient;
        this.geminiChatClient = geminiChatClient;
        this.cohereChatClient = cohereChatClient;
        this.objectMapper = objectMapper;
        this.systemPromptTemplate = loadPromptTemplate(resourceLoader, "classpath:prompts/system.st");
        this.memoryPromptTemplate = loadPromptTemplate(resourceLoader, "classpath:prompts/memory.st");
    }

    // =====================================================
    // Public API
    // =====================================================

    /**
     * Processes an AI request and streams back the response as Server-Sent Events.
     *
     * @param request the AI request containing the user's query and context
     * @return a Flux emitting SSEs representing the incremental AI response
     */
    public Flux<ServerSentEvent<String>> stream(AiRequest request) {
        return Flux.defer(() -> {
            validateRequest(request);

            ChatClient selectedClient = chooseModel(request);
            String systemPrompt = buildSystemPrompt(request);
            String userPrompt = request.userQuery();

            return streamAnswer(selectedClient, systemPrompt, userPrompt)
                    .publish(sharedAnswerStream -> {
                        Flux<ServerSentEvent<String>> answerEvents = sharedAnswerStream.map(this::answerEvent);

                        Mono<ServerSentEvent<String>> memoryEventMono = generateMemory(selectedClient, request)
                                .map(this::memoryEvent);

                        Mono<ServerSentEvent<String>> followUpEventMono = sharedAnswerStream.collectList()
                                .map(list -> String.join("", list))
                                .flatMap(finalAnswer -> generateFollowUps(selectedClient, finalAnswer))
                                .map(this::followUpsEvent);

                        return Flux.mergeSequential(
                                answerEvents,
                                memoryEventMono,
                                followUpEventMono,
                                Mono.just(doneEvent())
                        );
                    });
        }).onErrorResume(e -> Flux.just(errorEvent(e)));
    }

    // =====================================================
    // Model Routing
    // =====================================================

    /**
     * Selects the appropriate ChatClient based on the user's model preference.
     * Defaults to Groq for AUTO or null preferences.
     *
     * @param request the validated AI request
     * @return the selected ChatClient
     */
    private ChatClient chooseModel(AiRequest request) {
        ModelType preferredModel = request.preferredModel();
        if (preferredModel == null) {
            return groqChatClient;
        }

        return switch (preferredModel) {
            case GROQ -> groqChatClient;
            case GEMINI -> geminiChatClient;
            case COHERE -> cohereChatClient;
            case AUTO -> groqChatClient;
        };
    }

    // =====================================================
    // Validation
    // =====================================================

    /**
     * Validates the fields of the provided AiRequest.
     *
     * @param request the request to validate
     * @throws IllegalArgumentException if required fields are missing or invalid
     */
    private void validateRequest(AiRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("AiRequest cannot be null");
        }
        if (request.userQuery() == null) {
            throw new IllegalArgumentException("userQuery cannot be null");
        }
        if (request.userQuery().isBlank()) {
            throw new IllegalArgumentException("userQuery cannot be blank");
        }
    }

    // =====================================================
    // Prompt Building
    // =====================================================

    /**
     * Builds the system prompt by populating the template with request data.
     */
    private String buildSystemPrompt(AiRequest request) {
        return replaceContextPlaceholders(systemPromptTemplate, request);
    }

    private String replaceContextPlaceholders(String template, AiRequest request) {
        String facts = "None";
        String topics = "None";
        if (request.conversationState() != null) {
            facts = formatFacts(request.conversationState().facts());
            topics = formatTopics(request.conversationState().topics());
        }

        String searchResults = formatSearchResults(request.searchResults());
        String userQuery = request.userQuery();

        return template
                .replace("{{USER_QUERY}}", "See user message.")
                .replace("{{FACTS}}", facts)
                .replace("{{TOPICS}}", topics)
                .replace("{{SEARCH_RESULTS}}", searchResults);
    }

    /**
     * Reads a prompt template from the given classpath resource.
     */
    private static String loadPromptTemplate(ResourceLoader resourceLoader, String path) {
        try {
            Resource resource = resourceLoader.getResource(path);
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not load prompt template at " + path, e);
        }
    }

    private String formatFacts(List<String> facts) {
        if (facts == null || facts.isEmpty()) {
            return "None";
        }
        return String.join("\n", facts);
    }

    private String formatTopics(List<String> topics) {
        if (topics == null || topics.isEmpty()) {
            return "None";
        }
        return String.join("\n", topics);
    }

    private String formatSearchResults(List<SearchResult> results) {
        if (results == null || results.isEmpty()) {
            return "None";
        }

        StringBuilder sb = new StringBuilder();
        for (SearchResult result : results) {
            sb.append("Title:\n").append(result.title()).append("\n\n");
            sb.append("URL:\n").append(result.url()).append("\n\n");
            sb.append("Content:\n").append(result.content()).append("\n\n");
        }
        return sb.toString();
    }
    // =====================================================
    // LLM Streaming
    // =====================================================

    /**
     * Streams the answer from the chosen ChatClient based on the provided prompt.
     * Applies a 10-second timeout and ignores empty chunks.
     */
    private Flux<String> streamAnswer(ChatClient chatClient, String systemPrompt, String userPrompt) {
        return chatClient.prompt()
                .system(systemPrompt)
                .user(userPrompt)
                .stream()
                .content()
                .filter(chunk -> chunk != null && !chunk.isEmpty())
                .timeout(Duration.ofSeconds(10));
    }

    // =====================================================
    // Structured Output
    // =====================================================

    private Mono<MemoryDiff> generateMemory(ChatClient chatClient, AiRequest request) {
        String systemPrompt = replaceContextPlaceholders(memoryPromptTemplate, request)
                + "\n\nReturn ONLY valid JSON matching this exact schema: {\"addFacts\": [\"...\"], \"removeFacts\": [\"...\"]}";

        return generateStructuredOutput(chatClient, systemPrompt, request.userQuery(), MemoryDiff.class);
    }

    private Mono<FollowUpResponse> generateFollowUps(ChatClient chatClient, String answer) {
        String systemPrompt = "Generate exactly three concise follow-up questions for this answer.\n\nReturn ONLY valid JSON in this exact format:\n{\n\"followUps\": [\n\"...\",\n\"...\",\n\"...\"\n]\n}";

        return generateStructuredOutput(chatClient, systemPrompt, answer, FollowUpResponse.class);
    }

    private <T> Mono<T> generateStructuredOutput(ChatClient chatClient, String systemPrompt, String userPrompt, Class<T> responseType) {
        return chatClient.prompt()
                .system(systemPrompt)
                .user(userPrompt)
                .stream()
                .content()
                .collectList()
                .map(chunks -> String.join("", chunks))
                .map(json -> {
                    try {
                        String cleanJson = json.replaceAll("```json", "").replaceAll("```", "").trim();
                        return objectMapper.readValue(cleanJson, responseType);
                    } catch (JsonProcessingException e) {
                        throw new RuntimeException("Failed to parse " + responseType.getSimpleName() + " JSON", e);
                    }
                })
                .timeout(Duration.ofSeconds(10));
    }

    // =====================================================
    // SSE Helpers
    // =====================================================

    private ServerSentEvent<String> answerEvent(String chunk) {
        return ServerSentEvent.<String>builder()
                .event("answer")
                .data(chunk)
                .build();
    }

    private ServerSentEvent<String> memoryEvent(MemoryDiff memory) {
        try {
            return ServerSentEvent.<String>builder()
                    .event("memory")
                    .data(objectMapper.writeValueAsString(memory))
                    .build();
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize MemoryDiff", e);
        }
    }

    private ServerSentEvent<String> followUpsEvent(FollowUpResponse followUps) {
        try {
            return ServerSentEvent.<String>builder()
                    .event("followups")
                    .data(objectMapper.writeValueAsString(followUps))
                    .build();
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize FollowUpResponse", e);
        }
    }

    private ServerSentEvent<String> doneEvent() {
        return ServerSentEvent.<String>builder()
                .event("done")
                .data("{}")
                .build();
    }

    private ServerSentEvent<String> errorEvent(Throwable error) {
        log.error("AI Service Error:", error);

        String message;
        if (error instanceof IllegalArgumentException) {
            message = error.getMessage();
        } else {
            message = "AI service unavailable.";
        }
        
        try {
            String jsonData = objectMapper.writeValueAsString(java.util.Map.of("message", message));
            return ServerSentEvent.<String>builder()
                    .event("error")
                    .data(jsonData)
                    .build();
        } catch (JsonProcessingException e) {
            return ServerSentEvent.<String>builder()
                    .event("error")
                    .data("{\"message\": \"AI service unavailable.\"}")
                    .build();
        }
    }
}
