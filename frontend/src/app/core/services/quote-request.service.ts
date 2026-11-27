import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';

export type BillingPeriod = 'MONTHLY' | 'ANNUAL';

export interface CreateQuoteRequestDto {
  organizationId?: number;
  contactName: string;
  contactEmail: string;
  message?: string;
  pricingPlanId?: number;
  billingPeriod?: BillingPeriod;
}

export interface QuoteRequestDto {
  id: number;
  organizationId: number;
  organizationName?: string;
  organizationCurrentEndDate?: string;
  contactName: string;
  contactEmail: string;
  message?: string;
  status: 'PENDING' | 'IN_REVIEW' | 'RESPONDED' | 'CLOSED';
  adminNotes?: string;
  pricingPlanId?: number;
  pricingPlanName?: string;
  billingPeriod?: BillingPeriod;
  amount?: number;
  currency?: string;
  paymentReference?: string;
  activatedAt?: string;
  activatedStartDate?: string;
  activatedEndDate?: string;
  createdAt: string;
  updatedAt: string;
  respondedAt?: string;
}

export interface UpdateQuoteRequestDto {
  status?: 'PENDING' | 'IN_REVIEW' | 'RESPONDED' | 'CLOSED';
  adminNotes?: string;
}

export interface ActivatePlanRequest {
  pricingPlanId?: number;
  billingPeriod?: BillingPeriod;
  startDate?: string;
  extendFromCurrentEndDate?: boolean;
  paymentReference?: string;
  adminNotes?: string;
}

@Injectable({
  providedIn: 'root'
})
export class QuoteRequestService {
  private http = inject(HttpClient);
  private baseUrl = `${environment.apiUrl}/quote-requests`;

  createQuoteRequest(dto: CreateQuoteRequestDto): Observable<QuoteRequestDto> {
    return this.http.post<QuoteRequestDto>(this.baseUrl, dto);
  }

  getQuoteRequestsByOrganization(organizationId: number): Observable<QuoteRequestDto[]> {
    return this.http.get<QuoteRequestDto[]>(`${this.baseUrl}/organization/${organizationId}`);
  }

  getMyOrganizationQuoteRequests(): Observable<QuoteRequestDto[]> {
    return this.http.get<QuoteRequestDto[]>(`${this.baseUrl}/my-organization`);
  }

  getAllQuoteRequests(): Observable<QuoteRequestDto[]> {
    return this.http.get<QuoteRequestDto[]>(this.baseUrl);
  }

  getQuoteRequestsByStatus(status: string): Observable<QuoteRequestDto[]> {
    return this.http.get<QuoteRequestDto[]>(`${this.baseUrl}/status/${status}`);
  }

  getQuoteRequestById(id: number): Observable<QuoteRequestDto> {
    return this.http.get<QuoteRequestDto>(`${this.baseUrl}/${id}`);
  }

  updateQuoteRequest(id: number, dto: UpdateQuoteRequestDto): Observable<QuoteRequestDto> {
    return this.http.put<QuoteRequestDto>(`${this.baseUrl}/${id}`, dto);
  }

  activateQuoteRequest(id: number, payload: ActivatePlanRequest): Observable<QuoteRequestDto> {
    return this.http.post<QuoteRequestDto>(`${this.baseUrl}/${id}/activate`, payload);
  }
}
