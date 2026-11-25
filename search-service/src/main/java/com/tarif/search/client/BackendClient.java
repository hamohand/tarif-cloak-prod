package com.tarif.search.client;

import com.tarif.search.config.FeignConfig;
import com.tarif.search.dto.QuotaCheckResponse;
import com.tarif.search.event.SearchCompletedEvent;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(
        name = "backend-service",
        url = "${backend.url}",
        configuration = FeignConfig.class,
        fallback = BackendFallback.class
)
public interface BackendClient {

    @GetMapping("/internal/quota-check")
    QuotaCheckResponse checkQuota(@RequestHeader("Authorization") String authorizationHeader);

    @GetMapping("/internal/quota-check")
    QuotaCheckResponse checkQuota(
            @RequestHeader("Authorization") String authorizationHeader,
            @RequestParam("endpoint") String endpoint,
            @RequestParam("itemCount") int itemCount);

    @PostMapping("/internal/usage")
    void recordUsage(
            @RequestHeader("Authorization") String authorizationHeader,
            @RequestBody SearchCompletedEvent event);
}
