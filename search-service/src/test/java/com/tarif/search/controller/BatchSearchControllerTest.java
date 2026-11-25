package com.tarif.search.controller;

import com.tarif.search.client.BackendClient;
import com.tarif.search.dto.QuotaCheckResponse;
import com.tarif.search.event.SearchEventPublisher;
import com.tarif.search.service.ai.batch.BatchService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BatchSearchControllerTest {

    private BatchService batchService;
    private BackendClient backendClient;
    private SearchEventPublisher eventPublisher;
    private BatchSearchController controller;

    @BeforeEach
    void setUp() {
        batchService = mock(BatchService.class);
        backendClient = mock(BackendClient.class);
        eventPublisher = mock(SearchEventPublisher.class);
        controller = new BatchSearchController(batchService, backendClient, eventPublisher);

        when(batchService.getMaxRequestsPerBatch()).thenReturn(300);
        when(batchService.getActiveProviderName()).thenReturn("openai");

        Jwt jwt = new Jwt(
                "jwt-token-123",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "HS256"),
                Map.of("sub", "user-42")
        );
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void submitBatch_whenQuotaInsufficient_returns429AndDoesNotCallBatchService() {
        when(backendClient.checkQuota(eq("Bearer jwt-token-123"), eq("/batch-search/submit"), eq(3)))
                .thenReturn(QuotaCheckResponse.builder()
                        .canSearch(false)
                        .quotaOk(false)
                        .creditsRemaining(2)
                        .message("Solde de crédits insuffisant pour cette opération (3 crédit(s) requis, 2 disponible(s)).")
                        .build());

        BatchSearchController.BatchSearchRequest req = buildRequest(3);
        ResponseEntity<BatchSearchController.BatchSubmitResponse> resp = controller.submitBatchSearch(req);

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertNull(resp.getBody().getBatchId());
        assertTrue(resp.getBody().getMessage().contains("insuffisant"));
        verify(batchService, never()).createBatch(anyList());
        verify(eventPublisher, never()).publishSearchCompleted(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void submitBatch_whenQuotaOk_createsBatchAndRecordsItemCount() {
        when(backendClient.checkQuota(eq("Bearer jwt-token-123"), eq("/batch-search/submit"), eq(4)))
                .thenReturn(QuotaCheckResponse.builder()
                        .canSearch(true)
                        .quotaOk(true)
                        .organizationId(7L)
                        .creditsRemaining(96)
                        .build());
        when(batchService.createBatch(anyList())).thenReturn("batch_abc123");

        BatchSearchController.BatchSearchRequest req = buildRequest(4);
        ResponseEntity<BatchSearchController.BatchSubmitResponse> resp = controller.submitBatchSearch(req);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals("batch_abc123", resp.getBody().getBatchId());
        verify(batchService).createBatch(argThat(list -> list.size() == 4));
        verify(eventPublisher).publishSearchCompleted(
                eq("user-42"),
                eq(7L),
                eq("/batch-search/submit"),
                contains("4 articles"),
                eq(0),
                isNull(),
                eq("Bearer jwt-token-123"),
                eq(4)
        );
    }

    private BatchSearchController.BatchSearchRequest buildRequest(int count) {
        List<BatchSearchController.SearchItem> items = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            BatchSearchController.SearchItem item = new BatchSearchController.SearchItem();
            item.setCustomId("c-" + i);
            item.setSearchTerm("article " + i);
            item.setRagContext("ctx");
            items.add(item);
        }
        BatchSearchController.BatchSearchRequest req = new BatchSearchController.BatchSearchRequest();
        req.setSearches(items);
        return req;
    }
}
