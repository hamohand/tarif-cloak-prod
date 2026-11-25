import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, Subject } from 'rxjs';
import { tap } from 'rxjs/operators';
import { environment } from '../../../environments/environment';

export interface LicenseStatus {
  valid: boolean;
  state: string;
  licenseId?: string | null;
  boxId?: string | null;
  organizationName?: string | null;
  planName?: string | null;
  issuedAt?: string | null;
  expiresAt?: string | null;
  daysRemaining?: number | null;
  offlineGraceDaysRemaining?: number | null;
  maxUsers?: number | null;
  monthlyQuota?: number | null;
  totalQuota?: number | null;
  quotaMode?: string | null;
  creditsUsed?: number | null;
  creditsRemaining?: number | null;
  packStartedAt?: string | null;
  quotaExhausted?: boolean | null;
  lastHeartbeatAt?: string | null;
  message?: string | null;
}

@Injectable({
  providedIn: 'root'
})
export class LicenseApiService {
  private http = inject(HttpClient);
  private baseUrl = `${environment.apiUrl}/license`;
  private licenseChangedSubject = new Subject<LicenseStatus>();
  readonly licenseChanged$ = this.licenseChangedSubject.asObservable();

  getStatus(): Observable<LicenseStatus> {
    return this.http.get<LicenseStatus>(`${this.baseUrl}/status`);
  }

  activateLicense(token: string): Observable<LicenseStatus> {
    return this.http.post<LicenseStatus>(`${this.baseUrl}/activate`, { token }).pipe(
      tap(status => this.licenseChangedSubject.next(status))
    );
  }
}
