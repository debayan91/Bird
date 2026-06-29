package dev.debayan.search.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Utility class containing all data transfer objects (DTOs) used by the Search Service.
 */
public final class SearchModels {

    // =====================================================
    // Internal API Models
    // =====================================================

    /**
     * Request object received from internal microservices for a search query.
     */
    public record SearchRequest(
            String query
    ) {}

    /**
     * Standardized internal response returned to other microservices.
     */
    public record SearchResponse(
            List<SearchResult> results
    ) {}

    /**
     * A single standardized search result containing the core information needed by the system.
     */
    public record SearchResult(
            String title,
            String url,
            String snippet
    ) {}

    // =====================================================
    // Tavily Response Models
    // =====================================================

    /**
     * The root response object returned by the Tavily Search API.
     * We ignore any fields not strictly required for our internal processing.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TavilySearchResponse(
            List<TavilySearchResult> results
    ) {}

    /**
     * Represents a single search result mapped from the Tavily API.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TavilySearchResult(
            String title,
            String url,
            String content
    ) {}

    // =====================================================
    // Brave Response Models
    // =====================================================

    /**
     * The root response object returned by the Brave Search API.
     * We ignore any fields not strictly required for our internal processing.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BraveSearchResponse(
            BraveWeb web
    ) {}

    /**
     * Contains the web search results within the Brave API response.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BraveWeb(
            List<BraveSearchResult> results
    ) {}

    /**
     * Represents a single search result mapped from the Brave Search API.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BraveSearchResult(
            String title,
            String url,
            String description
    ) {}

}
