import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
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

export interface PaymentProvidersStatus {
  chargilyConfigured: boolean;
  stripeConfigured: boolean;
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

  getProvidersStatus(): Observable<PaymentProvidersStatus> {
    if (!this.providersStatus$) {
      this.providersStatus$ = this.http.get<PaymentProvidersStatus>(`${this.apiUrl}/providers-status`).pipe(
        catchError(() => of({ chargilyConfigured: true, stripeConfigured: false })),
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
