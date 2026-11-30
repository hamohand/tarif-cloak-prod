import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';

@Component({
  selector: 'app-payment-cancel',
  standalone: true,
  imports: [CommonModule, RouterLink],
  template: `
    <div class="payment-result-page">
      <div class="payment-card">
        <div class="icon-circle cancel-icon" aria-hidden="true">✕</div>
        <h1>Paiement annulé ou non finalisé</h1>
        <p class="subtitle">
          @if (providerLabel) {
            La transaction {{ providerLabel }} a été interrompue. Aucun montant n'a été débité.
          } @else {
            La transaction a été interrompue. Aucun montant n'a été débité.
          }
        </p>

        <div class="info-box">
          <p>
            Vous pouvez relancer le paiement en ligne (1 mois ou 1 an) ou choisir le règlement par virement bancaire.
            En attendant, les outils gratuits de décodage et de comparaison DZ ↔ UE restent accessibles sans limite.
          </p>
        </div>

        <div class="actions">
          <a routerLink="/choose-plan" class="btn btn-primary">Choisir ou renouveler mon forfait</a>
          <a routerLink="/organization/quote-requests" [queryParams]="{ mode: 'virement' }" class="btn btn-secondary">
            Demander une activation par virement
          </a>
          <a routerLink="/organization/stats" class="btn btn-link">Retour à mon organisation</a>
        </div>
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
      max-width: 600px;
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
    .cancel-icon {
      background: rgba(237, 137, 54, 0.16);
      color: #c05621;
      border: 2px solid rgba(237, 137, 54, 0.45);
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
    .info-box {
      padding: 1rem 1.25rem;
      border-radius: var(--neu-radius-inner, 14px);
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      margin-bottom: 1.75rem;
      font-size: 0.92rem;
      color: var(--neu-text-primary);
    }
    .info-box p {
      margin: 0;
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
      border-radius: var(--neu-radius-inner, 12px);
      text-decoration: none;
      font-weight: 600;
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
export class PaymentCancelComponent implements OnInit {
  private route = inject(ActivatedRoute);
  providerLabel = '';

  ngOnInit(): void {
    const provider = (this.route.snapshot.queryParamMap.get('provider') || '').toLowerCase();
    if (provider === 'chargily') {
      this.providerLabel = 'Chargily Pay (CIB / Edahabia)';
    } else if (provider === 'stripe') {
      this.providerLabel = 'Stripe';
    }
  }
}
