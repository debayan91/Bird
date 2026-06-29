package dev.debayan.conversation.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.List;

/**
 * Client for communicating with the Search Service using Spring RestClient.
 */
@Service
public class SearchServiceClient {

    private static final Logger log = LoggerFactory.getLogger(SearchServiceClient.class);
    
    private final RestClient restClient;
    private final String searchServiceUrl;

    public SearchServiceClient(
            RestClient.Builder builder,
            @Value("${services.search.url:http://localhost:8082}") String searchServiceUrl) {
        
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);

        this.restClient = builder
                .requestFactory(factory)
                .build();
        this.searchServiceUrl = searchServiceUrl;
    }

    public record SearchResult(String title, String url, String snippet) {}
    
    private record SearchRequest(String query) {}
    
    private record SearchResponse(List<SearchResult> results) {}

    /**
     * Executes a search query by delegating to the Search Service.
     */
    public List<SearchResult> search(String query, String jwtToken) {
        log.info("Executing Search Service call");
        
        try {
            SearchResponse response = restClient.post()
                    .uri(searchServiceUrl + "/internal/v1/search/")
                    .header("Authorization", "Bearer " + jwtToken)
                    .body(new SearchRequest(query))
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (req, res) -> {
                        log.error("Search service returned non-2xx status: {}", res.getStatusCode());
                        throw new ResponseStatusException(res.getStatusCode(), "Search Service failed");
                    })
                    .body(SearchResponse.class);

            if (response != null && response.results() != null) {
                return response.results();
            }
            return Collections.emptyList();
            
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to execute search request", e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Search Service unavailable");
        }
    }
}
