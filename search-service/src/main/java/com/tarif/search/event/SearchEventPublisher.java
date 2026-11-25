package com.tarif.search.event;

import com.tarif.search.client.BackendClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class SearchEventPublisher {

    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;
    private final BackendClient backendClient;
    private final String messagingMode;

    @Value("${messaging.exchange.search:search-exchange}")
    private String exchange;

    @Value("${messaging.routing-key.search-completed:search.completed}")
    private String routingKey;

    @Autowired
    public SearchEventPublisher(
            ObjectProvider<RabbitTemplate> rabbitTemplateProvider,
            BackendClient backendClient,
            @Value("${messaging.mode:rabbitmq}") String messagingMode) {
        this.rabbitTemplateProvider = rabbitTemplateProvider;
        this.backendClient = backendClient;
        this.messagingMode = messagingMode;
    }

    @Async
    public void publishSearchCompleted(
            String userId,
            Long organizationId,
            String endpoint,
            String searchTerm,
            Integer tokensUsed,
            Double cost) {
        publishSearchCompleted(userId, organizationId, endpoint, searchTerm, tokensUsed, cost, null);
    }

    @Async
    public void publishSearchCompleted(
            String userId,
            Long organizationId,
            String endpoint,
            String searchTerm,
            Integer tokensUsed,
            Double cost,
            String authorizationHeader) {
        publishSearchCompleted(userId, organizationId, endpoint, searchTerm, tokensUsed, cost, authorizationHeader, 1);
    }

    @Async
    public void publishSearchCompleted(
            String userId,
            Long organizationId,
            String endpoint,
            String searchTerm,
            Integer tokensUsed,
            Double cost,
            String authorizationHeader,
            Integer itemCount) {

        SearchCompletedEvent event = SearchCompletedEvent.builder()
                .userId(userId)
                .organizationId(organizationId)
                .endpoint(endpoint)
                .searchTerm(searchTerm)
                .tokensUsed(tokensUsed)
                .cost(cost)
                .itemCount(itemCount != null && itemCount > 0 ? itemCount : 1)
                .success(true)
                .build();

        if ("http".equalsIgnoreCase(messagingMode)) {
            if (authorizationHeader == null || authorizationHeader.isBlank()) {
                log.debug("Mode HTTP : pas de jeton Bearer pour enregistrer l'usage de {}", endpoint);
                return;
            }
            try {
                backendClient.recordUsage(authorizationHeader, event);
                log.debug("Usage enregistré par HTTP: org={}, endpoint={}, tokens={}",
                        organizationId, endpoint, tokensUsed);
            } catch (Exception e) {
                log.warn("Erreur enregistrement usage HTTP (non bloquant): {}", e.getMessage());
            }
            return;
        }

        try {
            RabbitTemplate rabbitTemplate = rabbitTemplateProvider != null ? rabbitTemplateProvider.getIfAvailable() : null;
            if (rabbitTemplate == null) {
                log.warn("RabbitTemplate indisponible pour publier l'événement {}", routingKey);
                return;
            }
            rabbitTemplate.convertAndSend(exchange, routingKey, event);
            log.debug("Event publié: {} - userId={}, tokens={}", routingKey, userId, tokensUsed);
        } catch (Exception e) {
            log.error("Erreur publication event RabbitMQ: {}", e.getMessage());
        }
    }
}
