package dev.debayan.search.controller;

import dev.debayan.search.dto.SearchModels.SearchRequest;
import dev.debayan.search.dto.SearchModels.SearchResponse;
import dev.debayan.search.service.SearchService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Internal REST controller for handling search requests.
 * Exposes endpoints exclusively for internal service-to-service communication.
 */
@RestController
@RequestMapping("/internal/v1/search")
public class SearchController {

    private final SearchService searchService;

    /**
     * Injects the SearchService used to process search queries.
     *
     * @param searchService the service handling business logic and external APIs
     */
    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    // =====================================================
    // REST Endpoints
    // =====================================================

    /**
     * Handles incoming internal search requests.
     * Validates the request and delegates execution directly to the SearchService.
     *
     * @param request the internal search request payload containing the query
     * @return the structured SearchResponse
     */
    @PostMapping("/")
    public SearchResponse search(@RequestBody SearchRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search query must not be null or blank");
        }

        return searchService.search(request.query());
    }
}
