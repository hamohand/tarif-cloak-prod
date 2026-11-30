package com.muhend.backend.payment.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Journal d'idempotence des événements webhook traités (Chargily, Stripe).
 * Empêche le double traitement en cas de réessai du fournisseur de paiement.
 */
@Entity
@Table(
        name = "processed_webhook_event",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_processed_webhook_provider_event",
                columnNames = {"provider", "event_id"}
        )
)
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProcessedWebhookEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "provider", nullable = false, length = 32)
    private String provider;

    @Column(name = "event_id", nullable = false, length = 255)
    private String eventId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(name = "processed_at", nullable = false)
    private LocalDateTime processedAt;

    public ProcessedWebhookEvent(String provider, String eventId, String eventType) {
        this.provider = provider;
        this.eventId = eventId;
        this.eventType = eventType;
        this.processedAt = LocalDateTime.now();
    }

    @PrePersist
    protected void onCreate() {
        if (processedAt == null) {
            processedAt = LocalDateTime.now();
        }
    }
}
