import { Component, EventEmitter, Input, OnChanges, OnInit, Output, SimpleChanges, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { BillingPeriod, CreateQuoteRequestDto, QuoteRequestDto, QuoteRequestService } from '../../core/services/quote-request.service';
import { PaymentService, WireTransferInfo, WireTransferMarketDetails } from '../../core/services/payment.service';

@Component({
  selector: 'app-quote-request-form',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule],
  template: `
    <div class="quote-form-container" *ngIf="showForm">
      <div class="quote-form-card">
        <div class="quote-form-header">
          <h2>{{ modalTitle }}</h2>
          <button type="button" class="close-btn" (click)="close()" aria-label="Fermer">×</button>
        </div>

        @if (createdRequest && createdRequest.paymentReference) {
          <div class="activation-confirmation">
            <div class="confirmation-badge">Demande enregistrée</div>
            @if (planSummary) {
              <p class="plan-summary-line">{{ planSummary }}</p>
            }
            <div class="reference-box">
              <span class="reference-label">Référence de virement à indiquer :</span>
              <div class="reference-row">
                <strong class="reference-code">{{ createdRequest.paymentReference }}</strong>
                <button type="button" class="btn-copy" (click)="copyReference(createdRequest.paymentReference!)">
                  {{ copiedRef ? 'Copié' : 'Copier' }}
                </button>
              </div>
            </div>

            @if (activeBankDetails && activeBankDetails.configured) {
              <div class="bank-details-box">
                <h4>Coordonnées bancaires pour le virement</h4>
                @if (activeBankDetails.accountHolder) {
                  <p><strong>Titulaire :</strong> {{ activeBankDetails.accountHolder }}</p>
                }
                @if (activeBankDetails.bankName) {
                  <p><strong>Banque :</strong> {{ activeBankDetails.bankName }}</p>
                }
                @if (activeBankDetails.rib) {
                  <p><strong>RIB :</strong> {{ activeBankDetails.rib }}</p>
                }
                @if (activeBankDetails.ccp) {
                  <p><strong>CCP :</strong> {{ activeBankDetails.ccp }}</p>
                }
                @if (activeBankDetails.iban) {
                  <p><strong>IBAN :</strong> {{ activeBankDetails.iban }}</p>
                }
                @if (activeBankDetails.bic) {
                  <p><strong>BIC / SWIFT :</strong> {{ activeBankDetails.bic }}</p>
                }
                @if (activeBankDetails.instructions) {
                  <p class="bank-instructions">{{ activeBankDetails.instructions }}</p>
                }
              </div>
            } @else {
              <p class="bank-email-note">
                Nos coordonnées bancaires (RIB / IBAN) vous seront transmises par email pour finaliser votre virement avec la référence ci-dessus.
              </p>
            }

            <p class="activation-next-note">
              Votre plan sera activé dès réception de votre virement et vous recevrez un email de confirmation avec les dates exactes de validité.
            </p>

            <div class="form-actions">
              <button type="button" class="btn btn-primary" (click)="close()">Fermer</button>
            </div>
          </div>
        } @else {
          <form [formGroup]="quoteForm" (ngSubmit)="onSubmit()" class="quote-form">
            @if (planSummary) {
              <div class="selected-plan-banner">
                <strong>Formule demandée :</strong> {{ planSummary }}
              </div>
            }

            <div class="form-group">
              <label for="contactName">Nom du contact *</label>
              <input
                id="contactName"
                type="text"
                formControlName="contactName"
                class="form-control"
                [class.error]="isFieldInvalid('contactName')"
                placeholder="Votre nom complet">
              <div class="error-message" *ngIf="isFieldInvalid('contactName')">
                {{ getErrorMessage('contactName') }}
              </div>
            </div>

            <div class="form-group">
              <label for="contactEmail">Email du contact *</label>
              <input
                id="contactEmail"
                type="email"
                formControlName="contactEmail"
                class="form-control"
                [class.error]="isFieldInvalid('contactEmail')"
                placeholder="votre.email@exemple.com">
              <div class="error-message" *ngIf="isFieldInvalid('contactEmail')">
                {{ getErrorMessage('contactEmail') }}
              </div>
            </div>

            <div class="form-group">
              <label for="message">Message (optionnel)</label>
              <textarea
                id="message"
                rows="5"
                formControlName="message"
                class="form-control"
                placeholder="Précisez vos informations complémentaires (référence interne, remarque...)"></textarea>
            </div>

            <div class="form-actions">
              <button type="button" class="btn btn-secondary" (click)="close()">
                Annuler
              </button>
              <button type="submit" class="btn btn-primary" [disabled]="quoteForm.invalid || isSubmitting">
                <span *ngIf="isSubmitting">Envoi en cours...</span>
                <span *ngIf="!isSubmitting">{{ submitLabel }}</span>
              </button>
            </div>

            <div class="error-message" *ngIf="errorMessage">
              {{ errorMessage }}
            </div>

            <div class="success-message" *ngIf="successMessage">
              {{ successMessage }}
            </div>
          </form>
        }
      </div>
    </div>
  `,
  styles: [`
    :host {
      --neu-bg: var(--neu-bg, #E0E5EC);
      --neu-extruded: var(--neu-extruded, 9px 9px 16px rgba(163,177,198,0.6), -9px -9px 16px rgba(255,255,255,0.5));
      --neu-extruded-hover: var(--neu-extruded-hover, 12px 12px 20px rgba(163,177,198,0.7), -12px -12px 20px rgba(255,255,255,0.6));
      --neu-extruded-sm: var(--neu-extruded-sm, 5px 5px 10px rgba(163,177,198,0.5), -5px -5px 10px rgba(255,255,255,0.4));
      --neu-inset: var(--neu-inset, inset 4px 4px 8px rgba(163,177,198,0.5), inset -4px -4px 8px rgba(255,255,255,0.4));
      --neu-inset-deep: var(--neu-inset-deep, inset 6px 6px 12px rgba(163,177,198,0.6), inset -6px -6px 12px rgba(255,255,255,0.5));
      --neu-radius-container: var(--neu-radius-container, 32px);
      --neu-radius-inner: var(--neu-radius-inner, 12px);
      --neu-accent: var(--neu-accent, #6C63FF);
      --neu-accent-secondary: var(--neu-accent-secondary, #38B2AC);
      --neu-accent-danger: var(--neu-accent-danger, #E53E3E);
      --neu-text-primary: var(--neu-text-primary, #3D4852);
      --neu-text-muted: var(--neu-text-muted, #6B7280);
      --neu-text-heading: var(--neu-text-heading, #2D3748);
      --font-display: var(--font-display, 'Plus Jakarta Sans', sans-serif);
    }

    .quote-form-container {
      position: fixed;
      top: 0;
      left: 0;
      right: 0;
      bottom: 0;
      background: rgba(163, 177, 198, 0.4);
      backdrop-filter: blur(8px);
      -webkit-backdrop-filter: blur(8px);
      display: flex;
      justify-content: center;
      align-items: center;
      z-index: 1000;
      padding: 1rem;
    }

    .quote-form-card {
      background: var(--neu-card-bg, linear-gradient(145deg, #E8ECF2, #D8DDE4));
      border-radius: var(--neu-radius-container);
      box-shadow: var(--neu-extruded-hover);
      max-width: 600px;
      width: 100%;
      max-height: 90vh;
      overflow-y: auto;
    }

    .quote-form-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 1.5rem 2rem;
    }

    .quote-form-header h2 {
      margin: 0;
      color: var(--neu-text-heading);
      font-family: var(--font-display);
      font-size: 1.35rem;
    }

    .close-btn {
      background: var(--neu-bg);
      border: none;
      font-size: 1.5rem;
      color: var(--neu-text-muted);
      cursor: pointer;
      padding: 0;
      width: 44px;
      height: 44px;
      display: flex;
      align-items: center;
      justify-content: center;
      border-radius: 50%;
      box-shadow: var(--neu-extruded-sm);
      transition: all 0.2s;
    }

    .close-btn:hover {
      box-shadow: var(--neu-inset);
      color: var(--neu-text-heading);
    }

    .quote-form, .activation-confirmation {
      padding: 0.75rem 2rem 2rem;
    }

    .selected-plan-banner {
      padding: 0.85rem 1rem;
      margin-bottom: 1.25rem;
      border-radius: var(--neu-radius-inner);
      background: rgba(108, 99, 255, 0.1);
      border-left: 4px solid var(--neu-accent);
      color: var(--neu-text-heading);
      font-size: 0.95rem;
    }

    .confirmation-badge {
      display: inline-block;
      padding: 0.35rem 0.9rem;
      border-radius: 999px;
      background: rgba(56, 178, 172, 0.15);
      color: #0F766E;
      font-weight: 700;
      font-size: 0.85rem;
      margin-bottom: 0.85rem;
    }

    .plan-summary-line {
      font-weight: 600;
      color: var(--neu-text-heading);
      margin: 0 0 1rem;
    }

    .reference-box {
      padding: 1rem 1.25rem;
      border-radius: var(--neu-radius-inner);
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      margin-bottom: 1rem;
    }

    .reference-label {
      display: block;
      font-size: 0.85rem;
      color: var(--neu-text-muted);
      margin-bottom: 0.4rem;
    }

    .reference-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .reference-code {
      font-size: 1.25rem;
      color: var(--neu-accent);
      letter-spacing: 0.04em;
    }

    .btn-copy {
      padding: 0.4rem 0.9rem;
      border: none;
      border-radius: 8px;
      background: var(--neu-bg);
      box-shadow: var(--neu-extruded-sm);
      color: var(--neu-text-heading);
      font-weight: 600;
      cursor: pointer;
    }

    .bank-details-box {
      padding: 1rem 1.25rem;
      border-radius: var(--neu-radius-inner);
      background: var(--neu-bg);
      box-shadow: var(--neu-extruded-sm);
      margin-bottom: 1rem;
      font-size: 0.9rem;
      color: var(--neu-text-primary);
    }

    .bank-details-box h4 {
      margin: 0 0 0.6rem;
      color: var(--neu-text-heading);
      font-size: 0.95rem;
    }

    .bank-details-box p {
      margin: 0.25rem 0;
      word-break: break-word;
    }

    .bank-instructions {
      margin-top: 0.5rem !important;
      color: var(--neu-text-muted);
      font-style: italic;
    }

    .bank-email-note, .activation-next-note {
      font-size: 0.92rem;
      color: var(--neu-text-primary);
      line-height: 1.5;
      margin: 0.5rem 0 0.75rem;
    }

    .form-group {
      margin-bottom: 1.25rem;
    }

    label {
      display: block;
      margin-bottom: 0.5rem;
      color: var(--neu-text-primary);
      font-weight: 500;
    }

    .form-control {
      width: 100%;
      padding: 0.75rem 1rem;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      border: none;
      border-radius: var(--neu-radius-inner);
      font-size: 1rem;
      color: var(--neu-text-primary);
      transition: box-shadow 0.3s;
      box-sizing: border-box;
      min-height: 44px;
    }

    .form-control:focus {
      outline: none;
      box-shadow: var(--neu-inset-deep), 0 0 0 2px rgba(108, 99, 255, 0.3);
    }

    .form-control.error {
      box-shadow: var(--neu-inset-deep), 0 0 0 2px rgba(229, 62, 62, 0.3);
    }

    textarea.form-control {
      resize: vertical;
      font-family: inherit;
    }

    .error-message {
      color: var(--neu-accent-danger);
      font-size: 0.875rem;
      margin-top: 0.25rem;
    }

    .success-message {
      color: var(--neu-accent-secondary);
      font-size: 0.95rem;
      padding: 1rem;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      border-radius: var(--neu-radius-inner);
      margin-top: 1rem;
    }

    .form-actions {
      display: flex;
      gap: 1rem;
      justify-content: flex-end;
      margin-top: 1.5rem;
    }

    .btn {
      padding: 0.75rem 1.5rem;
      border: none;
      border-radius: var(--neu-radius-inner);
      font-size: 1rem;
      font-weight: 600;
      cursor: pointer;
      transition: all 0.3s;
      min-height: 44px;
    }

    .btn-primary {
      background: var(--neu-accent);
      color: white;
      box-shadow: var(--neu-extruded-sm);
    }

    .btn-primary:hover:not(:disabled) {
      transform: translateY(-1px);
      box-shadow: var(--neu-extruded-hover);
    }

    .btn-primary:disabled {
      background: var(--neu-bg);
      color: var(--neu-text-muted);
      box-shadow: var(--neu-inset);
      cursor: not-allowed;
    }

    .btn-secondary {
      background: var(--neu-bg);
      color: var(--neu-accent);
      box-shadow: var(--neu-extruded-sm);
    }

    @media (max-width: 768px) {
      .quote-form-card {
        max-width: 100%;
        border-radius: var(--neu-radius-inner);
      }

      .form-actions {
        flex-direction: column;
      }

      .btn {
        width: 100%;
      }
    }
  `]
})
export class QuoteRequestFormComponent implements OnInit, OnChanges {
  @Input() showForm = false;
  @Input() modalTitle = 'Demander un devis personnalisé';
  @Input() submitLabel = 'Envoyer la demande';
  @Input() defaultContactName = '';
  @Input() defaultContactEmail = '';
  @Input() defaultMessage = '';
  @Input() pricingPlanId?: number | null;
  @Input() billingPeriod?: BillingPeriod | null;
  @Input() planSummary = '';
  @Input() marketCode?: 'DZ' | 'DEFAULT';
  @Output() formClosed = new EventEmitter<void>();
  @Output() quoteSubmitted = new EventEmitter<QuoteRequestDto>();

  private quoteRequestService = inject(QuoteRequestService);
  private paymentService = inject(PaymentService);
  private fb = inject(FormBuilder);

  quoteForm!: FormGroup;
  isSubmitting = false;
  errorMessage = '';
  successMessage = '';
  createdRequest: QuoteRequestDto | null = null;
  wireTransferInfo: WireTransferInfo | null = null;
  copiedRef = false;

  get activeBankDetails(): WireTransferMarketDetails | null {
    if (!this.wireTransferInfo) return null;
    const isDz = this.marketCode === 'DZ' || this.createdRequest?.currency?.toUpperCase() === 'DZD';
    return isDz ? this.wireTransferInfo.dz : this.wireTransferInfo.eu;
  }

  ngOnInit() {
    this.quoteForm = this.fb.group({
      contactName: [this.defaultContactName || '', [Validators.required, Validators.minLength(2)]],
      contactEmail: [this.defaultContactEmail || '', [Validators.required, Validators.email]],
      message: [this.defaultMessage || '']
    });
    this.paymentService.getWireTransferInfo().subscribe(info => {
      this.wireTransferInfo = info;
    });
  }

  ngOnChanges(changes: SimpleChanges) {
    if (changes['showForm']?.currentValue === true) {
      this.createdRequest = null;
      this.errorMessage = '';
      this.successMessage = '';
      this.copiedRef = false;
    }
    if (!this.quoteForm) {
      return;
    }
    if (changes['showForm']?.currentValue === true || changes['defaultContactName'] || changes['defaultContactEmail'] || changes['defaultMessage']) {
      this.applyDefaults(!!changes['defaultMessage'] || changes['showForm']?.currentValue === true);
    }
  }

  private applyDefaults(overwriteMessage: boolean) {
    const patch: Record<string, string> = {};
    if (this.defaultContactName && !this.quoteForm.get('contactName')?.value) {
      patch['contactName'] = this.defaultContactName;
    }
    if (this.defaultContactEmail && !this.quoteForm.get('contactEmail')?.value) {
      patch['contactEmail'] = this.defaultContactEmail;
    }
    if (this.defaultMessage !== undefined && (overwriteMessage || !this.quoteForm.get('message')?.value)) {
      patch['message'] = this.defaultMessage;
    }
    if (Object.keys(patch).length > 0) {
      this.quoteForm.patchValue(patch);
    }
  }

  isFieldInvalid(fieldName: string): boolean {
    const field = this.quoteForm.get(fieldName);
    return !!(field && field.invalid && (field.dirty || field.touched));
  }

  getErrorMessage(fieldName: string): string {
    const field = this.quoteForm.get(fieldName);
    if (!field || !field.errors) return '';

    if (field.errors['required']) {
      return 'Ce champ est requis';
    }
    if (field.errors['email']) {
      return 'Email invalide';
    }
    if (field.errors['minlength']) {
      return `Minimum ${field.errors['minlength'].requiredLength} caractères`;
    }
    return 'Champ invalide';
  }

  copyReference(ref: string) {
    if (navigator?.clipboard) {
      navigator.clipboard.writeText(ref).then(() => {
        this.copiedRef = true;
      }).catch(() => {});
    }
  }

  onSubmit() {
    if (this.quoteForm.invalid) {
      return;
    }

    this.isSubmitting = true;
    this.errorMessage = '';
    this.successMessage = '';

    const dto: CreateQuoteRequestDto = {
      contactName: this.quoteForm.value.contactName,
      contactEmail: this.quoteForm.value.contactEmail,
      message: this.quoteForm.value.message || undefined,
      pricingPlanId: this.pricingPlanId ?? undefined,
      billingPeriod: this.billingPeriod ?? undefined
    };

    this.quoteRequestService.createQuoteRequest(dto).subscribe({
      next: (created) => {
        this.isSubmitting = false;
        this.quoteForm.reset();
        this.quoteSubmitted.emit(created);
        if (created.paymentReference) {
          this.createdRequest = created;
          return;
        }
        this.successMessage = 'Votre demande a été envoyée avec succès. Nous vous contacterons rapidement.';
        setTimeout(() => {
          this.close();
        }, 3000);
      },
      error: (err) => {
        this.errorMessage = err.error?.message || 'Erreur lors de l\'envoi de la demande. Veuillez réessayer.';
        this.isSubmitting = false;
        console.error('Erreur lors de la création de la demande:', err);
      }
    });
  }

  close() {
    this.errorMessage = '';
    this.successMessage = '';
    this.createdRequest = null;
    this.showForm = false;
    this.formClosed.emit();
  }
}
