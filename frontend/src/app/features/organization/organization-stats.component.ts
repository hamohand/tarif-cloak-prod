import { Component, OnInit, inject } from '@angular/core';
import { CommonModule, AsyncPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { UserService, UserUsageStats, UserQuota, Organization } from '../../core/services/user.service';
import { AuthService } from '../../core/services/auth.service';
import { PricingPlanService, PricingPlan } from '../../core/services/pricing-plan.service';
import { NotificationService } from '../../core/services/notification.service';
import { OrganizationAccountService, OrganizationUsageLog } from '../../core/services/organization-account.service';
import { CurrencyService } from '../../core/services/currency.service';
import { EditionService } from '../../core/services/edition.service';
import { LicenseApiService, LicenseStatus } from '../../core/services/license-api.service';
import { PaymentService, PaymentProvidersStatus } from '../../core/services/payment.service';
import { BillingPeriod } from '../../core/services/quote-request.service';
import { QuoteRequestFormComponent } from '../pricing/quote-request-form.component';
import { Chart, ChartConfiguration, registerables } from 'chart.js';
import { take } from 'rxjs/operators';
import { environment } from '../../../environments/environment';

Chart.register(...registerables);

@Component({
  selector: 'app-organization-stats',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, AsyncPipe, QuoteRequestFormComponent],
  styleUrl: './organization-stats.component.css',
  template: `
    <div class="stats-container">
      <h2>📊 Statistiques Globales de l'Organisation</h2>

      <!-- Bannière d'alerte si l'essai est définitivement terminé -->
      @if (organization && organization.trialPermanentlyExpired) {
        <div class="trial-expired-alert">
          <div class="alert-content">
            <h3>⚠️ Action requise : Choisissez un plan tarifaire</h3>
            <p>
              Le quota de votre essai gratuit a été atteint. Les <strong>recherches assistées par IA</strong> sont désormais désactivées pour votre organisation jusqu'à la sélection d'un nouveau plan.
              Les outils de <strong>décodage par code</strong> et de <strong>comparaison DZ ↔ UE</strong> restent gratuits et illimités.
            </p>
            <p class="alert-action">
              <strong>Veuillez sélectionner un plan tarifaire ci-dessous pour réactiver la recherche IA.</strong>
            </p>
            <div class="renewal-actions">
              <a routerLink="/recherche/decode-p10" [queryParams]="{ mode: 'decode' }" class="btn btn-secondary" style="text-decoration: none; display: inline-flex; align-items: center;">
                Décodeur &amp; Comparateur (gratuit)
              </a>
            </div>
          </div>
        </div>
      }

      <!-- Bannière de renouvellement : plan expiré ou quota épuisé -->
      @if (organization && !organization.trialPermanentlyExpired && (isPlanExpired() || isQuotaExhausted())) {
        <div class="renewal-alert">
          <div class="alert-content">
            @if (isPlanExpired()) {
              <h3>Plan expiré — recherches IA suspendues</h3>
              <p>Votre plan a expiré le <strong>{{ formatDate((organization.subscriptionEndDate || organization.monthlyPlanEndDate)!) }}</strong>. Seules les recherches assistées par IA sont suspendues jusqu'au renouvellement ; le décodage et la comparaison restent en accès libre.</p>
            } @else {
              <h3>Quota épuisé — recherches IA suspendues</h3>
              <p>Le quota de crédits de votre plan est atteint. Aucune recherche assistée par IA supplémentaire n'est autorisée jusqu'au renouvellement ; le décodage et la comparaison restent gratuits et illimités.</p>
            }
            @if (currentPlan) {
              <p class="alert-action">Plan actuel : <strong>{{ currentPlan.name }}</strong>
                @if (currentPlan.pricePerMonth != null && currentPlan.pricePerMonth > 0) {
                  — {{ currentPlan.pricePerMonth }} {{ getPlanCurrencySymbol(currentPlan) }}/mois
                }
              </p>
            }
            <div class="renewal-actions">
              @if (isLocalMode()) {
                <a routerLink="/organization/account" class="btn btn-renew">Gérer ma licence locale</a>
              } @else if (isBetaMode) {
                <a href="https://wa.me/33622563841" target="_blank" class="btn btn-renew">
                  💬 Nous Contacter (Plus de crédits)
                </a>
              } @else {
                <a routerLink="/choose-plan" class="btn btn-renew">Gérer mon plan</a>
              }
              <a routerLink="/recherche/decode-p10" [queryParams]="{ mode: 'decode' }" class="btn btn-secondary" style="text-decoration: none; display: inline-flex; align-items: center; margin-top: 0.75rem;">
                Décodeur &amp; Comparateur (gratuit)
              </a>
            </div>
          </div>
        </div>
      }

      <!-- Organisation -->
      <div class="organization-card" *ngIf="organization || loadingOrg">
        <h3>🏢 Mon Organisation</h3>
        @if (loadingOrg) {
          <p>Chargement...</p>
        } @else if (organization) {
          <div class="org-details">
            <p><strong>Nom:</strong> {{ organization.name }}</p>
            @if (organization.email) {
              <p><strong>Email:</strong> {{ organization.email }}</p>
            }
            <p><strong>Créée le:</strong> {{ formatDate(organization.createdAt) }}</p>
          </div>
        }
      </div>

      <!-- Plan tarifaire / Licence locale -->
      @if (organization) {
        <div class="pricing-plan-card">
          <h3>{{ isLocalMode() ? '🗝️ Licence Locale & Quota' : '💳 Plan Tarifaire' }}</h3>
          @if (isLocalMode()) {
            <div class="current-plan">
              <div class="plan-info">
                <p><strong>Plan :</strong> {{ licenseStatus?.planName ?? 'Local On-Premise' }}</p>
                <p><strong>État :</strong> {{ licenseStatus?.valid ? 'Active' : (licenseStatus?.state || 'Vérification...') }}</p>
                @if (licenseStatus?.totalQuota != null) {
                  <p>
                    <strong>Pack de crédits IA :</strong>
                    {{ licenseStatus!.creditsUsed ?? 0 | number }} / {{ licenseStatus!.totalQuota | number }} crédits utilisés
                    (reste <strong>{{ licenseStatus!.creditsRemaining ?? 0 | number }}</strong>)
                  </p>
                } @else if (licenseStatus?.monthlyQuota != null) {
                  <p>
                    <strong>Quota mensuel :</strong>
                    {{ licenseStatus!.creditsUsed ?? 0 | number }} / {{ licenseStatus!.monthlyQuota | number }} crédits/mois
                    (reste <strong>{{ licenseStatus!.creditsRemaining ?? 0 | number }}</strong>)
                  </p>
                } @else {
                  <p><strong>Quota :</strong> {{ organization.monthlyQuota != null ? (organization.monthlyQuota | number) + ' crédits/mois' : 'Illimité' }}</p>
                }
                @if (licenseStatus?.expiresAt) {
                  <p><strong>Expiration licence :</strong> {{ formatRenewalDate(licenseStatus!.expiresAt!) }}</p>
                }
              </div>
              <p class="beta-plan-note">
                Édition locale ({{ aiProviderLabel() }}) — <a routerLink="/organization/account">Activer ou renouveler la clé de licence</a>
              </p>
            </div>
          } @else if (loadingPlans) {
            <p>Chargement...</p>
          } @else if (isBetaMode) {
            <!-- Mode beta : affichage fixe du plan Invité, aucune option de changement -->
            <div class="current-plan">
              <div class="plan-info">
                <p><strong>Plan actuel :</strong> {{ currentPlan?.name ?? 'Invité' }}</p>
                <p><strong>Crédits alloués :</strong> {{ organization.monthlyQuota != null ? (organization.monthlyQuota | number) + ' crédits' : 'Illimité' }}</p>
                @if (currentPlan?.trialPeriodDays) {
                  <p><strong>Durée :</strong> {{ currentPlan!.trialPeriodDays }} jours</p>
                }
                @if (organization.trialExpiresAt) {
                  <p><strong>Expire le :</strong> {{ formatDate(organization.trialExpiresAt) }}</p>
                }
              </div>
              <p class="beta-plan-note">
                🎁 Accès offert pendant la phase bêta. Pour prolonger ou évoluer vers un plan commercial, contactez l'administrateur.
              </p>
            </div>
          } @else if (pricingPlans.length > 0) {
            <div class="current-plan">
              @if (currentPlan) {
                <div class="plan-info">
                  <p><strong>Plan actuel:</strong> {{ currentPlan.name }}</p>
                  <p><strong>Prix:</strong>
                    @if (currentPlan.pricePerMonth !== null && currentPlan.pricePerMonth !== undefined) {
                      @if (currentPlan.pricePerMonth === 0) {
                        Gratuit
                      } @else {
                        {{ currentPlan.pricePerMonth }} {{ getPlanCurrencySymbol(currentPlan) }}/mois
                      }
                    } @else if (currentPlan.pricePerRequest !== null && currentPlan.pricePerRequest !== undefined) {
                      {{ currentPlan.pricePerRequest }} {{ getPlanCurrencySymbol(currentPlan) }}/requête
                    } @else {
                      Gratuit
                    }
                  </p>
                  @if (currentPlan.trialPeriodDays) {
                    <p><strong>Période d'essai:</strong> Valable {{ currentPlan.trialPeriodDays }} jours</p>
                    @if (organization.trialExpiresAt) {
                      <p><strong>Expire le:</strong> {{ formatDate(organization.trialExpiresAt) }}</p>
                    }
                    <p><strong>Quota:</strong> {{ organization.monthlyQuota != null ? (organization.monthlyQuota | number) + ' crédits' : 'Illimité' }}</p>
                  } @else if (currentPlan.pricePerMonth !== null && currentPlan.pricePerMonth !== undefined && currentPlan.pricePerMonth > 0) {
                    @if (organization.billingPeriod) {
                      <p><strong>Formule :</strong> {{ organization.billingPeriod === 'ANNUAL' ? 'Abonnement 1 an' : 'Abonnement 1 mois' }}</p>
                    }
                    @if (organization.monthlyQuota != null) {
                      <p><strong>Quota:</strong> {{ organization.monthlyQuota | number }} crédits/mois</p>
                    } @else {
                      <p><strong>Quota:</strong> Illimité</p>
                    }
                    @if (organization.subscriptionStartDate && organization.subscriptionEndDate) {
                      <p><strong>Période active :</strong> du {{ formatRenewalDate(organization.subscriptionStartDate) }} au {{ formatRenewalDate(organization.subscriptionEndDate) }} inclus</p>
                    }
                    @if (organization.monthlyPlanEndDate) {
                      <p><strong>{{ organization.billingPeriod === 'ANNUAL' ? 'Fin du cycle mensuel en cours :' : 'Valable jusqu’au :' }}</strong> {{ formatRenewalDate(organization.monthlyPlanEndDate) }}</p>
                    }
                  } @else if (currentPlan.pricePerRequest !== null && currentPlan.pricePerRequest !== undefined) {
                    <p><strong>Quota:</strong> Facturation à la requête</p>
                  } @else {
                    <p><strong>Quota:</strong> {{ organization.monthlyQuota != null ? (organization.monthlyQuota | number) + ' crédits/mois' : 'Illimité' }}</p>
                  }
                </div>
              } @else {
                <p class="no-plan-message">Aucun plan tarifaire sélectionné</p>
              }
            </div>
            <div class="change-plan-section" [class.required-change]="organization.trialPermanentlyExpired">
              @if (organization.trialPermanentlyExpired) {
                <h4 class="required-plan-title">🔴 Sélection obligatoire d'un plan tarifaire</h4>
                <p class="required-plan-message">
                  Votre essai gratuit étant définitivement terminé, vous devez choisir un plan payant pour continuer à utiliser le service.
                  <strong>Il suffit de valider le plan sélectionné ci-dessous - aucune création de compte supplémentaire n'est nécessaire.</strong>
                </p>
                @if (!selectedPlanId && pricingPlans.length > 0) {
                  <p class="selection-prompt" style="color: #dc3545; font-weight: bold; margin: 1rem 0;">
                    ⚠️ Veuillez sélectionner un plan payant dans la liste ci-dessous.
                  </p>
                } @else if (selectedPlanId) {
                  <p class="selection-prompt" style="color: #28a745; font-weight: bold; margin: 1rem 0;">
                    ✅ Un plan payant est sélectionné. Cliquez sur le bouton ci-dessous pour valider.
                  </p>
                }
              } @else {
                <h4>Changer de plan</h4>
              }
              <select [(ngModel)]="selectedPlanId" (ngModelChange)="onPlanSelectChange()" class="plan-select" [disabled]="loadingPlans" [class.required-select]="organization.trialPermanentlyExpired">
                @if (!organization.trialPermanentlyExpired) {
                  <option [value]="null">Aucun plan (gratuit)</option>
                }
                @if (organization.trialPermanentlyExpired && !selectedPlanId && pricingPlans.length > 0) {
                  <option [value]="null" selected disabled style="color: #dc3545;">⚠️ Sélectionnez un plan payant</option>
                }
                @for (plan of pricingPlans; track plan.id) {
                  <option [value]="plan.id" [selected]="plan.id === organization.pricingPlanId">
                    {{ plan.name }} -
                    @if (plan.pricePerMonth !== null && plan.pricePerMonth !== undefined && plan.pricePerMonth > 0) {
                      {{ plan.pricePerMonth }} {{ getPlanCurrencySymbol(plan) }}/mois
                    } @else if (plan.pricePerRequest !== null && plan.pricePerRequest !== undefined && plan.pricePerRequest > 0) {
                      {{ plan.pricePerRequest }} {{ getPlanCurrencySymbol(plan) }}/requête
                    }
                    @if (plan.trialPeriodDays) { ({{ plan.trialPeriodDays }} jours)
                    } @else if (plan.monthlyQuota) { ({{ plan.monthlyQuota | number }} crédits/mois)
                    } @else if (plan.pricePerRequest !== null && plan.pricePerRequest !== undefined) { (Facturation à la requête)
                    } @else { (Quota illimité) }
                  </option>
                }
              </select>
              @if (getSelectedPlan() && isPaidPlan(getSelectedPlan()!) && !isOnlinePaymentAvailable(getSelectedPlan()!)) {
                <div class="wire-transfer-actions" style="display:flex;flex-wrap:wrap;gap:0.6rem;margin-top:0.75rem;">
                  <button
                    type="button"
                    class="btn btn-primary"
                    [class.btn-required]="organization.trialPermanentlyExpired"
                    (click)="requestWireActivationForPlan(getSelectedPlan()!, 'MONTHLY')"
                    [disabled]="isChangingPlan">
                    Demander l'activation pour 1 mois
                  </button>
                  @if (getSelectedPlan()!.pricePerYear != null && getSelectedPlan()!.pricePerYear! > 0) {
                    <button
                      type="button"
                      class="btn btn-secondary"
                      (click)="requestWireActivationForPlan(getSelectedPlan()!, 'ANNUAL')"
                      [disabled]="isChangingPlan">
                      Demander l'activation pour 1 an
                    </button>
                  }
                </div>
              } @else {
                <button
                  class="btn btn-primary"
                  [class.btn-required]="organization.trialPermanentlyExpired"
                  (click)="openConfirmModal()"
                  [disabled]="isChangingPlan || !selectedPlanId"
                  [title]="confirmButtonTooltip">
                  @if (isChangingPlan) {
                    <span>Redirection en cours...</span>
                  } @else if (organization.trialPermanentlyExpired && selectedPlanId) {
                    <span>Payer et activer le plan</span>
                  } @else if (organization.trialPermanentlyExpired && !selectedPlanId) {
                    <span>Sélectionnez un plan payant</span>
                  } @else {
                    <span>Changer de plan</span>
                  }
                </button>
              }
              @if (!organization.trialPermanentlyExpired) {
                <a routerLink="/pricing" class="view-all-plans-link">Voir tous les plans tarifaires</a>
              }
            </div>
          } @else {
            <p class="no-plans-message">Aucun plan tarifaire disponible</p>
          }
        </div>
      }

      <!-- Modal de confirmation pour le changement de plan -->
      @if (showConfirmModal && selectedPlanForConfirmation) {
        <div class="modal-overlay" [class.modal-required]="organization && organization.trialPermanentlyExpired" (click)="!organization?.trialPermanentlyExpired && closeConfirmModal()">
          <div class="modal-content" [class.modal-required-content]="organization && organization.trialPermanentlyExpired" (click)="$event.stopPropagation()">
            <div class="modal-header">
              @if (organization && organization.trialPermanentlyExpired) {
                <h3>🔴 Validation obligatoire d'un plan payant</h3>
              } @else {
                <h3>Confirmer le changement de plan</h3>
              }
              @if (!organization || !organization.trialPermanentlyExpired) {
                <button class="modal-close" (click)="closeConfirmModal()">&times;</button>
              }
            </div>
            <div class="modal-body">
              <p>Vous êtes sur le point de changer votre plan tarifaire vers :</p>
              <div class="selected-plan-info">
                <h4>{{ selectedPlanForConfirmation.name }}</h4>
                @if (selectedPlanForConfirmation.description) {
                  <p class="plan-description">{{ selectedPlanForConfirmation.description }}</p>
                }
                @if (selectedPlanForConfirmation.pricePerMonth !== null && selectedPlanForConfirmation.pricePerMonth !== undefined) {
                  @if (selectedPlanForConfirmation.pricePerMonth === 0) {
                    @if (!organization?.trialPermanentlyExpired) {
                      <p class="plan-price">Gratuit</p>
                    } @else {
                      <p class="plan-price" style="color: #dc3545;">Plan gratuit - Non disponible</p>
                    }
                  } @else {
                    <p class="plan-price">
                      {{ selectedPlanForConfirmation.pricePerMonth }} {{ getPlanCurrencySymbol(selectedPlanForConfirmation) }}/mois
                    </p>
                  }
                } @else if (selectedPlanForConfirmation.pricePerRequest !== null && selectedPlanForConfirmation.pricePerRequest !== undefined) {
                  <p class="plan-price">
                    {{ selectedPlanForConfirmation.pricePerRequest }} {{ getPlanCurrencySymbol(selectedPlanForConfirmation) }}/requête
                  </p>
                }
                @if (selectedPlanForConfirmation.monthlyQuota) {
                  <p class="plan-quota">Quota: {{ selectedPlanForConfirmation.monthlyQuota | number }} crédits/mois</p>
                } @else if (selectedPlanForConfirmation.pricePerRequest !== null && selectedPlanForConfirmation.pricePerRequest !== undefined) {
                  <p class="plan-quota">Facturation à la requête</p>
                } @else {
                  <p class="plan-quota">Quota illimité</p>
                }
              </div>
              @if (organization && organization.trialPermanentlyExpired) {
                <p class="confirmation-warning-urgent">🔴 <strong>Action obligatoire :</strong> Votre essai gratuit étant définitivement terminé, vous devez valider un plan payant pour continuer à utiliser le service.</p>
                <p class="confirmation-info">✅ <strong>Validation simple :</strong> Il suffit de valider ce plan payant. Votre compte organisation existant sera automatiquement mis à jour avec le nouveau plan. <strong>Aucune création de compte supplémentaire n'est nécessaire.</strong></p>
                <p class="confirmation-info">Une fois validé, votre plan sera immédiatement activé et vos collaborateurs pourront à nouveau effectuer des requêtes HS-code.</p>
              } @else {
                <p class="confirmation-warning">⚠️ Êtes-vous sûr de vouloir continuer ?</p>
              }
            </div>
            <div class="modal-footer">
              <button class="btn btn-secondary" (click)="closeConfirmModal()" [disabled]="isChangingPlan">
                Annuler
              </button>
              @if (selectedPlanForConfirmation && isPaidPlan(selectedPlanForConfirmation) && !isOnlinePaymentAvailable(selectedPlanForConfirmation)) {
                <button class="btn btn-primary" [class.btn-required]="organization && organization.trialPermanentlyExpired" (click)="requestWireActivationForPlan(selectedPlanForConfirmation, 'MONTHLY')" [disabled]="isChangingPlan">
                  Demander l'activation pour 1 mois
                </button>
                @if (selectedPlanForConfirmation.pricePerYear != null && selectedPlanForConfirmation.pricePerYear > 0) {
                  <button class="btn btn-secondary" (click)="requestWireActivationForPlan(selectedPlanForConfirmation, 'ANNUAL')" [disabled]="isChangingPlan">
                    Demander l'activation pour 1 an
                  </button>
                }
              } @else {
                <button class="btn btn-primary" [class.btn-required]="organization && organization.trialPermanentlyExpired" (click)="changePricingPlan()" [disabled]="isChangingPlan">
                  @if (isChangingPlan) {
                    <span>Traitement en cours...</span>
                  } @else if (selectedPlanForConfirmation && isPaidPlan(selectedPlanForConfirmation)) {
                    <span>Payer et activer le plan</span>
                  } @else if (organization && organization.trialPermanentlyExpired) {
                    <span>Valider le plan</span>
                  } @else {
                    <span>Confirmer le changement</span>
                  }
                </button>
              }
            </div>
          </div>
        </div>
      }

      <!-- Quota organisation -->
      <div class="quota-card" *ngIf="quota || loadingQuota">
        <h3>📈 Utilisation Organisation Ce Mois</h3>
        @if (loadingQuota) {
          <p>Chargement...</p>
        } @else if (quota) {
          @if (!quota.hasOrganization) {
            <p class="no-org-message">{{ quota.message }}</p>
          } @else {
            <div class="quota-details">
              @if (quota.isUnlimited) {
                <div class="quota-unlimited">
                  <p class="quota-status">✅ Quota illimité</p>
                  <p class="quota-usage">Utilisation organisation ce mois: {{ quota.currentUsage || 0 }} crédits</p>
                </div>
              } @else {
                <!-- Graphique circulaire du quota -->
                <div class="quota-chart-wrapper">
                  <canvas #quotaChart></canvas>
                </div>
                <div class="quota-limited">
                  <div class="quota-progress">
                    <div class="quota-progress-bar">
                      <div class="quota-progress-fill" [style.width.%]="quota.percentageUsed || 0" 
                           [class.quota-warning]="(quota.percentageUsed || 0) >= 80"
                           [class.quota-danger]="(quota.percentageUsed || 0) >= 100">
                      </div>
                    </div>
                    <p class="quota-text">
                      {{ quota.currentUsage || 0 }} / {{ quota.monthlyQuota }} crédits
                      ({{ (quota.percentageUsed || 0).toFixed(1) }}%)
                    </p>
                  </div>
                  <p class="quota-usage-info">
                    <span class="quota-usage-text">Utilisation de l'organisation: {{ quota.currentUsage || 0 }} crédits</span>
                  </p>
                  <p class="quota-remaining">
                    @if ((quota.remaining || 0) >= 0) {
                      <span class="quota-remaining-text">⚠️ {{ quota.remaining }} crédits restants dans le plan de l'organisation</span>
                    } @else {
                      <span class="quota-exceeded">❌ Quota dépassé!</span>
                    }
                  </p>
                </div>
              }
            </div>
          }
        }
      </div>

      <!-- Statistiques d'utilisation -->
      <div class="stats-card" *ngIf="stats || loadingStats">
        <h3>📊 Statistiques Globales</h3>
        @if (loadingStats) {
          <p>Chargement...</p>
        } @else if (stats) {
          <div class="stats-grid">
            <div class="stat-item">
              <h4>📈 Total crédits</h4>
              <p class="stat-value">{{ stats.totalCredits }}</p>
            </div>
            @if (isAdmin()) {
              <div class="stat-item">
                <h4>🔢 Tokens Total</h4>
                <p class="stat-value">{{ formatNumber(stats.totalTokens) }}</p>
              </div>
            }
            @if (organization?.monthlyPlanEndDate) {
              <div class="stat-item">
                <h4>🔄 Prochaine reconduction</h4>
                <p class="stat-value">{{ formatRenewalDate(organization?.monthlyPlanEndDate) }}</p>
              </div>
            }
          </div>


}
      </div>

      <!-- Liste de toutes les requêtes de l'organisation -->
      <div class="usage-logs-card" *ngIf="organizationUsageLogs || loadingUsageLogs">
        <h3>📋 Toutes les Requêtes de l'Organisation</h3>
        @if (loadingUsageLogs) {
          <p>Chargement...</p>
        } @else if (organizationUsageLogs && organizationUsageLogs.usageLogs.length > 0) {
          <div class="usage-logs-info">
            <p><strong>Période:</strong> {{ formatDate(organizationUsageLogs.startDate) }} - {{ formatDate(organizationUsageLogs.endDate) }}</p>
            <p><strong>Total:</strong> {{ organizationUsageLogs.totalRequests }} requête(s)</p>
          </div>
          <table class="usage-table">
            <thead>
              <tr>
                <th>Date</th>
                <th>Collaborateur</th>
                <th>Endpoint</th>
                <th>Recherche</th>
                @if (isAdmin()) {
                  <th>Tokens</th>
                  <th>Coût tokens (USD)</th>
                }
                <th>Prix requête</th>
              </tr>
            </thead>
            <tbody>
              @for (log of organizationUsageLogs.usageLogs; track log.id) {
                <tr>
                  <td>{{ formatDate(log.timestamp) }}</td>
                  <td><strong>{{ log.collaboratorName }}</strong></td>
                  <td>{{ log.endpoint }}</td>
                  <td class="search-term">{{ truncateSearchTerm(log.searchTerm) }}</td>
                  @if (isAdmin()) {
                    <td>{{ formatNumber(log.tokensUsed || 0) }}</td>
                    <td>
                      {{ formatCost(log.tokenCostUsd || 0) }} USD
                    </td>
                  }
                  <td>
                    @if (log.totalCostUsd === null || log.totalCostUsd === undefined || log.totalCostUsd === 0) {
                      <span class="forfait-badge">Forfait</span>
                    } @else {
                      <strong>
                        {{ formatCost(log.totalCostUsd) }}
                        @if (currencySymbol$ | async; as symbol) {
                          {{ symbol }}
                        } @else {
                          €
                        }
                      </strong>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        } @else {
          <p class="empty-message">Aucune requête pour cette période.</p>
        }
      </div>

      <!-- Message d'erreur -->
      @if (errorMessage) {
        <div class="error-message">{{ errorMessage }}</div>
      }
    </div>

    <app-quote-request-form
      [showForm]="showTransferModal"
      [modalTitle]="transferModalTitle"
      [submitLabel]="transferSubmitLabel"
      [defaultContactName]="organization?.name || ''"
      [defaultContactEmail]="organization?.email || ''"
      [defaultMessage]="transferDefaultMessage"
      [pricingPlanId]="transferPlanId"
      [billingPeriod]="transferBillingPeriod"
      [planSummary]="transferPlanSummary"
      [marketCode]="organization?.marketVersion?.toUpperCase() === 'DZ' ? 'DZ' : 'DEFAULT'"
      (formClosed)="showTransferModal = false">
    </app-quote-request-form>
  `,
})
export class OrganizationStatsComponent implements OnInit {
  private userService = inject(UserService);
  private authService = inject(AuthService);
  private pricingPlanService = inject(PricingPlanService);
  private notificationService = inject(NotificationService);
  private organizationAccountService = inject(OrganizationAccountService);
  private currencyService = inject(CurrencyService);
  private editionService = inject(EditionService);
  private licenseApiService = inject(LicenseApiService);
  private paymentService = inject(PaymentService);
  private router = inject(Router);

  isLocalMode = () => this.editionService.isLocalMode();
  aiProviderLabel = () => this.editionService.aiProviderLabel();
  licenseStatus: LicenseStatus | null = null;

  providersStatus: PaymentProvidersStatus = { chargilyConfigured: true, stripeConfigured: false };

  organization: Organization | null = null;
  currencySymbol$ = this.currencyService.getCurrencySymbol();
  private currentCurrencyCode = 'EUR'; // Par défaut, sera mis à jour dans ngOnInit
  private currentCurrencySymbol = '€'; // Par défaut, sera mis à jour dans ngOnInit
  quota: UserQuota | null = null;
  stats: UserUsageStats | null = null;
  organizationUsageLogs: any = null;

  loadingOrg = false;
  loadingQuota = false;
  loadingStats = false;
  loadingUsageLogs = false;
  errorMessage = '';

  isBetaMode = environment.betaMode === true; // Pour le basculement Bêta / Normal

  // Plans tarifaires
  pricingPlans: PricingPlan[] = [];
  currentPlan: PricingPlan | null = null;
  selectedPlanId: number | null = null;
  loadingPlans = false;
  isChangingPlan = false;
  showConfirmModal = false;
  selectedPlanForConfirmation: PricingPlan | null = null;
  isRenewing = false;
  showTransferModal = false;
  transferModalTitle = 'Activation par virement bancaire';
  transferSubmitLabel = 'Envoyer la demande';
  transferDefaultMessage = '';
  transferPlanId: number | null = null;
  transferBillingPeriod: BillingPeriod | null = null;
  transferPlanSummary = '';

  get confirmButtonTooltip(): string {
    return (!this.selectedPlanId && this.organization?.trialPermanentlyExpired)
      ? 'Sélectionnez un plan payant pour continuer'
      : '';
  }

  private quotaChart: Chart | null = null;

  ngOnInit() {
    if (this.isLocalMode()) {
      this.licenseApiService.getStatus().subscribe({
        next: (status) => { this.licenseStatus = status; },
        error: () => {}
      });
    }
    // Précharger la devise pour qu'elle soit disponible immédiatement
    this.currencySymbol$.pipe(take(1)).subscribe({
      next: (symbol) => {
        console.log('✅ OrganizationStatsComponent: Symbole de devise chargé:', symbol);
        this.currentCurrencySymbol = symbol;
      },
      error: (err) => {
        console.error('❌ OrganizationStatsComponent: Erreur lors du chargement de la devise:', err);
      }
    });

    // Charger aussi le code de devise pour formatCurrency
    this.currencyService.getCurrencyCode().pipe(take(1)).subscribe({
      next: (code) => {
        console.log('✅ OrganizationStatsComponent: Code devise chargé:', code);
        this.currentCurrencyCode = code;
        this.currentCurrencySymbol = this.currencyService.getSymbolForCurrency(code);
      },
      error: (err) => {
        console.error('❌ OrganizationStatsComponent: Erreur lors du chargement du code devise:', err);
      }
    });

    this.loadOrganization();
    this.loadQuota();
    this.paymentService.getProvidersStatus().subscribe(status => {
      this.providersStatus = status;
    });
    // Charger les logs d'utilisation qui recalculeront automatiquement les stats
    this.loadOrganizationUsageLogs();
  }

  loadOrganization() {
    this.loadingOrg = true;
    this.errorMessage = '';

    // Charger d'abord le statut pour avoir l'état réel (met à jour trialPermanentlyExpired si nécessaire)
    this.organizationAccountService.getOrganizationStatus().subscribe({
      next: (status) => {
        console.log('📊 Statut de l\'organisation:', status);
        console.log('🔍 isTrialExpired:', status.isTrialExpired);
        console.log('🔍 trialPermanentlyExpired (status):', status.trialPermanentlyExpired);

        // Charger ensuite les détails de l'organisation
        this.userService.getMyOrganization().subscribe({
          next: (org) => {
            console.log('🏢 Organisation chargée:', org);

            // Mettre à jour trialPermanentlyExpired avec la valeur du statut (plus à jour)
            if (org && status.trialPermanentlyExpired !== undefined && status.trialPermanentlyExpired !== null) {
              org.trialPermanentlyExpired = status.trialPermanentlyExpired;
              console.log('✅ trialPermanentlyExpired mis à jour avec le statut:', org.trialPermanentlyExpired);
            } else if (org) {
              console.log('🔍 trialPermanentlyExpired depuis l\'organisation:', org.trialPermanentlyExpired);
            }

            this.organization = org;
            this.syncCurrencyFromOrganization(org);
            this.selectedPlanId = org?.pricingPlanId || null;
            this.loadingOrg = false;
            if (org?.pricingPlanId) {
              this.updateCurrentPlan(org.pricingPlanId);
            } else {
              this.currentPlan = null;
            }
            // Recharger les plans tarifaires après avoir chargé l'organisation pour appliquer le bon filtre
            this.loadPricingPlans();
          },
          error: (err) => {
            this.errorMessage = 'Erreur lors du chargement de l\'organisation: ' + (err.error?.message || err.message);
            this.loadingOrg = false;
            // Charger les plans même en cas d'erreur (sans filtre)
            this.loadPricingPlans();
          }
        });
      },
      error: (err) => {
        console.error('❌ Erreur lors du chargement du statut:', err);
        // Si le statut échoue, charger quand même l'organisation
        this.userService.getMyOrganization().subscribe({
          next: (org) => {
            console.log('🏢 Organisation chargée (sans statut):', org);
            this.organization = org;
            this.syncCurrencyFromOrganization(org);
            this.selectedPlanId = org?.pricingPlanId || null;
            this.loadingOrg = false;
            if (org?.pricingPlanId) {
              this.updateCurrentPlan(org.pricingPlanId);
            } else {
              this.currentPlan = null;
            }
            this.loadPricingPlans();
          },
          error: (err2) => {
            this.errorMessage = 'Erreur lors du chargement de l\'organisation: ' + (err2.error?.message || err2.message);
            this.loadingOrg = false;
            this.loadPricingPlans();
          }
        });
      }
    });
  }

  loadPricingPlans() {
    if (this.isLocalMode()) {
      this.loadingPlans = false;
      this.pricingPlans = [];
      return;
    }
    this.loadingPlans = true;
    const organizationId = this.organization?.id;
    // Convertir null en undefined pour correspondre au type attendu
    const marketVersion = this.organization?.marketVersion ?? undefined;

    // Utiliser le nouvel endpoint qui exclut automatiquement le plan d'essai si déjà utilisé
    this.pricingPlanService.getAvailablePricingPlans(marketVersion, organizationId).subscribe({
      next: (plans) => {
        console.log('📋 Plans disponibles reçus du serveur:', plans.length, plans);
        console.log('🔍 Organization trialPermanentlyExpired:', this.organization?.trialPermanentlyExpired);

        // Le backend exclut déjà le plan d'essai et les plans gratuits si l'organisation les a déjà utilisés
        // Mais on peut ajouter un filtre supplémentaire côté frontend pour s'assurer
        // que seuls les plans payants sont proposés si l'essai est définitivement terminé ou si l'organisation a un plan payant
        const hasUsedTrial = this.organization?.trialPermanentlyExpired || this.organization?.trialExpiresAt;
        const hasPaidPlan = this.currentPlan &&
          ((this.currentPlan.pricePerMonth !== null && this.currentPlan.pricePerMonth !== undefined && this.currentPlan.pricePerMonth > 0) ||
            (this.currentPlan.pricePerRequest !== null && this.currentPlan.pricePerRequest !== undefined && this.currentPlan.pricePerRequest > 0));

        if (hasUsedTrial || hasPaidPlan) {
          // Filtrer pour ne garder que les plans payants (exclure les plans gratuits et d'essai)
          const filteredPlans = plans.filter(plan => {
            // Exclure les plans d'essai
            if (plan.trialPeriodDays && plan.trialPeriodDays > 0) {
              console.log('❌ Plan exclu (essai):', plan.name);
              return false;
            }

            // Exclure les plans gratuits
            const hasPaidMonthlyPrice = plan.pricePerMonth !== null && plan.pricePerMonth !== undefined && plan.pricePerMonth > 0;
            const hasPaidPerRequestPrice = plan.pricePerRequest !== null && plan.pricePerRequest !== undefined && plan.pricePerRequest > 0;
            const isPaidPlan = hasPaidMonthlyPrice || hasPaidPerRequestPrice;

            if (!isPaidPlan) {
              console.log('❌ Plan exclu (gratuit):', plan.name);
            }

            return isPaidPlan;
          });

          console.log('📊 Plans filtrés (payants uniquement):', filteredPlans.length, filteredPlans);
          this.pricingPlans = filteredPlans;
        } else {
          console.log('✅ Tous les plans disponibles (essai non terminé ou pas encore utilisé)');
          this.pricingPlans = plans;
        }
        this.loadingPlans = false;
        if (this.organization?.pricingPlanId) {
          this.updateCurrentPlan(this.organization.pricingPlanId);
        }

        // Si l'essai est terminé, toujours forcer la sélection d'un plan payant
        if (this.organization?.trialPermanentlyExpired) {
          // Vérifier si le plan actuel est un plan payant ET s'il est dans la liste filtrée
          const currentPlanIsPaid = this.currentPlan &&
            ((this.currentPlan.pricePerMonth !== null && this.currentPlan.pricePerMonth !== undefined && this.currentPlan.pricePerMonth > 0) ||
              (this.currentPlan.pricePerRequest !== null && this.currentPlan.pricePerRequest !== undefined && this.currentPlan.pricePerRequest > 0));

          const currentPlanInFilteredList = this.currentPlan && this.currentPlan.id ? this.pricingPlans.some(p => p.id === this.currentPlan!.id) : false;

          // Si le plan actuel n'est pas payant OU n'est pas dans la liste filtrée, sélectionner le premier plan payant disponible
          if ((!currentPlanIsPaid || !currentPlanInFilteredList) && this.pricingPlans.length > 0 && this.pricingPlans[0].id) {
            console.log('🔄 Plan actuel non valide, sélection du premier plan payant:', this.pricingPlans[0].id);
            this.selectedPlanId = this.pricingPlans[0].id;
            this.updateCurrentPlan(this.pricingPlans[0].id);
          } else if (currentPlanIsPaid && currentPlanInFilteredList && this.organization?.pricingPlanId) {
            // Si un plan payant est déjà sélectionné et dans la liste, garder cette sélection
            this.selectedPlanId = this.organization.pricingPlanId;
          } else if (this.pricingPlans.length > 0 && this.pricingPlans[0].id) {
            // Fallback : sélectionner le premier plan payant disponible
            console.log('🔄 Fallback : sélection du premier plan payant:', this.pricingPlans[0].id);
            this.selectedPlanId = this.pricingPlans[0].id;
            this.updateCurrentPlan(this.pricingPlans[0].id);
          } else {
            // Aucun plan payant disponible
            this.selectedPlanId = null;
            this.currentPlan = null;
          }
        } else {
          // Si l'essai n'est pas terminé, garder le plan actuel s'il existe dans la liste
          if (this.organization?.pricingPlanId) {
            const planExists = this.pricingPlans.some(p => p.id === this.organization?.pricingPlanId);
            if (planExists) {
              this.selectedPlanId = this.organization.pricingPlanId;
            } else {
              // Le plan n'existe plus dans la liste, le réinitialiser
              this.selectedPlanId = null;
              this.currentPlan = null;
            }
          }
        }
      },
      error: (err) => {
        console.error('Erreur lors du chargement des plans tarifaires:', err);
        this.loadingPlans = false;
      }
    });
  }

  isPaidPlan(plan?: PricingPlan | null): boolean {
    if (!plan) return false;
    return (plan.pricePerMonth != null && plan.pricePerMonth > 0)
      || (plan.pricePerRequest != null && plan.pricePerRequest > 0);
  }

  getSelectedPlan(): PricingPlan | null {
    if (!this.selectedPlanId) return null;
    const planId = typeof this.selectedPlanId === 'string'
      ? parseInt(this.selectedPlanId, 10)
      : this.selectedPlanId;
    return this.pricingPlans.find(p => p.id === planId) || null;
  }

  requestWireActivationForPlan(plan: PricingPlan, period: BillingPeriod) {
    this.showConfirmModal = false;
    const sym = this.getPlanCurrencySymbol(plan);
    const durationLabel = period === 'ANNUAL' ? '1 an' : '1 mois';
    const price = period === 'ANNUAL' && plan.pricePerYear != null ? plan.pricePerYear : plan.pricePerMonth;
    const priceStr = price != null ? `${price} ${sym}` : '';

    this.transferPlanId = plan.id;
    this.transferBillingPeriod = period;
    this.transferPlanSummary = `${plan.name} — ${durationLabel}${priceStr ? ' (' + priceStr + ')' : ''}`;
    this.transferModalTitle = `Activation par virement — ${durationLabel}`;
    this.transferSubmitLabel = `Demander l'activation pour ${durationLabel}`;
    this.transferDefaultMessage =
      `Demande d'activation par virement bancaire :\n` +
      `- Plan souhaité : ${plan.name}\n` +
      `- Durée : ${durationLabel} (${period})\n` +
      (priceStr ? `- Montant : ${priceStr}\n` : '') +
      `- Entreprise : ${this.organization?.name || ''}`;
    this.showTransferModal = true;
  }

  isOnlinePaymentAvailable(plan?: PricingPlan | null): boolean {
    const isDz = (plan?.currency || '').toUpperCase() === 'DZD'
      || (plan?.marketVersion || '').toUpperCase() === 'DZ'
      || (!plan && this.organization?.marketVersion?.toUpperCase() === 'DZ');
    return isDz ? this.providersStatus.chargilyConfigured : this.providersStatus.stripeConfigured;
  }

  getPlanCurrencySymbol(plan?: PricingPlan | null): string {
    if (plan?.currency) {
      return this.currencyService.getSymbolForCurrency(plan.currency);
    }
    if (this.organization?.marketVersion?.toUpperCase() === 'DZ') {
      return 'DA';
    }
    return this.currentCurrencySymbol || '€';
  }

  private syncCurrencyFromOrganization(org: Organization | null | undefined) {
    if (!org?.marketVersion) return;
    const isDz = org.marketVersion.toUpperCase() === 'DZ';
    this.currentCurrencyCode = isDz ? 'DZD' : 'EUR';
    this.currentCurrencySymbol = this.currencyService.getSymbolForCurrency(this.currentCurrencyCode);
  }

  updateCurrentPlan(planId: number) {
    // S'assurer que planId est un number
    const id = typeof planId === 'string' ? parseInt(planId, 10) : planId;
    const plan = this.pricingPlans.find(p => p.id === id);
    this.currentPlan = plan || null;
  }

  onPlanSelectChange() {
    // Mettre à jour selectedPlanForConfirmation quand le plan sélectionné change
    // Convertir selectedPlanId en number car il peut venir du select HTML comme string
    if (this.selectedPlanId) {
      const planId = typeof this.selectedPlanId === 'string' ? parseInt(this.selectedPlanId, 10) : this.selectedPlanId;
      const selectedPlan = this.pricingPlans.find(p => p.id === planId);
      if (selectedPlan) {
        this.selectedPlanForConfirmation = selectedPlan;
        // S'assurer que selectedPlanId est un number
        this.selectedPlanId = planId;
      }
    } else {
      this.selectedPlanForConfirmation = null;
    }
  }

  openConfirmModal() {
    if (!this.selectedPlanId) {
      if (this.organization?.trialPermanentlyExpired) {
        this.notificationService.error('Veuillez sélectionner un plan payant. Les plans d\'essai ne sont plus disponibles.');
      } else {
        this.notificationService.error('Veuillez sélectionner un plan.');
      }
      return;
    }

    // Convertir selectedPlanId en number car il peut venir du select HTML comme string
    const planId = typeof this.selectedPlanId === 'string' ? parseInt(this.selectedPlanId, 10) : this.selectedPlanId;

    // S'assurer que selectedPlanId est un number
    if (typeof this.selectedPlanId === 'string') {
      this.selectedPlanId = planId;
    }

    console.log('🔍 Recherche du plan avec ID:', planId, 'Type:', typeof planId);
    console.log('📋 Plans disponibles:', this.pricingPlans.map(p => ({ id: p.id, name: p.name, type: typeof p.id })));

    const selectedPlan = this.pricingPlans.find(p => p.id === planId);
    if (!selectedPlan) {
      console.error('❌ Plan sélectionné introuvable dans pricingPlans:', {
        selectedPlanId: this.selectedPlanId,
        planId: planId,
        planIdType: typeof planId,
        plansIds: this.pricingPlans.map(p => ({ id: p.id, type: typeof p.id }))
      });
      // Si le plan n'est pas trouvé, essayer de sélectionner le premier plan payant disponible
      if (this.pricingPlans.length > 0 && this.pricingPlans[0].id) {
        console.log('🔄 Sélection automatique du premier plan payant:', this.pricingPlans[0].id);
        this.selectedPlanId = this.pricingPlans[0].id;
        this.updateCurrentPlan(this.pricingPlans[0].id);
        // Réessayer avec le nouveau plan
        const newSelectedPlan = this.pricingPlans.find(p => p.id === this.selectedPlanId);
        if (newSelectedPlan) {
          this.selectedPlanForConfirmation = newSelectedPlan;
          this.showConfirmModal = true;
          return;
        }
      }
      this.notificationService.error('Plan sélectionné introuvable. Veuillez sélectionner un plan dans la liste.');
      return;
    }

    // Si l'essai est définitivement terminé, forcer le changement même si c'est le même plan (cas où l'ancien plan était gratuit)
    if (this.selectedPlanId === this.organization?.pricingPlanId && !this.organization?.trialPermanentlyExpired) {
      this.notificationService.info('Le plan sélectionné est déjà votre plan actuel.');
      return;
    }

    // Validation : si l'essai est définitivement terminé, vérifier que le plan sélectionné est payant
    if (this.organization?.trialPermanentlyExpired) {
      const isPaidPlan = (selectedPlan.pricePerMonth !== null && selectedPlan.pricePerMonth !== undefined && selectedPlan.pricePerMonth > 0)
        || (selectedPlan.pricePerRequest !== null && selectedPlan.pricePerRequest !== undefined && selectedPlan.pricePerRequest > 0);

      if (!isPaidPlan && (!selectedPlan.trialPeriodDays || selectedPlan.trialPeriodDays <= 0)) {
        // Plan gratuit sans essai - pas autorisé
        this.notificationService.error('Vous devez sélectionner un plan payant. Les plans gratuits ne sont plus disponibles après la fin de l\'essai.');
        return;
      }

      if (selectedPlan.trialPeriodDays && selectedPlan.trialPeriodDays > 0) {
        // Plan d'essai - pas autorisé
        this.notificationService.error('Les plans d\'essai ne sont plus disponibles. Veuillez sélectionner un plan payant.');
        return;
      }
    }

    this.selectedPlanForConfirmation = selectedPlan;
    // S'assurer que selectedPlanId est bien défini
    if (!this.selectedPlanId && selectedPlan.id) {
      this.selectedPlanId = selectedPlan.id;
    }
    console.log('✅ Modal de confirmation ouverte avec plan:', {
      selectedPlanId: this.selectedPlanId,
      selectedPlanForConfirmation: this.selectedPlanForConfirmation
    });
    this.showConfirmModal = true;
  }

  closeConfirmModal() {
    // Toujours permettre de fermer la modal, même si l'essai est terminé
    // L'utilisateur peut toujours revenir en arrière pour choisir un autre plan
    this.showConfirmModal = false;
    // Ne pas réinitialiser selectedPlanForConfirmation pour garder la sélection
  }

  changePricingPlan() {
    console.log('🔄 changePricingPlan() appelé');
    console.log('📋 État actuel:', {
      isChangingPlan: this.isChangingPlan,
      organization: this.organization,
      selectedPlanId: this.selectedPlanId,
      selectedPlanForConfirmation: this.selectedPlanForConfirmation
    });

    if (this.isChangingPlan) {
      console.warn('⚠️ Changement déjà en cours');
      return;
    }

    if (!this.organization) {
      console.error('❌ Aucune organisation trouvée');
      this.notificationService.error('Aucune organisation trouvée. Veuillez rafraîchir la page.');
      return;
    }

    // Utiliser selectedPlanForConfirmation si selectedPlanId n'est pas défini
    let planIdToUse = this.selectedPlanId || this.selectedPlanForConfirmation?.id;

    if (!planIdToUse) {
      console.error('❌ Aucun plan sélectionné');
      this.notificationService.error('Veuillez sélectionner un plan tarifaire.');
      return;
    }

    // Convertir en number si c'est une string (venant du select HTML)
    if (typeof planIdToUse === 'string') {
      planIdToUse = parseInt(planIdToUse, 10);
    }

    // S'assurer que selectedPlanId est défini et est un number
    if (!this.selectedPlanId || typeof this.selectedPlanId === 'string') {
      this.selectedPlanId = planIdToUse;
    }

    this.isChangingPlan = true;
    this.errorMessage = '';

    const isPaidPlan = this.selectedPlanForConfirmation &&
      ((this.selectedPlanForConfirmation.pricePerMonth != null && this.selectedPlanForConfirmation.pricePerMonth > 0) ||
        (this.selectedPlanForConfirmation.pricePerRequest != null && this.selectedPlanForConfirmation.pricePerRequest > 0));

    if (isPaidPlan) {
      this.paymentService.createCheckout({
        pricingPlanId: planIdToUse,
        successUrl: `${window.location.origin}/organization/stats`,
        cancelUrl: `${window.location.origin}/organization/stats`
      }).subscribe({
        next: (response) => {
          this.isChangingPlan = false;
          this.showConfirmModal = false;
          if (response.manualInvoiceFallback || response.url?.startsWith('/')) {
            this.notificationService.info(response.message || 'Activation par virement bancaire requise.');
            this.router.navigateByUrl(response.url || `/organization/quote-requests?mode=virement&planId=${planIdToUse}`);
            return;
          }
          window.location.href = response.url;
        },
        error: (err) => {
          console.error('❌ Erreur lors de la création du checkout:', err);
          const errorMessage = err.error?.message || err.message || 'Une erreur est survenue';
          this.errorMessage = 'Erreur lors du paiement: ' + errorMessage;
          this.isChangingPlan = false;
          this.notificationService.error('Erreur lors du paiement: ' + errorMessage);
        }
      });
    } else {
      // Plan gratuit ou essai → changement direct
      console.log('📤 Plan gratuit, changement direct sans paiement');
      this.pricingPlanService.changeMyOrganizationPricingPlan(planIdToUse).subscribe({
        next: (updatedOrg) => {
          console.log('✅ Changement de plan réussi:', updatedOrg);
          this.organization = updatedOrg;
          this.updateCurrentPlan(updatedOrg.pricingPlanId || 0);
          this.isChangingPlan = false;
          this.selectedPlanForConfirmation = null;
          this.showConfirmModal = false;
          this.notificationService.success('Plan tarifaire changé avec succès');
          this.loadQuota();
          this.loadPricingPlans();
        },
        error: (err) => {
          console.error('❌ Erreur lors du changement de plan:', err);
          const errorMessage = err.error?.message || err.error?.error || err.message || 'Une erreur est survenue';
          this.errorMessage = 'Erreur lors du changement de plan: ' + errorMessage;
          this.isChangingPlan = false;
          this.notificationService.error('Erreur lors du changement de plan: ' + errorMessage);
        }
      });
    }
  }

  isPlanExpired(): boolean {
    const endIso = this.organization?.subscriptionEndDate || this.organization?.monthlyPlanEndDate;
    if (!endIso) return false;
    const todayIso = new Date().toISOString().slice(0, 10);
    return endIso < todayIso;
  }

  isQuotaExhausted(): boolean {
    if (this.isLocalMode()) {
      return this.licenseStatus?.quotaExhausted === true;
    }
    if (!this.quota || this.quota.isUnlimited) return false;
    return (this.quota.remaining ?? 1) <= 0;
  }

  scrollToChangePlan() {
    const el = document.querySelector('.change-plan-section');
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }
  }

  renewCurrentPlan() {
    if (!this.organization?.pricingPlanId) {
      this.notificationService.error('Aucun plan actuel à renouveler.');
      return;
    }
    this.isRenewing = true;
    this.paymentService.createCheckout({
      pricingPlanId: this.organization.pricingPlanId,
      successUrl: `${window.location.origin}/organization/stats`,
      cancelUrl: `${window.location.origin}/organization/stats`
    }).subscribe({
      next: (response) => {
        this.isRenewing = false;
        if (response.manualInvoiceFallback || response.url?.startsWith('/')) {
          this.notificationService.info(response.message || 'Activation par virement bancaire requise.');
          this.router.navigateByUrl(response.url || `/organization/quote-requests?mode=virement&planId=${this.organization?.pricingPlanId}`);
          return;
        }
        window.location.href = response.url;
      },
      error: (err) => {
        const errorMessage = err.error?.message || err.message || 'Une erreur est survenue';
        this.notificationService.error('Erreur lors du renouvellement: ' + errorMessage);
        this.isRenewing = false;
      }
    });
  }

  loadQuota() {
    this.loadingQuota = true;
    this.userService.getMyQuota().subscribe({
      next: (quota) => {
        this.quota = quota;
        this.loadingQuota = false;
        setTimeout(() => {
          this.updateQuotaChart();
        }, 100);
      },
      error: (err) => {
        this.errorMessage = 'Erreur lors du chargement du quota: ' + (err.error?.message || err.message);
        this.loadingQuota = false;
      }
    });
  }

  loadStats() {
    this.loadingStats = true;
    this.errorMessage = '';
    // Pour les statistiques de l'organisation, on calcule à partir des logs d'utilisation
    // qui sont déjà chargés dans loadOrganizationUsageLogs()
    // On recalcule les stats à partir des logs existants
    this.calculateStatsFromLogs();
    this.loadingStats = false;
  }

  private creditsForEndpoint(endpoint: string | null): number {
    if (!endpoint) return 1;
    if (endpoint.includes('positions10')) return 15;
    if (endpoint.includes('positions6'))  return 10;
    if (endpoint.includes('decode-p10'))  return 5;
    if (endpoint.includes('decode'))      return 2;
    return 1;
  }

  private calculateStatsFromLogs() {
    if (!this.organizationUsageLogs || !this.organizationUsageLogs.usageLogs) {
      this.stats = {
        totalRequests: 0,
        totalCredits: 0,
        totalCostUsd: 0,
        totalTokens: 0,
        monthlyRequests: 0,
        recentUsage: []
      };
      return;
    }

    const logs = this.organizationUsageLogs.usageLogs;

    // Utiliser le cycle du plan si disponible, sinon mois calendaire (cohérent avec /api/user/quota)
    let periodStart: Date;
    let periodEnd: Date;
    if (this.organization?.monthlyPlanStartDate && this.organization?.monthlyPlanEndDate) {
      periodStart = new Date(this.organization.monthlyPlanStartDate);
      periodStart.setHours(0, 0, 0, 0);
      periodEnd = new Date(this.organization.monthlyPlanEndDate);
      periodEnd.setHours(23, 59, 59, 999);
    } else {
      const now = new Date();
      periodStart = new Date(now.getFullYear(), now.getMonth(), 1);
      periodEnd = new Date(now.getFullYear(), now.getMonth() + 1, 0, 23, 59, 59, 999);
    }

    const monthlyLogs = logs.filter((log: OrganizationUsageLog) => {
      const logDate = new Date(log.timestamp);
      return logDate >= periodStart && logDate <= periodEnd;
    });
    const monthlyRequests = monthlyLogs.length;

    // Total du cycle actuel (cohérent avec le quota affiché)
    const totalRequests = monthlyRequests;
    const totalCredits = monthlyLogs.reduce((sum: number, log: OrganizationUsageLog) => {
      return sum + this.creditsForEndpoint(log.endpoint);
    }, 0);

    // Calculer le coût total
    const totalCostUsd = logs.reduce((sum: number, log: OrganizationUsageLog) => {
      return sum + (log.totalCostUsd || 0);
    }, 0);

    // Calculer le total des tokens
    const totalTokens = logs.reduce((sum: number, log: OrganizationUsageLog) => {
      return sum + (log.tokensUsed || 0);
    }, 0);

    // Trier les logs par date (plus récent en premier) et prendre les 10 premiers
    const recentLogs = [...logs]
      .sort((a: OrganizationUsageLog, b: OrganizationUsageLog) => {
        return new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime();
      })
      .slice(0, 10)
      .map((log: OrganizationUsageLog) => ({
        id: log.id,
        endpoint: log.endpoint,
        searchTerm: log.searchTerm || 'N/A',
        tokensUsed: log.tokensUsed || 0,
        costUsd: log.totalCostUsd || null,
        timestamp: log.timestamp
      }));

    this.stats = {
      totalRequests,
      totalCredits,
      totalCostUsd,
      totalTokens,
      monthlyRequests,
      recentUsage: recentLogs
    };
  }

  loadOrganizationUsageLogs() {
    this.loadingUsageLogs = true;
    this.organizationAccountService.getOrganizationUsageLogs().subscribe({
      next: (logs) => {
        this.organizationUsageLogs = logs;
        this.loadingUsageLogs = false;
        // Recalculer les stats à partir des nouveaux logs
        this.calculateStatsFromLogs();
      },
      error: (err) => {
        this.errorMessage = 'Erreur lors du chargement des logs d\'utilisation: ' + (err.error?.message || err.message);
        this.loadingUsageLogs = false;
      }
    });
  }

  updateQuotaChart() {
    if (!this.quota || !this.quota.hasOrganization || this.quota.isUnlimited) {
      return;
    }

    const used = this.quota.currentUsage || 0;
    const total = this.quota.monthlyQuota || 1;
    const remaining = Math.max(0, total - used);
    const percentage = this.quota.percentageUsed || 0;

    let usedColor = 'rgba(46, 204, 113, 0.8)';
    if (percentage >= 100) {
      usedColor = 'rgba(231, 76, 60, 0.8)';
    } else if (percentage >= 80) {
      usedColor = 'rgba(243, 156, 18, 0.8)';
    }

    if (this.quotaChart) {
      this.quotaChart.destroy();
    }

    const config: ChartConfiguration = {
      type: 'doughnut',
      data: {
        labels: ['Utilisé', 'Restant'],
        datasets: [{
          data: [used, remaining],
          backgroundColor: [usedColor, 'rgba(189, 195, 199, 0.3)'],
          borderColor: [usedColor, 'rgba(189, 195, 199, 0.5)'],
          borderWidth: 2
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: true,
        plugins: {
          legend: {
            position: 'bottom',
            labels: {
              padding: 15,
              font: { size: 12 }
            }
          },
          tooltip: {
            callbacks: {
              label: (context: any) => {
                const label = context.label || '';
                const value = context.parsed || 0;
                const total = used + remaining;
                const percentage = total > 0 ? ((value / total) * 100).toFixed(1) : '0';
                return `${label}: ${value} crédits (${percentage}%)`;
              }
            }
          }
        }
      }
    };

    // Note: quotaChartRef would need to be added with @ViewChild
    // For now, we'll skip the chart rendering
  }

  formatDate(dateString: string): string {
    if (!dateString) return '';
    const date = new Date(dateString);
    return date.toLocaleDateString('fr-FR', { year: 'numeric', month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit' });
  }

  formatRenewalDate(endDateString: string | null | undefined): string {
    if (!endDateString) return '';
    // La date de fin est incluse, le renouvellement se fait le jour suivant
    const endDate = new Date(endDateString);
    const renewalDate = new Date(endDate);
    renewalDate.setDate(renewalDate.getDate() + 1);
    // Formater seulement le jour et le mois
    return renewalDate.toLocaleDateString('fr-FR', { day: 'numeric', month: 'long' });
  }

  formatCurrency(amount: number): string {
    if (amount == null || isNaN(amount)) return '0.00';

    // Utiliser la devise du marché stockée dans currentCurrencyCode
    // Pour DZD, le symbole est placé après le montant
    if (this.currentCurrencyCode === 'DZD' || this.currentCurrencyCode === 'MAD') {
      return `${amount.toLocaleString('fr-FR', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} ${this.currentCurrencySymbol}`;
    }

    // Pour les autres devises, utiliser Intl.NumberFormat ou le symbole avant
    try {
      return new Intl.NumberFormat('fr-FR', { style: 'currency', currency: this.currentCurrencyCode }).format(amount);
    } catch (e) {
      // Si la devise n'est pas supportée par Intl, utiliser le symbole manuellement
      return `${this.currentCurrencySymbol}${amount.toLocaleString('fr-FR', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
    }
  }

  formatCost(amount: number): string {
    if (amount == null || isNaN(amount)) return '0.00000';
    return new Intl.NumberFormat('fr-FR', {
      minimumFractionDigits: 5,
      maximumFractionDigits: 5
    }).format(amount);
  }

  isAdmin(): boolean {
    return this.authService.hasRole('ADMIN');
  }

  formatNumber(num: number): string {
    if (num == null || isNaN(num)) return '0';
    return new Intl.NumberFormat('fr-FR').format(num);
  }

  truncateSearchTerm(term: string): string {
    if (term.length > 50) {
      return term.substring(0, 47) + '...';
    }
    return term;
  }
}

