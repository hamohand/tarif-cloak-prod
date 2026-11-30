import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink } from '@angular/router';
import { PricingPlanService, PricingPlan } from '../../core/services/pricing-plan.service';
import { PaymentService, PaymentProvidersStatus } from '../../core/services/payment.service';
import { OrganizationAccountService } from '../../core/services/organization-account.service';
import { CurrencyService, MarketCode } from '../../core/services/currency.service';
import { BillingPeriod } from '../../core/services/quote-request.service';
import { QuoteRequestFormComponent } from '../pricing/quote-request-form.component';

@Component({
  selector: 'app-choose-plan',
  standalone: true,
  imports: [CommonModule, RouterLink, QuoteRequestFormComponent],
  template: `
    <div class="choose-plan-page">
      <div class="choose-plan-container">
        <h1 class="choose-plan-title">Crédits de recherche IA épuisés ou plan expiré</h1>
        <p class="choose-plan-subtitle">Choisissez un plan pour réactiver les recherches assistées par IA.</p>

        <div class="free-tools-banner">
          <div class="free-tools-copy">
            <strong>Les outils gratuits restent accessibles sans limite</strong>
            <p>Continuez à consulter les nomenclatures officielles via le Décodage par code et la Comparaison DZ ↔ UE.</p>
          </div>
          <div class="free-tools-actions">
            <a routerLink="/recherche/decodage/dz/code" class="btn-free-tool">Décodeur par code</a>
            <a routerLink="/recherche/decodage/comparateur/code" class="btn-free-tool">Comparateur DZ ↔ UE</a>
          </div>
        </div>

        @if (loading) {
          <div class="loading">Chargement des plans...</div>
        } @else if (error) {
          <div class="error-message">{{ error }}</div>
        } @else {
          @if (currentPlan) {
            <div class="renew-section">
              <h2>Renouveler votre plan actuel ({{ currentPlan.name }})</h2>
              @if (canPayOnline(currentPlan)) {
                <div class="renew-actions-row">
                  <button class="btn btn-renew" (click)="subscribe(currentPlan, 'MONTHLY')" [disabled]="checkoutLoading">
                    {{ checkoutLoading ? 'Redirection...' : 'Payer 1 mois (' + getOnlineMethodLabel(currentPlan) + ')' }}
                  </button>
                  @if (currentPlan.pricePerYear != null && currentPlan.pricePerYear > 0) {
                    <button class="btn btn-renew-annual" (click)="subscribe(currentPlan, 'ANNUAL')" [disabled]="checkoutLoading">
                      {{ checkoutLoading ? 'Redirection...' : 'Payer 1 an (' + getOnlineMethodLabel(currentPlan) + ')' }}
                    </button>
                  }
                </div>
                <div class="wire-secondary-row">
                  <button type="button" class="btn-wire-link" (click)="openWireTransferModal(currentPlan, 'MONTHLY')" [disabled]="checkoutLoading">
                    Ou activer par virement bancaire (1 mois / 1 an)
                  </button>
                </div>
              } @else {
                <div class="renew-actions-row">
                  <button class="btn btn-renew" (click)="subscribe(currentPlan, 'MONTHLY')" [disabled]="checkoutLoading">
                    Demander l'activation pour 1 mois
                  </button>
                  @if (currentPlan.pricePerYear != null && currentPlan.pricePerYear > 0) {
                    <button class="btn btn-renew-annual" (click)="subscribe(currentPlan, 'ANNUAL')" [disabled]="checkoutLoading">
                      Demander l'activation pour 1 an
                    </button>
                  }
                </div>
              }
            </div>
            <div class="separator">
              <span>ou choisissez un autre plan</span>
            </div>
          }

          <div class="plans-grid">
            @for (plan of paidPlans; track plan.id) {
              <div class="plan-card">
                <h3 class="plan-name">{{ plan.name }}</h3>
                @if (plan.description) {
                  <p class="plan-description">{{ plan.description }}</p>
                }
                <div class="plan-price">
                  @if (plan.pricePerMonth != null) {
                    <span class="price-amount">{{ plan.pricePerMonth | number:'1.0-2' }}</span>
                    <span class="price-currency">{{ getPlanCurrencySymbol(plan) }}</span>
                    <span class="price-period">/mois</span>
                  }
                </div>
                @if (plan.pricePerYear != null && plan.pricePerYear > 0) {
                  <p class="plan-quota">ou {{ plan.pricePerYear | number:'1.0-0' }} {{ getPlanCurrencySymbol(plan) }}/an</p>
                }
                @if (plan.monthlyQuota) {
                  <p class="plan-quota">{{ plan.monthlyQuota | number }} crédits/mois</p>
                }
                @if (plan.features) {
                  <ul class="plan-features">
                    @for (feature of plan.features.split(','); track $index) {
                      <li>{{ feature.trim() }}</li>
                    }
                  </ul>
                }
                @if (canPayOnline(plan)) {
                  <div class="card-actions">
                    <button class="btn btn-subscribe" (click)="subscribe(plan, 'MONTHLY')" [disabled]="checkoutLoading">
                      {{ checkoutLoading ? 'Traitement...' : 'Payer 1 mois (' + getOnlineMethodLabel(plan) + ')' }}
                    </button>
                    @if (plan.pricePerYear != null && plan.pricePerYear > 0) {
                      <button class="btn btn-subscribe-annual" (click)="subscribe(plan, 'ANNUAL')" [disabled]="checkoutLoading">
                        {{ checkoutLoading ? 'Traitement...' : 'Payer 1 an (' + getOnlineMethodLabel(plan) + ')' }}
                      </button>
                    }
                    <button type="button" class="btn-wire-link" (click)="openWireTransferModal(plan, 'MONTHLY')" [disabled]="checkoutLoading">
                      Ou régler par virement bancaire
                    </button>
                  </div>
                } @else {
                  <div class="card-actions">
                    <button class="btn btn-subscribe" (click)="subscribe(plan, 'MONTHLY')" [disabled]="checkoutLoading">
                      Demander l'activation pour 1 mois
                    </button>
                    @if (plan.pricePerYear != null && plan.pricePerYear > 0) {
                      <button class="btn btn-subscribe-annual" (click)="subscribe(plan, 'ANNUAL')" [disabled]="checkoutLoading">
                        Demander l'activation pour 1 an
                      </button>
                    }
                  </div>
                }
              </div>
            }
          </div>
        }
      </div>
    </div>

    <app-quote-request-form
      [showForm]="showTransferModal"
      [modalTitle]="transferModalTitle"
      [submitLabel]="transferSubmitLabel"
      [defaultContactName]="orgName"
      [defaultContactEmail]="orgEmail"
      [defaultMessage]="transferRequestMessage"
      [pricingPlanId]="selectedPlanId"
      [billingPeriod]="selectedBillingPeriod"
      [planSummary]="selectedPlanSummary"
      [marketCode]="orgMarketVersion"
      (formClosed)="showTransferModal = false">
    </app-quote-request-form>
  `,
  styles: [`
    :host {
      display: block;
    }

    .choose-plan-page {
      min-height: 100vh;
      background: var(--neu-bg);
      display: flex;
      align-items: flex-start;
      justify-content: center;
      padding: 3rem 1rem;
    }
    .choose-plan-container {
      max-width: 960px;
      width: 100%;
    }
    .choose-plan-title {
      font-family: var(--font-display);
      font-size: 1.75rem;
      font-weight: 700;
      color: var(--neu-text-heading);
      text-align: center;
      margin-bottom: 0.5rem;
    }
    .choose-plan-subtitle {
      text-align: center;
      color: var(--neu-text-muted);
      margin-bottom: 1.5rem;
    }
    .free-tools-banner {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 1rem;
      padding: 1rem 1.25rem;
      margin-bottom: 1.5rem;
      border-radius: var(--neu-radius-inner);
      background: rgba(16, 185, 129, 0.12);
      border: 1px solid rgba(16, 185, 129, 0.4);
      color: var(--neu-text-heading);
    }
    .free-tools-copy strong {
      display: block;
      color: #047857;
      margin-bottom: 0.25rem;
    }
    .free-tools-copy p {
      margin: 0;
      font-size: 0.88rem;
      color: var(--neu-text-primary);
    }
    .free-tools-actions {
      display: flex;
      gap: 0.5rem;
      flex-wrap: wrap;
    }
    .btn-free-tool {
      padding: 0.55rem 1rem;
      border-radius: 10px;
      background: #10B981;
      color: #ffffff;
      font-weight: 600;
      font-size: 0.88rem;
      text-decoration: none;
      box-shadow: var(--neu-extruded-sm);
    }
    .btn-free-tool:hover { background: #059669; }
    .loading, .error-message {
      text-align: center;
      padding: 2rem;
      color: var(--neu-text-muted);
    }
    .error-message { color: var(--neu-accent-danger); }

    .renew-section {
      text-align: center;
      padding: 1.75rem;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      border-radius: var(--neu-radius-inner);
      margin-bottom: 1.5rem;
    }
    .renew-section h2 {
      font-family: var(--font-display);
      font-size: 1.1rem;
      margin-bottom: 1rem;
      color: var(--neu-accent);
    }
    .renew-actions-row {
      display: flex;
      gap: 0.75rem;
      justify-content: center;
      flex-wrap: wrap;
    }
    .separator {
      text-align: center;
      color: var(--neu-text-muted);
      margin: 1.5rem 0;
      position: relative;
      font-size: 0.9rem;
    }
    .separator::before, .separator::after {
      content: '';
      display: inline-block;
      width: 35%;
      height: 2px;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      vertical-align: middle;
      margin: 0 0.75rem;
      border-radius: 1px;
    }
    .plans-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
      gap: 1.5rem;
    }

    .plan-card {
      background: var(--neu-card-violet, linear-gradient(145deg, #EAE8F8, #DDDAF0));
      box-shadow: var(--neu-extruded);
      border-radius: var(--neu-radius-container);
      padding: 2rem;
      display: flex;
      flex-direction: column;
      gap: 0.75rem;
      transition: transform 0.3s ease, box-shadow 0.3s ease;
    }
    .plan-card:hover {
      transform: translateY(-2px);
      box-shadow: var(--neu-extruded-hover);
      background: var(--neu-card-violet-hover, linear-gradient(145deg, #EFECFB, #E2E0F4));
    }
    .plan-name {
      font-family: var(--font-display);
      font-size: 1.1rem;
      font-weight: 700;
      color: var(--neu-text-heading);
      margin: 0;
    }
    .plan-description {
      font-size: 0.875rem;
      color: var(--neu-text-muted);
      margin: 0;
    }
    .plan-price {
      font-family: var(--font-display);
      font-size: 1.5rem;
      font-weight: 700;
      color: var(--neu-accent);
    }
    .price-amount {
      color: var(--neu-accent);
    }
    .price-currency, .price-period {
      font-size: 0.875rem;
      font-weight: 400;
      color: var(--neu-text-muted);
    }
    .plan-quota {
      font-size: 0.875rem;
      color: var(--neu-text-primary);
      margin: 0;
      padding: 0.5rem 0.75rem;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      border-radius: var(--neu-radius-inner);
      text-align: center;
    }
    .plan-features {
      list-style: none;
      padding: 0;
      margin: 0;
      font-size: 0.8rem;
      color: var(--neu-text-muted);
    }
    .plan-features li::before {
      content: '\\2713  ';
      color: var(--neu-accent-secondary);
      font-weight: 700;
    }

    .card-actions {
      display: flex;
      flex-direction: column;
      gap: 0.6rem;
      margin-top: auto;
    }

    .btn {
      padding: 0.75rem 1.25rem;
      border: none;
      border-radius: var(--neu-radius-inner);
      font-weight: 600;
      cursor: pointer;
      transition: all 0.3s ease;
      min-height: 44px;
    }
    .btn:disabled {
      background: var(--neu-bg);
      color: var(--neu-text-muted);
      box-shadow: var(--neu-inset);
      cursor: not-allowed;
    }
    .btn-renew, .btn-subscribe {
      background: var(--neu-accent);
      color: #0B0F19;
      font-weight: 700;
      box-shadow: var(--neu-extruded-sm);
    }
    .btn-renew-annual, .btn-subscribe-annual {
      background: var(--neu-bg);
      color: var(--neu-accent);
      box-shadow: var(--neu-extruded-sm);
      border: 1px solid rgba(108, 99, 255, 0.3);
    }
    .btn-renew:hover:not(:disabled),
    .btn-subscribe:hover:not(:disabled),
    .btn-renew-annual:hover:not(:disabled),
    .btn-subscribe-annual:hover:not(:disabled) {
      transform: translateY(-1px);
      box-shadow: var(--neu-extruded-hover);
    }
    .wire-secondary-row {
      margin-top: 0.75rem;
    }
    .btn-wire-link {
      background: transparent;
      border: none;
      color: var(--neu-text-muted);
      text-decoration: underline;
      font-size: 0.85rem;
      cursor: pointer;
      padding: 0.25rem 0.5rem;
    }
    .btn-wire-link:hover:not(:disabled) {
      color: var(--neu-accent);
    }

    @media (max-width: 768px) {
      .choose-plan-page {
        padding: 2rem 1rem;
      }
      .plans-grid {
        grid-template-columns: 1fr;
      }
      .separator::before, .separator::after {
        width: 25%;
      }
    }
  `]
})
export class ChoosePlanComponent implements OnInit {
  private pricingPlanService = inject(PricingPlanService);
  private paymentService = inject(PaymentService);
  private orgAccountService = inject(OrganizationAccountService);
  private currencyService = inject(CurrencyService);

  paidPlans: PricingPlan[] = [];
  currentPlan: PricingPlan | null = null;
  orgMarketVersion: MarketCode = this.currencyService.getSelectedMarket();
  orgName = '';
  orgEmail = '';
  orgCountry = '';
  providersStatus: PaymentProvidersStatus = { chargilyConfigured: false, stripeConfigured: false };
  showTransferModal = false;
  transferModalTitle = 'Activation par virement bancaire';
  transferSubmitLabel = 'Envoyer la demande';
  transferRequestMessage = '';
  selectedPlanId: number | null = null;
  selectedBillingPeriod: BillingPeriod | null = null;
  selectedPlanSummary = '';
  loading = true;
  checkoutLoading = false;
  error: string | null = null;

  ngOnInit() {
    this.paymentService.getProvidersStatus().subscribe(status => {
      this.providersStatus = status;
    });
    this.loadData();
  }

  canPayOnline(plan: PricingPlan): boolean {
    const isDz = (plan.currency || '').toUpperCase() === 'DZD'
      || (plan.marketVersion || '').toUpperCase() === 'DZ'
      || this.orgMarketVersion === 'DZ';
    return isDz ? this.providersStatus.chargilyConfigured : this.providersStatus.stripeConfigured;
  }

  getOnlineMethodLabel(plan: PricingPlan): string {
    const isDz = (plan.currency || '').toUpperCase() === 'DZD'
      || (plan.marketVersion || '').toUpperCase() === 'DZ'
      || this.orgMarketVersion === 'DZ';
    return isDz ? 'CIB / Edahabia' : 'Carte bancaire';
  }

  getPlanCurrencySymbol(plan: PricingPlan): string {
    return this.currencyService.getSymbolForCurrency(
      plan.currency || (this.orgMarketVersion === 'DZ' ? 'DZD' : 'EUR')
    );
  }

  private loadData() {
    this.loading = true;
    this.orgAccountService.getMyOrganization().subscribe({
      next: org => {
        this.orgName = org.name || '';
        this.orgEmail = org.email || '';
        this.orgCountry = org.country || '';
        const market: MarketCode = org.marketVersion?.toUpperCase() === 'DZ' ? 'DZ'
          : (org.marketVersion ? 'DEFAULT' : this.currencyService.getSelectedMarket());
        this.orgMarketVersion = market;
        this.loadPlansForMarket(market, org.pricingPlanId ?? null);
      },
      error: () => { this.loadPlansForMarket(this.orgMarketVersion, null); }
    });
  }

  private loadPlansForMarket(market: MarketCode, orgPlanId: number | null) {
    this.pricingPlanService.getActivePricingPlans(market).subscribe({
      next: plans => {
        this.paidPlans = plans.filter(p => p.pricePerMonth != null && p.pricePerMonth > 0);
        if (orgPlanId) {
          const current = plans.find(p => p.id === orgPlanId);
          if (current && current.pricePerMonth != null && current.pricePerMonth > 0) {
            this.currentPlan = current;
          }
        }
        this.loading = false;
      },
      error: () => {
        this.error = 'Impossible de charger les plans. Veuillez réessayer.';
        this.loading = false;
      }
    });
  }

  subscribe(plan: PricingPlan, billingPeriod: BillingPeriod = 'MONTHLY') {
    if (!this.canPayOnline(plan)) {
      this.openWireTransferModal(plan, billingPeriod);
      return;
    }
    this.checkoutLoading = true;
    this.error = null;
    this.paymentService.createCheckout({ pricingPlanId: plan.id, billingPeriod }).subscribe({
      next: session => {
        this.checkoutLoading = false;
        if (session.manualInvoiceFallback) {
          this.openWireTransferModal(plan, billingPeriod);
          return;
        }
        if (session.url) {
          window.location.href = session.url;
        } else {
          this.error = 'Impossible de créer la session de paiement.';
        }
      },
      error: (err) => {
        this.checkoutLoading = false;
        this.error = err.error?.message || 'Erreur lors de la création du paiement. Veuillez réessayer.';
      }
    });
  }

  openWireTransferModal(plan: PricingPlan, period: BillingPeriod) {
    const sym = this.getPlanCurrencySymbol(plan);
    const durationLabel = period === 'ANNUAL' ? '1 an' : '1 mois';
    const price = period === 'ANNUAL' && plan.pricePerYear != null ? plan.pricePerYear : plan.pricePerMonth;
    const priceStr = price != null ? `${price} ${sym}` : '';

    this.selectedPlanId = plan.id;
    this.selectedBillingPeriod = period;
    this.selectedPlanSummary = `${plan.name} — ${durationLabel}${priceStr ? ' (' + priceStr + ')' : ''}`;
    this.transferModalTitle = `Activation par virement — ${durationLabel}`;
    this.transferSubmitLabel = `Demander l'activation pour ${durationLabel}`;
    this.transferRequestMessage =
      `Demande d'activation par virement bancaire :\n` +
      `- Plan souhaité : ${plan.name || '#' + plan.id}\n` +
      `- Durée : ${durationLabel} (${period})\n` +
      (priceStr ? `- Montant : ${priceStr}\n` : '') +
      `- Entreprise : ${this.orgName} (${this.orgCountry})`;
    this.showTransferModal = true;
  }
}
