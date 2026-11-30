import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Subject, Subscription, timer } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
import { AuthService } from '../../core/services/auth.service';
import { OrganizationCreditsService } from '../../core/services/organization-credits.service';
import { PaymentConfirmationStatus, PaymentService } from '../../core/services/payment.service';

@Component({
  selector: 'app-payment-success',
  standalone: true,
  imports: [CommonModule, RouterLink],
  template: `
    <div class="payment-result-page">
      <div class="payment-card">
        @if (!isAuthenticated) {
          <div class="icon-circle pending-icon" aria-hidden="true">✓</div>
          <h1>Paiement enregistré</h1>
          <p class="subtitle">
            Votre session doit être reconnectée pour afficher le récapitulatif de votre forfait.
          </p>
          <div class="actions">
            <a routerLink="/auth/login" class="btn btn-primary">Se connecter</a>
            <a routerLink="/pricing" class="btn btn-link">Voir les tarifs</a>
          </div>
        } @else if (loading && !status) {
          <div class="icon-circle pending-icon" aria-hidden="true">⏳</div>
          <h1>Confirmation de votre paiement en cours…</h1>
          <p class="subtitle">
            Nous vérifions la validation finale auprès de {{ providerLabel || 'la passerelle de paiement' }}.
          </p>
        } @else if (status?.paymentConfirmed) {
          <div class="icon-circle success-icon" aria-hidden="true">✓</div>
          <h1>Paiement confirmé</h1>
          <p class="subtitle">
            Merci ! Votre règlement {{ providerLabel ? '(' + providerLabel + ')' : '' }} a bien été validé et votre compte est actif.
          </p>

          <div class="summary-grid">
            @if (status?.pricingPlanName) {
              <div class="summary-row">
                <span>Forfait activé</span>
                <strong>{{ status?.pricingPlanName }}</strong>
              </div>
            }
            @if (status?.billingPeriod) {
              <div class="summary-row">
                <span>Durée</span>
                <strong>{{ status?.billingPeriod === 'ANNUAL' ? '1 an (sans reconduction automatique)' : '1 mois (sans reconduction automatique)' }}</strong>
              </div>
            }
            @if (status?.subscriptionStartDate && status?.subscriptionEndDate) {
              <div class="summary-row">
                <span>Période active</span>
                <strong>du {{ formatDate(status?.subscriptionStartDate) }} au {{ formatDate(status?.subscriptionEndDate) }} inclus</strong>
              </div>
            }
            @if (status?.monthlyQuota != null) {
              <div class="summary-row">
                <span>Quota mensuel IA</span>
                <strong>{{ status?.monthlyQuota | number }} crédits/mois</strong>
              </div>
            }
            @if (status?.latestPayment) {
              <div class="summary-row">
                <span>Montant réglé</span>
                <strong>{{ status?.latestPayment?.amount | number:'1.0-2' }} {{ status?.latestPayment?.currency }}</strong>
              </div>
            }
          </div>

          <div class="actions">
            <a routerLink="/organization/stats" class="btn btn-primary">Accéder à mon organisation</a>
            @if (status?.latestPayment?.invoiceId) {
              <a [routerLink]="['/organization/invoices', status?.latestPayment?.invoiceId]" class="btn btn-secondary">
                Voir ma facture acquittée
              </a>
            } @else {
              <a routerLink="/organization/invoices" class="btn btn-secondary">Consulter mes factures</a>
            }
            <a routerLink="/recherche" class="btn btn-link">Lancer une recherche tarifaire</a>
          </div>
        } @else {
          <div class="icon-circle pending-icon" aria-hidden="true">⏳</div>
          <h1>Validation en cours</h1>
          <p class="subtitle">
            Votre paiement a été reçu par {{ providerLabel || 'le prestataire' }} et la confirmation asynchrone est en cours de finalisation.
            @if (pollCount > 0 && pollCount < maxPolls) {
              <span> Vérification automatique en cours…</span>
            }
          </p>
          @if (errorMessage) {
            <p class="error-text">{{ errorMessage }}</p>
          }
          <div class="actions">
            <button type="button" class="btn btn-primary" (click)="refreshNow()">Actualiser le statut</button>
            <a routerLink="/organization/stats" class="btn btn-secondary">Aller à mon tableau de bord</a>
          </div>
        }
      </div>
    </div>
  `,
  styles: [`
    :host {
      display: block;
      background: var(--neu-bg, #E0E5EC);
      min-height: 80vh;
    }
    .payment-result-page {
      display: flex;
      justify-content: center;
      align-items: center;
      padding: 3rem 1rem;
    }
    .payment-card {
      max-width: 620px;
      width: 100%;
      background: var(--neu-card-bg, #fff);
      border-radius: var(--neu-radius-container, 24px);
      box-shadow: var(--neu-extruded);
      padding: 2.5rem 2rem;
      text-align: center;
    }
    .icon-circle {
      width: 68px;
      height: 68px;
      border-radius: 50%;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      font-size: 2rem;
      font-weight: 700;
      margin-bottom: 1.25rem;
    }
    .success-icon {
      background: rgba(16, 185, 129, 0.16);
      color: #047857;
      border: 2px solid rgba(16, 185, 129, 0.45);
    }
    .pending-icon {
      background: rgba(108, 99, 255, 0.14);
      color: var(--neu-accent, #6C63FF);
      border: 2px solid rgba(108, 99, 255, 0.35);
    }
    h1 {
      font-family: var(--font-display);
      font-size: 1.6rem;
      color: var(--neu-text-heading);
      margin: 0 0 0.75rem;
    }
    .subtitle {
      color: var(--neu-text-muted);
      margin: 0 0 1.5rem;
    }
    .summary-grid {
      text-align: left;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      border-radius: var(--neu-radius-inner, 14px);
      padding: 1rem 1.25rem;
      margin-bottom: 1.75rem;
      display: flex;
      flex-direction: column;
      gap: 0.65rem;
    }
    .summary-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
      font-size: 0.92rem;
      border-bottom: 1px solid rgba(148, 163, 184, 0.2);
      padding-bottom: 0.5rem;
    }
    .summary-row:last-child {
      border-bottom: none;
      padding-bottom: 0;
    }
    .summary-row span {
      color: var(--neu-text-muted);
    }
    .summary-row strong {
      color: var(--neu-text-heading);
      text-align: right;
    }
    .error-text {
      color: var(--neu-accent-danger, #E53E3E);
      font-size: 0.9rem;
      margin-bottom: 1rem;
    }
    .actions {
      display: flex;
      flex-direction: column;
      gap: 0.75rem;
    }
    .btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      padding: 0.8rem 1.25rem;
      border: none;
      border-radius: var(--neu-radius-inner, 12px);
      text-decoration: none;
      font-weight: 600;
      cursor: pointer;
      min-height: 44px;
    }
    .btn-primary {
      background: var(--neu-accent, #6C63FF);
      color: #0B0F19;
      font-weight: 700;
      box-shadow: var(--neu-extruded-sm);
    }
    .btn-secondary {
      background: var(--neu-bg);
      color: var(--neu-accent, #6C63FF);
      border: 1px solid rgba(108, 99, 255, 0.3);
      box-shadow: var(--neu-extruded-sm);
    }
    .btn-link {
      color: var(--neu-text-muted);
      font-size: 0.92rem;
    }
  `]
})
export class PaymentSuccessComponent implements OnInit, OnDestroy {
  private route = inject(ActivatedRoute);
  private authService = inject(AuthService);
  private paymentService = inject(PaymentService);
  private orgCredits = inject(OrganizationCreditsService);
  private readonly destroy$ = new Subject<void>();
  private pollSub?: Subscription;

  sessionId: string | null = null;
  providerLabel = '';
  isAuthenticated = false;
  loading = true;
  status: PaymentConfirmationStatus | null = null;
  errorMessage = '';
  pollCount = 0;
  readonly maxPolls = 6;

  ngOnInit(): void {
    const qp = this.route.snapshot.queryParamMap;
    this.sessionId = qp.get('session_id');
    const provider = (qp.get('provider') || '').toLowerCase();
    if (provider === 'chargily') {
      this.providerLabel = 'Chargily Pay (CIB / Edahabia)';
    } else if (provider === 'stripe') {
      this.providerLabel = 'Stripe';
    }

    this.authService.isAuthenticated().pipe(takeUntil(this.destroy$)).subscribe(isAuth => {
      this.isAuthenticated = isAuth;
      if (isAuth) {
        this.pollCount = 0;
        this.fetchStatus();
      } else {
        this.loading = false;
      }
    });
  }

  ngOnDestroy(): void {
    this.pollSub?.unsubscribe();
    this.destroy$.next();
    this.destroy$.complete();
  }

  refreshNow(): void {
    this.pollCount = 0;
    this.fetchStatus();
  }

  private fetchStatus(): void {
    this.loading = true;
    this.errorMessage = '';
    this.paymentService.getConfirmationStatus(this.sessionId).pipe(takeUntil(this.destroy$)).subscribe({
      next: res => {
        this.status = res;
        this.loading = false;
        this.orgCredits.refreshNow();
        if (!res.paymentConfirmed && this.pollCount < this.maxPolls) {
          this.scheduleNextPoll();
        }
      },
      error: err => {
        this.loading = false;
        this.errorMessage = err.error?.message || 'Impossible de récupérer le statut du paiement.';
      }
    });
  }

  private scheduleNextPoll(): void {
    this.pollSub?.unsubscribe();
    this.pollCount++;
    this.pollSub = timer(2000).pipe(takeUntil(this.destroy$)).subscribe(() => {
      this.fetchStatus();
    });
  }

  formatDate(dateIso?: string | null): string {
    if (!dateIso) return '-';
    const parts = dateIso.split('-');
    if (parts.length === 3) {
      return `${parts[2]}/${parts[1]}/${parts[0]}`;
    }
    return dateIso;
  }
}
