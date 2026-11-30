import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, of } from 'rxjs';
import { catchError, shareReplay } from 'rxjs/operators';
import { environment } from '../../../environments/environment';
import { BillingPeriod } from './quote-request.service';

export interface CheckoutSessionResponse {
  sessionId: string;
  url: string;
  publishableKey?: string;
  manualInvoiceFallback?: boolean;
  message?: string;
}

export interface CreateCheckoutRequest {
  pricingPlanId: number;
  billingPeriod?: BillingPeriod;
  invoiceId?: number;
  successUrl?: string;
  cancelUrl?: string;
}

export interface PayInvoiceRequest {
  successUrl?: string;
  cancelUrl?: string;
}

export interface PaymentProvidersStatus {
  chargilyConfigured: boolean;
  stripeConfigured: boolean;
}

export interface PaymentConfirmationStatus {
  organizationId: number;
  organizationName?: string;
  pricingPlanId?: number | null;
  pricingPlanName?: string | null;
  billingPeriod?: BillingPeriod | null;
  subscriptionStartDate?: string | null;
  subscriptionEndDate?: string | null;
  monthlyQuota?: number | null;
  canMakeRequests: boolean;
  paymentConfirmed: boolean;
  latestPayment?: {
    id: number;
    provider: string;
    amount: number;
    currency: string;
    status: string;
    paidAt?: string | null;
    invoiceId?: number | null;
    providerPaymentId?: string | null;
  };
}

export interface WireTransferMarketDetails {
  configured: boolean;
  accountHolder: string;
  bankName: string;
  rib?: string;
  ccp?: string;
  iban?: string;
  bic?: string;
  instructions?: string;
}

export interface WireTransferInfo {
  dz: WireTransferMarketDetails;
  eu: WireTransferMarketDetails;
}

@Injectable({
  providedIn: 'root'
})
export class PaymentService {
  private http = inject(HttpClient);
  private apiUrl = `${environment.apiUrl}/payments`;
  private providersStatus$?: Observable<PaymentProvidersStatus>;
  private wireTransferInfo$?: Observable<WireTransferInfo>;

  createCheckout(request: CreateCheckoutRequest): Observable<CheckoutSessionResponse> {
    return this.http.post<CheckoutSessionResponse>(`${this.apiUrl}/checkout`, request);
  }

  payInvoice(invoiceId: number, request?: PayInvoiceRequest): Observable<CheckoutSessionResponse> {
    return this.http.post<CheckoutSessionResponse>(
      `${this.apiUrl}/invoices/${invoiceId}/checkout`,
      request ?? {}
    );
  }

  getConfirmationStatus(sessionId?: string | null): Observable<PaymentConfirmationStatus> {
    let params = new HttpParams();
    if (sessionId) {
      params = params.set('sessionId', sessionId);
    }
    return this.http.get<PaymentConfirmationStatus>(`${this.apiUrl}/confirmation-status`, { params });
  }

  getProvidersStatus(): Observable<PaymentProvidersStatus> {
    if (!this.providersStatus$) {
      this.providersStatus$ = this.http.get<PaymentProvidersStatus>(`${this.apiUrl}/providers-status`).pipe(
        catchError(() => of({ chargilyConfigured: false, stripeConfigured: false })),
        shareReplay({ bufferSize: 1, refCount: false })
      );
    }
    return this.providersStatus$;
  }

  getWireTransferInfo(): Observable<WireTransferInfo> {
    if (!this.wireTransferInfo$) {
      this.wireTransferInfo$ = this.http.get<WireTransferInfo>(`${this.apiUrl}/wire-transfer-info`).pipe(
        catchError(() => of({
          dz: { configured: false, accountHolder: '', bankName: '', rib: '', ccp: '', instructions: '' },
          eu: { configured: false, accountHolder: '', bankName: '', iban: '', bic: '', instructions: '' }
        })),
        shareReplay({ bufferSize: 1, refCount: false })
      );
    }
    return this.wireTransferInfo$;
  }
}
