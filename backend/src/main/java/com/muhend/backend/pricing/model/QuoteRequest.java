package com.muhend.backend.pricing.model;

import com.muhend.backend.organization.model.BillingPeriod;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicInsert;
import org.hibernate.annotations.DynamicUpdate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Entité représentant une demande de devis pour un plan tarifaire personnalisé.
 */
@Entity
@Table(name = "quote_request")
@Data
@NoArgsConstructor
@AllArgsConstructor
@DynamicInsert
@DynamicUpdate
public class QuoteRequest {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(name = "organization_id")
    private Long organizationId;
    
    @Column(name = "contact_name", nullable = false, length = 200)
    private String contactName;
    
    @Column(name = "contact_email", nullable = false, length = 255)
    private String contactEmail;
    
    @Column(name = "message", columnDefinition = "TEXT")
    private String message; // Description des besoins, volume estimé, etc.
    
    @Column(name = "status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private QuoteStatus status = QuoteStatus.PENDING;
    
    @Column(name = "admin_notes", columnDefinition = "TEXT")
    private String adminNotes; // Notes internes pour l'administration
    
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
    
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
    
    @Column(name = "responded_at")
    private LocalDateTime respondedAt;

    @Column(name = "pricing_plan_id")
    private Long pricingPlanId;

    @Column(name = "billing_period", length = 20)
    @Enumerated(EnumType.STRING)
    private BillingPeriod billingPeriod;

    @Column(name = "amount", precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(name = "currency", length = 10)
    private String currency;

    @Column(name = "payment_reference", length = 50)
    private String paymentReference;

    @Column(name = "activated_at")
    private LocalDateTime activatedAt;

    @Column(name = "activated_start_date")
    private LocalDate activatedStartDate;

    @Column(name = "activated_end_date")
    private LocalDate activatedEndDate;
    
    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (status == null) {
            status = QuoteStatus.PENDING;
        }
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
        if (status == QuoteStatus.RESPONDED && respondedAt == null) {
            respondedAt = LocalDateTime.now();
        }
    }
    
    public enum QuoteStatus {
        PENDING,    // En attente de traitement
        IN_REVIEW,  // En cours d'examen
        RESPONDED,  // Répondu (devis créé ou refusé)
        CLOSED      // Fermé
    }
}

