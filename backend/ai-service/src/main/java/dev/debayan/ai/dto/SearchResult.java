package dev.debayan.ai.dto;

/**
 * Represents one search result provided by the Search Service.
 */
public record SearchResult(
        String title,
        String url,
        String content
) {}
