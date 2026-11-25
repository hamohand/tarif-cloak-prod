import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, FormGroup, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import {
  OrganizationAccountService,
  OrganizationCollaborator,
  OrganizationInfo,
  OrganizationUsageLogsResponse
} from '../../core/services/organization-account.service';
import { AuthService } from '../../core/services/auth.service';
import { EditionService } from '../../core/services/edition.service';
import { LicenseApiService, LicenseStatus } from '../../core/services/license-api.service';
import { take } from 'rxjs/operators';
import { Observable } from 'rxjs';

@Component({
  selector: 'app-organization-account',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule, FormsModule],
  template: `
    <ng-container *ngIf="(isOrganizationAccount$ | async); else notOrganization">
      <div class="page-container">
        <h1>Mon organisation</h1>

        <section class="card" *ngIf="isLocalMode()">
          <div class="card-header">
            <div>
              <h2>Licence locale</h2>
              <p class="subtitle">Activation et validité hors-ligne de votre poste TCI ({{ aiProviderLabel() }})</p>
            </div>
            <div *ngIf="licenseStatus">
              <span class="status-badge"
                [class.status-active]="licenseStatus.valid"
                [class.status-inactive]="!licenseStatus.valid">
                {{ licenseStatus.valid ? (licenseStatus.state === 'GRACE_PERIOD' ? 'Période de grâce' : 'Active') : 'Inactive (' + licenseStatus.state + ')' }}
              </span>
            </div>
          </div>
          <div class="card-body">
            <div class="info-grid" *ngIf="licenseStatus">
              <div>
                <h3>Plan</h3>
                <p>{{ licenseStatus.planName || '-' }}</p>
              </div>
              <div>
                <h3>Identifiant Box</h3>
                <p>{{ licenseStatus.boxId || '-' }}</p>
              </div>
              <div>
                <h3>Expiration</h3>
                <p>{{ licenseStatus.expiresAt || '-' }}</p>
              </div>
              <div>
                <h3>Utilisateurs max</h3>
                <p>{{ licenseStatus.maxUsers != null ? licenseStatus.maxUsers : 'Illimité' }}</p>
              </div>
              <div>
                <h3>Mode de facturation</h3>
                <p>{{ formatQuotaMode(licenseStatus.quotaMode) }}</p>
              </div>
            </div>

            <div class="pack-gauge-box" *ngIf="licenseStatus && getActiveQuotaLimit() !== null">
              <div class="pack-gauge-header">
                <span>
                  <strong>{{ licenseStatus.quotaMode === 'PACK' ? 'Pack de crédits IA' : 'Quota mensuel' }} :</strong>
                  {{ (licenseStatus.creditsUsed ?? 0) | number }} / {{ getActiveQuotaLimit() | number }} crédits utilisés
                </span>
                <span class="balance-pill" [class.balance-low]="isLowBalance()" [class.balance-empty]="licenseStatus.quotaExhausted">
                  Solde restant : {{ (licenseStatus.creditsRemaining ?? 0) | number }} crédits
                </span>
              </div>
              <div class="pack-progress-track">
                <div
                  class="pack-progress-fill"
                  [style.width.%]="packProgressPercent()"
                  [class.gauge-warn]="packProgressPercent() >= 80 && packProgressPercent() < 100"
                  [class.gauge-danger]="packProgressPercent() >= 100">
                </div>
              </div>
              <div *ngIf="licenseStatus.quotaExhausted" class="pack-alert pack-alert-danger">
                Pack de crédits IA épuisé. Le décodage reste accessible ; collez ci-dessous une nouvelle clé de recharge TCI1.
              </div>
              <div *ngIf="!licenseStatus.quotaExhausted && isLowBalance()" class="pack-alert pack-alert-warning">
                Solde faible ({{ licenseStatus.creditsRemaining ?? 0 }} crédit(s) restant(s)) : pensez à commander un pack de recharge TCI1.
              </div>
            </div>
            <p class="rate-hint">
              Barème local : Décodage = 0 crédit (inclus dans le socle) · Recherche IA = 2 crédits · Batch = 1 crédit/article
            </p>
            <p *ngIf="licenseStatus?.message"
              [class.error-message]="!licenseStatus?.valid"
              [class.success-message]="licenseStatus?.valid"
              style="margin-top: 0.75rem;">
              {{ licenseStatus?.message }}
            </p>
            <form [formGroup]="licenseForm" (ngSubmit)="activateLicense()" style="margin-top: 1rem; display: flex; flex-direction: column; gap: 0.75rem;">
              <div class="form-group">
                <label for="licenseToken">Activer / renouveler avec un jeton signé (format TCI1...)</label>
                <textarea id="licenseToken" rows="3" formControlName="token" placeholder="TCI1.eyJ..."></textarea>
              </div>
              <div class="form-actions">
                <button type="submit" [disabled]="licenseForm.invalid || activatingLicense">
                  <span *ngIf="activatingLicense">Activation...</span>
                  <span *ngIf="!activatingLicense">Activer la licence</span>
                </button>
              </div>
            </form>
            <p class="success-message" *ngIf="licenseActivateSuccess">{{ licenseActivateSuccess }}</p>
            <p class="error-message" *ngIf="licenseActivateError">{{ licenseActivateError }}</p>
          </div>
        </section>

        <section class="card" *ngIf="organization">
          <div class="card-header">
            <div>
              <h2>{{ organization.name }}</h2>
              <p class="subtitle">{{ organization.email }}</p>
            </div>
            <div class="stats">
              <div>
                <span class="stat-value">{{ organization.userCount ?? 0 }}</span>
                <span class="stat-label">Collaborateurs</span>
              </div>
              <div>
                <span class="stat-value">{{ organization.currentMonthUsage ?? 0 }}</span>
                <span class="stat-label">Crédits ce mois</span>
              </div>
            </div>
          </div>

          <div class="card-body">
            <div class="info-grid">
              <div>
                <h3>Adresse</h3>
                <p>{{ organization.address }}</p>
              </div>
              <div>
                <h3>Pays</h3>
                <p>{{ organization.country }}</p>
              </div>
              <div>
                <h3>Téléphone</h3>
                <p>{{ organization.phone }}</p>
              </div>
              <div *ngIf="organization.pricingPlanId">
                <h3>Plan tarifaire</h3>
                <p>#{{ organization.pricingPlanId }}</p>
              </div>
            </div>
          </div>
        </section>

        <section class="card">
          <div class="card-header">
            <h2>{{ isLocalMode() ? 'Ajouter un collaborateur local' : 'Inviter un collaborateur' }}</h2>
          </div>
          <div class="card-body">
            <form [formGroup]="inviteForm" (ngSubmit)="invite()" class="form-grid">
              <div class="form-group">
                <label for="email">Email *</label>
                <input
                  id="email"
                  type="email"
                  formControlName="email"
                  [class.error]="isInvalid('email') || emailConflictsWithOrganization()">
                <p class="error-message" *ngIf="isInvalid('email')">{{ getError('email') }}</p>
                <p class="error-message" *ngIf="!isInvalid('email') && emailConflictsWithOrganization()">
                  L'email du collaborateur doit être différent de celui de l'organisation.
                </p>
              </div>
              <div class="form-group">
                <label for="firstName">Prénom *</label>
                <input id="firstName" type="text" formControlName="firstName" [class.error]="isInvalid('firstName')">
                <p class="error-message" *ngIf="isInvalid('firstName')">{{ getError('firstName') }}</p>
              </div>
              <div class="form-group">
                <label for="lastName">Nom *</label>
                <input id="lastName" type="text" formControlName="lastName" [class.error]="isInvalid('lastName')">
                <p class="error-message" *ngIf="isInvalid('lastName')">{{ getError('lastName') }}</p>
              </div>
              <div class="form-actions">
                <button type="submit" [disabled]="inviteForm.invalid || inviting || emailConflictsWithOrganization()">
                  <span *ngIf="inviting">{{ isLocalMode() ? 'Création...' : 'Envoi...' }}</span>
                  <span *ngIf="!inviting">{{ isLocalMode() ? 'Créer le compte' : 'Inviter' }}</span>
                </button>
              </div>
            </form>
            <p class="success-message" *ngIf="inviteSuccess">{{ inviteSuccess }}</p>
            <p class="error-message" *ngIf="inviteError">{{ inviteError }}</p>
            <div *ngIf="createdCredentials" class="credentials-box">
              <p><strong>Identifiant :</strong> <code>{{ createdCredentials.username }}</code></p>
              <p><strong>Mot de passe temporaire :</strong> <code>{{ createdCredentials.temporaryPassword }}</code></p>
              <p class="subtitle">Le collaborateur devra changer ce mot de passe dès sa première connexion.</p>
              <button type="button" class="btn btn-secondary" (click)="copyCredentials()">
                {{ credentialsCopied ? '✅ Identifiants copiés' : '📋 Copier les identifiants' }}
              </button>
            </div>
            <p class="warning-message" *ngIf="emailConflictsWithOrganization()">
              L'email du collaborateur doit être différent de celui de l'organisation.
            </p>
          </div>
        </section>

        <section class="card">
          <div class="card-header">
            <h2>Collaborateurs</h2>
          </div>
          <div class="card-body">
            <p *ngIf="collaborators.length === 0" class="empty-state">
              Aucun collaborateur pour le moment.
            </p>
            <table class="collaborators-table" *ngIf="collaborators.length > 0">
              <thead>
              <tr>
                <th>Nom d'utilisateur</th>
                <th>Prénom</th>
                <th>Nom</th>
                <th>Email</th>
                <th>Date d'ajout</th>
                <th>Statut</th>
                <th>Actions</th>
              </tr>
              </thead>
              <tbody>
              <tr *ngFor="let collaborator of collaborators">
                <td>{{ collaborator.username }}</td>
                <td>{{ collaborator.firstName || '-' }}</td>
                <td>{{ collaborator.lastName || '-' }}</td>
                <td>{{ collaborator.email || '-' }}</td>
                <td>{{ collaborator.joinedAt ? (collaborator.joinedAt | date:'short') : '-' }}</td>
                <td>
                  <span class="status-badge" [class.status-active]="collaborator.enabled === true" [class.status-inactive]="collaborator.enabled === false">
                    {{ collaborator.enabled === true ? 'Actif' : (collaborator.enabled === false ? 'Désactivé' : 'Inconnu') }}
                  </span>
                </td>
                <td class="actions-cell">
                  <label class="toggle-switch">
                    <input 
                      type="checkbox" 
                      [checked]="collaborator.enabled === true"
                      (change)="toggleCollaboratorStatus(collaborator)"
                      [disabled]="toggling === collaborator.keycloakUserId || deleting === collaborator.keycloakUserId">
                    <span class="toggle-slider"></span>
                  </label>
                  <button
                    *ngIf="!collaborator.isOwner && collaborators.length > 1"
                    class="btn btn-danger"
                    (click)="deleteCollaborator(collaborator.keycloakUserId)"
                    [disabled]="toggling === collaborator.keycloakUserId || deleting === collaborator.keycloakUserId">
                    Supprimer
                  </button>
                </td>
              </tr>
              </tbody>
            </table>
          </div>
        </section>

        <section class="card" *ngIf="isLocalMode()">
          <div class="card-header">
            <div>
              <h2>Relevé de consommation &amp; Export CSV</h2>
              <p class="subtitle">Suivi détaillé des crédits consommés par poste et export comptable</p>
            </div>
            <button
              type="button"
              class="btn-export"
              (click)="exportUsageCsv()"
              [disabled]="!usageLogsResponse || usageLogsResponse.usageLogs.length === 0">
              📥 Exporter le relevé CSV
            </button>
          </div>
          <div class="card-body">
            <div class="usage-filters">
              <div class="usage-shortcuts">
                <button type="button" class="btn-filter" *ngIf="licenseStatus?.packStartedAt" (click)="setPeriodPack()">
                  Depuis début du pack
                </button>
                <button type="button" class="btn-filter" (click)="setPeriodCurrentMonth()">
                  Mois en cours
                </button>
                <button type="button" class="btn-filter" (click)="setPeriodAll()">
                  Tout l'historique
                </button>
              </div>
              <div class="usage-date-inputs">
                <label>
                  Du
                  <input type="date" [(ngModel)]="usageStartDate">
                </label>
                <label>
                  Au
                  <input type="date" [(ngModel)]="usageEndDate">
                </label>
                <button type="button" class="btn-filter-apply" (click)="loadUsageLogs()" [disabled]="loadingUsageLogs">
                  {{ loadingUsageLogs ? 'Chargement...' : 'Actualiser' }}
                </button>
              </div>
            </div>

            <p class="error-message" *ngIf="usageLogsError">{{ usageLogsError }}</p>

            <div class="usage-summary-grid" *ngIf="usageLogsResponse">
              <div class="usage-metric">
                <span class="usage-metric-label">Opérations IA</span>
                <strong class="usage-metric-value">{{ usageLogsResponse.totalRequests | number }}</strong>
              </div>
              <div class="usage-metric">
                <span class="usage-metric-label">Crédits consommés</span>
                <strong class="usage-metric-value">{{ usageLogsResponse.totalCredits ?? 0 | number }}</strong>
              </div>
              <div class="usage-metric">
                <span class="usage-metric-label">Tokens IA</span>
                <strong class="usage-metric-value">{{ computeTotalTokens() | number }}</strong>
              </div>
            </div>

            <p *ngIf="loadingUsageLogs" class="empty-state">Chargement du relevé de consommation...</p>
            <p *ngIf="!loadingUsageLogs && usageLogsResponse && usageLogsResponse.usageLogs.length === 0" class="empty-state">
              Aucune requête enregistrée sur cette période.
            </p>

            <div class="usage-table-wrapper" *ngIf="!loadingUsageLogs && usageLogsResponse && usageLogsResponse.usageLogs.length > 0">
              <table class="collaborators-table usage-table">
                <thead>
                <tr>
                  <th>Date</th>
                  <th>Collaborateur</th>
                  <th>Opération</th>
                  <th>Désignation / Lot</th>
                  <th>Crédits</th>
                  <th>Tokens</th>
                </tr>
                </thead>
                <tbody>
                <tr *ngFor="let item of usageLogsResponse.usageLogs">
                  <td>{{ item.timestamp | date:'dd/MM/yyyy HH:mm' }}</td>
                  <td>{{ item.collaboratorName }}</td>
                  <td>{{ formatEndpointLabel(item.endpoint) }}</td>
                  <td class="usage-term">{{ item.searchTerm || '-' }}</td>
                  <td><strong>{{ item.credits ?? 0 }}</strong></td>
                  <td>{{ item.tokensUsed != null ? (item.tokensUsed | number) : '-' }}</td>
                </tr>
                </tbody>
              </table>
            </div>
          </div>
        </section>
      </div>
    </ng-container>

    <ng-template #notOrganization>
      <div class="not-organization">
        <h2>Accès réservé</h2>
        <p>Cette page est réservée au compte organisation. Connectez-vous avec l'email de l'organisation pour gérer vos collaborateurs.</p>
      </div>
    </ng-template>
  `,
  styles: [`
    /* ── Neumorphism tokens ── */
    :host {
      --neu-bg: var(--neu-bg, #E0E5EC);
      --neu-extruded: var(--neu-extruded, 9px 9px 16px rgba(163,177,198,0.6), -9px -9px 16px rgba(255,255,255,0.5));
      --neu-extruded-sm: var(--neu-extruded-sm, 4px 4px 8px rgba(163,177,198,0.6), -4px -4px 8px rgba(255,255,255,0.5));
      --neu-extruded-hover: var(--neu-extruded-hover, 12px 12px 20px rgba(163,177,198,0.7), -12px -12px 20px rgba(255,255,255,0.6));
      --neu-inset: var(--neu-inset, inset 4px 4px 8px rgba(163,177,198,0.6), inset -4px -4px 8px rgba(255,255,255,0.5));
      --neu-inset-deep: var(--neu-inset-deep, inset 6px 6px 12px rgba(163,177,198,0.7), inset -6px -6px 12px rgba(255,255,255,0.6));
      --neu-accent: var(--neu-accent, #6C63FF);
      --neu-accent-secondary: var(--neu-accent-secondary, #36B37E);
      --neu-accent-danger: var(--neu-accent-danger, #E5484D);
      --neu-text-primary: var(--neu-text-primary, #3D4852);
      --neu-text-muted: var(--neu-text-muted, #6B7280);
      --neu-text-heading: var(--neu-text-heading, #2D3748);
      --neu-radius-container: var(--neu-radius-container, 32px);
      --neu-radius-inner: var(--neu-radius-inner, 12px);
      --font-display: var(--font-display, 'Inter', sans-serif);
      display: block;
      background: var(--neu-bg);
    }

    .page-container {
      display: flex;
      flex-direction: column;
      gap: 1.5rem;
      padding: 2rem;
      background: var(--neu-bg);
      min-height: 100%;
    }

    h1 {
      margin: 0;
      color: var(--neu-text-heading);
      font-family: var(--font-display);
    }

    h2 {
      color: var(--neu-text-heading);
      font-family: var(--font-display);
      margin: 0;
    }

    .card {
      background: var(--neu-card-bg, linear-gradient(145deg, #E8ECF2, #D8DDE4));
      box-shadow: var(--neu-extruded);
      border-radius: var(--neu-radius-container);
    }

    .card-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 1.5rem 2rem;
      gap: 1rem;
    }

    .card-body {
      padding: 1.5rem 2rem;
      overflow-x: auto;
    }

    .subtitle {
      margin: 0;
      color: var(--neu-text-muted);
    }

    .stats {
      display: flex;
      gap: 2rem;
    }

    .stat-value {
      display: block;
      font-size: 1.5rem;
      font-weight: 600;
      color: var(--neu-accent);
    }

    .stat-label {
      color: var(--neu-text-muted);
      font-size: 0.875rem;
    }

    .info-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
      gap: 1.5rem;
    }

    .info-grid h3 {
      margin-bottom: 0.25rem;
      color: var(--neu-text-heading);
      font-family: var(--font-display);
    }

    .info-grid p {
      margin: 0;
      color: var(--neu-text-muted);
    }

    .form-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: 1rem;
      margin-bottom: 1.25rem;
    }

    .form-group {
      display: flex;
      flex-direction: column;
      gap: 0.4rem;
    }

    label {
      font-weight: 600;
      font-size: 0.85rem;
      color: var(--neu-text-muted);
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }

    input {
      padding: 0.75rem 1rem;
      border: 1.5px solid rgba(163,177,198,0.5);
      border-radius: var(--neu-radius-inner);
      font-size: 1rem;
      background: #fff;
      box-shadow: inset 2px 2px 5px rgba(163,177,198,0.25);
      color: var(--neu-text-primary);
      transition: border-color 0.2s ease, box-shadow 0.2s ease;
      min-height: 44px;
      width: 100%;
      box-sizing: border-box;
    }

    input:focus {
      outline: none;
      border-color: var(--neu-accent);
      box-shadow: inset 2px 2px 5px rgba(163,177,198,0.25), 0 0 0 3px rgba(108,99,255,0.15);
    }

    input.error {
      border-color: var(--neu-accent-danger);
      box-shadow: inset 2px 2px 5px rgba(163,177,198,0.25), 0 0 0 3px rgba(229,72,77,0.15);
    }

    .form-actions {
      display: flex;
      padding-top: 0.25rem;
    }

    button {
      padding: 0.875rem 2rem;
      background: var(--neu-accent);
      color: #fff;
      border: none;
      border-radius: var(--neu-radius-inner);
      font-size: 1rem;
      font-weight: 700;
      cursor: pointer;
      transition: all 0.2s ease;
      min-height: 44px;
      box-shadow: 0 4px 12px rgba(108,99,255,0.35);
      letter-spacing: 0.02em;
    }

    button:disabled {
      opacity: 0.45;
      cursor: not-allowed;
      box-shadow: none;
    }

    button:not(:disabled):hover {
      background: var(--neu-accent-hover, #5A52D5);
      box-shadow: 0 6px 18px rgba(108,99,255,0.45);
      transform: translateY(-1px);
    }

    button:not(:disabled):active {
      transform: translateY(0);
      box-shadow: 0 2px 6px rgba(108,99,255,0.3);
    }

    .error-message {
      color: var(--neu-accent-danger);
      font-size: 0.875rem;
      margin: 0;
    }

    .success-message {
      color: var(--neu-accent-secondary);
      font-weight: 500;
      margin: 0;
    }

    .warning-message {
      color: #E8912D;
      font-weight: 500;
      margin: 0;
    }

    .not-organization {
      padding: 3rem;
      margin: 2rem;
      text-align: center;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      color: var(--neu-text-primary);
      border-radius: var(--neu-radius-container);
    }

    .collaborators-table {
      width: 100%;
      border-collapse: separate;
      border-spacing: 0 0.5rem;
    }

    .collaborators-table th {
      padding: 0.75rem 1rem;
      text-align: left;
      font-weight: 600;
      color: var(--neu-accent);
      font-family: var(--font-display);
    }

    .collaborators-table td {
      padding: 0.75rem 1rem;
      text-align: left;
      color: var(--neu-text-primary);
      background: var(--neu-bg);
      box-shadow: var(--neu-extruded-sm);
    }

    .collaborators-table td:first-child {
      border-radius: var(--neu-radius-inner) 0 0 var(--neu-radius-inner);
    }

    .collaborators-table td:last-child {
      border-radius: 0 var(--neu-radius-inner) var(--neu-radius-inner) 0;
    }

    .empty-state {
      color: var(--neu-text-muted);
      margin: 0;
    }

    .actions-cell {
      display: flex;
      gap: 0.5rem;
      align-items: center;
    }

    .btn-warning {
      background: #E8912D;
      color: #fff;
      padding: 0.5rem 1rem;
      border: none;
      border-radius: var(--neu-radius-inner);
      cursor: pointer;
      font-size: 0.875rem;
      transition: all 0.2s ease;
      box-shadow: var(--neu-extruded-sm);
      min-height: 44px;
    }

    .btn-warning:hover:not(:disabled) {
      box-shadow: var(--neu-extruded-hover);
    }

    .btn-warning:active:not(:disabled) {
      box-shadow: var(--neu-inset);
    }

    .btn-warning:disabled {
      opacity: 0.5;
      cursor: not-allowed;
    }

    .btn-danger {
      background: var(--neu-accent-danger);
      color: #fff;
      padding: 0.5rem 1rem;
      border: none;
      border-radius: var(--neu-radius-inner);
      cursor: pointer;
      font-size: 0.875rem;
      transition: all 0.2s ease;
      box-shadow: var(--neu-extruded-sm);
      min-height: 44px;
    }

    .btn-danger:hover:not(:disabled) {
      box-shadow: var(--neu-extruded-hover);
    }

    .btn-danger:active:not(:disabled) {
      box-shadow: var(--neu-inset);
    }

    .btn-danger:disabled {
      opacity: 0.5;
      cursor: not-allowed;
    }

    .status-badge {
      display: inline-block;
      padding: 0.25rem 0.75rem;
      border-radius: 999px;
      font-size: 0.875rem;
      font-weight: 600;
      box-shadow: var(--neu-extruded-sm);
      background: var(--neu-bg);
    }

    .status-active {
      color: var(--neu-accent-secondary);
    }

    .status-inactive {
      color: var(--neu-accent-danger);
    }

    /* ── Toggle switch (neumorphic) ── */
    .toggle-switch {
      position: relative;
      display: inline-block;
      width: 50px;
      height: 26px;
      margin-right: 0.5rem;
      min-width: 50px;
    }

    .toggle-switch input {
      opacity: 0;
      width: 0;
      height: 0;
    }

    .toggle-slider {
      position: absolute;
      cursor: pointer;
      top: 0;
      left: 0;
      right: 0;
      bottom: 0;
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      transition: 0.3s;
      border-radius: 24px;
    }

    .toggle-slider:before {
      position: absolute;
      content: "";
      height: 20px;
      width: 20px;
      left: 3px;
      bottom: 3px;
      background: var(--neu-bg);
      box-shadow: var(--neu-extruded-sm);
      transition: 0.3s;
      border-radius: 50%;
    }

    .toggle-switch input:checked + .toggle-slider {
      background: var(--neu-accent-secondary);
      box-shadow: var(--neu-inset);
    }

    .toggle-switch input:checked + .toggle-slider:before {
      transform: translateX(24px);
      background: #fff;
      box-shadow: var(--neu-extruded-sm);
    }

    .toggle-switch input:disabled + .toggle-slider {
      opacity: 0.5;
      cursor: not-allowed;
    }

    textarea {
      width: 100%;
      padding: 0.75rem;
      border-radius: var(--neu-radius-inner);
      border: 1px solid rgba(148, 163, 184, 0.45);
      background: var(--neu-bg);
      color: var(--neu-text-primary);
      font-family: var(--font-mono, monospace);
      font-size: 0.85rem;
    }

    .credentials-box {
      margin-top: 1rem;
      padding: 1rem;
      border-radius: var(--neu-radius-inner);
      background: rgba(54, 179, 126, 0.1);
      border: 1px solid rgba(54, 179, 126, 0.35);
      display: flex;
      flex-direction: column;
      gap: 0.45rem;
      align-items: flex-start;
    }

    .credentials-box code {
      padding: 0.15rem 0.45rem;
      border-radius: 6px;
      background: rgba(15, 23, 42, 0.08);
      font-family: var(--font-mono, monospace);
      font-weight: 600;
    }

    .pack-gauge-box {
      margin-top: 1.25rem;
      padding: 1rem 1.25rem;
      border-radius: var(--neu-radius-inner);
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
    }

    .pack-gauge-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: 0.5rem;
      margin-bottom: 0.65rem;
      color: var(--neu-text-primary);
    }

    .balance-pill {
      padding: 0.25rem 0.75rem;
      border-radius: 999px;
      font-size: 0.85rem;
      font-weight: 600;
      color: var(--neu-accent-secondary);
      background: var(--neu-bg);
      box-shadow: var(--neu-extruded-sm);
    }

    .balance-pill.balance-low {
      color: #b45309;
    }

    .balance-pill.balance-empty {
      color: var(--neu-accent-danger);
    }

    .pack-progress-track {
      width: 100%;
      height: 12px;
      border-radius: 999px;
      background: rgba(148, 163, 184, 0.22);
      overflow: hidden;
    }

    .pack-progress-fill {
      height: 100%;
      border-radius: 999px;
      background: var(--neu-accent-secondary);
      transition: width 0.3s ease;
    }

    .pack-progress-fill.gauge-warn {
      background: #d97706;
    }

    .pack-progress-fill.gauge-danger {
      background: var(--neu-accent-danger);
    }

    .pack-alert {
      margin-top: 0.75rem;
      padding: 0.65rem 0.9rem;
      border-radius: var(--neu-radius-inner);
      font-size: 0.9rem;
      font-weight: 600;
    }

    .pack-alert-warning {
      background: rgba(217, 119, 6, 0.12);
      color: #92400e;
      border: 1px solid rgba(217, 119, 6, 0.35);
    }

    .pack-alert-danger {
      background: rgba(229, 72, 77, 0.12);
      color: var(--neu-accent-danger);
      border: 1px solid rgba(229, 72, 77, 0.35);
    }

    .rate-hint {
      margin: 0.75rem 0 0;
      font-size: 0.82rem;
      color: var(--neu-text-muted);
    }

    .usage-filters {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
      margin-bottom: 1rem;
    }

    .usage-shortcuts,
    .usage-date-inputs {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
    }

    .usage-date-inputs label {
      display: flex;
      align-items: center;
      gap: 0.35rem;
      font-size: 0.85rem;
      font-weight: 600;
      color: var(--neu-text-muted);
    }

    .usage-date-inputs input[type="date"] {
      padding: 0.45rem 0.65rem;
      border: 1px solid rgba(148, 163, 184, 0.4);
      border-radius: var(--neu-radius-inner);
      background: var(--neu-bg);
      color: var(--neu-text-primary);
      box-shadow: var(--neu-inset);
    }

    .btn-filter,
    .btn-filter-apply,
    .btn-export {
      padding: 0.5rem 0.9rem;
      border: none;
      border-radius: var(--neu-radius-inner);
      cursor: pointer;
      font-size: 0.875rem;
      font-weight: 600;
      transition: all 0.2s ease;
      box-shadow: var(--neu-extruded-sm);
    }

    .btn-filter {
      background: var(--neu-bg);
      color: var(--neu-text-primary);
    }

    .btn-filter-apply {
      background: var(--neu-accent);
      color: #fff;
    }

    .btn-export {
      background: var(--neu-accent-secondary);
      color: #fff;
    }

    .btn-export:disabled,
    .btn-filter-apply:disabled {
      opacity: 0.55;
      cursor: not-allowed;
    }

    .usage-summary-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
      gap: 0.75rem;
      margin-bottom: 1rem;
    }

    .usage-metric {
      padding: 0.75rem 1rem;
      border-radius: var(--neu-radius-inner);
      background: var(--neu-bg);
      box-shadow: var(--neu-inset);
      display: flex;
      flex-direction: column;
      gap: 0.2rem;
    }

    .usage-metric-label {
      font-size: 0.78rem;
      text-transform: uppercase;
      letter-spacing: 0.04em;
      color: var(--neu-text-muted);
    }

    .usage-metric-value {
      font-size: 1.25rem;
      color: var(--neu-text-primary);
    }

    .usage-table-wrapper {
      max-height: 420px;
      overflow-y: auto;
    }

    .usage-term {
      max-width: 280px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    @media (max-width: 768px) {
      .page-container {
        padding: 1rem;
      }

      .card-header {
        flex-direction: column;
        align-items: flex-start;
      }

      .card-body {
        padding: 1rem;
      }

      .stats {
        width: 100%;
        justify-content: space-between;
      }

      .collaborators-table td,
      .collaborators-table th {
        padding: 0.5rem;
        font-size: 0.85rem;
      }
    }
  `]
})
export class OrganizationAccountComponent implements OnInit {
  private organizationAccountService = inject(OrganizationAccountService);
  private authService = inject(AuthService);
  private editionService = inject(EditionService);
  private licenseApiService = inject(LicenseApiService);
  private fb = inject(FormBuilder);

  isLocalMode = () => this.editionService.isLocalMode();
  aiProviderLabel = () => this.editionService.aiProviderLabel();

  organization: OrganizationInfo | null = null;
  collaborators: OrganizationCollaborator[] = [];
  licenseStatus: LicenseStatus | null = null;
  activatingLicense = false;
  licenseActivateSuccess = '';
  licenseActivateError = '';

  usageLogsResponse: OrganizationUsageLogsResponse | null = null;
  loadingUsageLogs = false;
  usageLogsError = '';
  usageStartDate = '';
  usageEndDate = '';

  licenseForm: FormGroup = this.fb.group({
    token: ['', [Validators.required]]
  });

  createdCredentials: { username: string; temporaryPassword: string } | null = null;
  credentialsCopied = false;

  inviteForm: FormGroup = this.fb.group({
    email: ['', [Validators.required, Validators.email]],
    firstName: ['', [Validators.required, Validators.minLength(2)]],
    lastName: ['', [Validators.required, Validators.minLength(2)]],
  });

  inviting = false;
  inviteSuccess = '';
  inviteError = '';
  toggling: string | null = null;
  deleting: string | null = null;
  isOrganizationAccount$: Observable<boolean> = this.authService.isOrganizationAccount();

  ngOnInit(): void {
    this.isOrganizationAccount$.pipe(take(1)).subscribe(isOrg => {
      if (isOrg) {
        this.loadOrganization();
        this.loadCollaborators();
        if (this.isLocalMode()) {
          this.loadLicenseStatus();
        }
      }
    });
  }

  loadLicenseStatus(): void {
    this.licenseApiService.getStatus().subscribe({
      next: (status) => {
        this.licenseStatus = status;
        if (!this.usageStartDate || !this.usageEndDate) {
          if (status.quotaMode === 'PACK' && status.packStartedAt) {
            this.usageStartDate = status.packStartedAt.slice(0, 10);
            this.usageEndDate = this.toIsoDate(new Date());
          } else {
            this.initCurrentMonthDates();
          }
        }
        this.loadUsageLogs();
      },
      error: (err) => {
        console.error('Erreur lors du chargement du statut de licence', err);
      }
    });
  }

  activateLicense(): void {
    if (this.licenseForm.invalid) {
      return;
    }
    this.activatingLicense = true;
    this.licenseActivateSuccess = '';
    this.licenseActivateError = '';
    const token = (this.licenseForm.value.token || '').trim();
    this.licenseApiService.activateLicense(token).subscribe({
      next: (status) => {
        this.activatingLicense = false;
        this.licenseStatus = status;
        this.licenseActivateSuccess = 'Licence activée avec succès.';
        this.licenseForm.reset();
        this.loadOrganization();
        if (status.quotaMode === 'PACK' && status.packStartedAt) {
          this.usageStartDate = status.packStartedAt.slice(0, 10);
          this.usageEndDate = this.toIsoDate(new Date());
        }
        this.loadUsageLogs();
      },
      error: (error) => {
        this.activatingLicense = false;
        this.licenseActivateError = error?.error?.message || 'Clé de licence invalide.';
      }
    });
  }

  getActiveQuotaLimit(): number | null {
    if (!this.licenseStatus) {
      return null;
    }
    return this.licenseStatus.totalQuota ?? this.licenseStatus.monthlyQuota ?? null;
  }

  packProgressPercent(): number {
    const limit = this.getActiveQuotaLimit();
    if (!limit || limit <= 0) {
      return 0;
    }
    const used = this.licenseStatus?.creditsUsed ?? 0;
    return Math.min(100, Math.round((used / limit) * 100));
  }

  isLowBalance(): boolean {
    const limit = this.getActiveQuotaLimit();
    const remaining = this.licenseStatus?.creditsRemaining;
    if (limit == null || remaining == null || remaining <= 0) {
      return false;
    }
    return this.packProgressPercent() >= 80 || remaining <= 10;
  }

  formatQuotaMode(mode?: string | null): string {
    if (mode === 'PACK') {
      return 'Pack prépayé cumulé';
    }
    if (mode === 'MONTHLY') {
      return 'Quota mensuel';
    }
    return 'Illimité';
  }

  setPeriodPack(): void {
    if (this.licenseStatus?.packStartedAt) {
      this.usageStartDate = this.licenseStatus.packStartedAt.slice(0, 10);
    } else {
      this.usageStartDate = '2020-01-01';
    }
    this.usageEndDate = this.toIsoDate(new Date());
    this.loadUsageLogs();
  }

  setPeriodCurrentMonth(): void {
    this.initCurrentMonthDates();
    this.loadUsageLogs();
  }

  setPeriodAll(): void {
    this.usageStartDate = '2020-01-01';
    this.usageEndDate = this.toIsoDate(new Date());
    this.loadUsageLogs();
  }

  loadUsageLogs(): void {
    if (!this.usageStartDate || !this.usageEndDate) {
      this.initCurrentMonthDates();
    }
    this.loadingUsageLogs = true;
    this.usageLogsError = '';
    this.organizationAccountService.getOrganizationUsageLogs(this.usageStartDate, this.usageEndDate).subscribe({
      next: (res) => {
        this.usageLogsResponse = res;
        this.loadingUsageLogs = false;
      },
      error: (err) => {
        this.loadingUsageLogs = false;
        this.usageLogsError = err?.error?.message || 'Impossible de charger le relevé de consommation.';
      }
    });
  }

  computeTotalTokens(): number {
    if (!this.usageLogsResponse?.usageLogs) {
      return 0;
    }
    return this.usageLogsResponse.usageLogs.reduce((sum, item) => sum + (item.tokensUsed || 0), 0);
  }

  formatEndpointLabel(endpoint: string): string {
    if (!endpoint) {
      return '-';
    }
    if (endpoint.includes('batch-search')) {
      return 'Batch (lots)';
    }
    if (endpoint.includes('positions10') || endpoint.includes('positions-nationales')) {
      return 'Recherche P10 (IA)';
    }
    if (endpoint.includes('positions6')) {
      return 'Recherche HS6 (IA)';
    }
    if (endpoint.includes('positions4')) {
      return 'Recherche HS4 (IA)';
    }
    if (endpoint.includes('decode')) {
      return 'Décodage (inclus)';
    }
    return endpoint;
  }

  exportUsageCsv(): void {
    if (!this.usageLogsResponse || this.usageLogsResponse.usageLogs.length === 0) {
      return;
    }
    const header = 'Date;Collaborateur;Operation;Designation / Lot;Credits;Tokens';
    const escapeCsv = (val: unknown): string => {
      const str = String(val ?? '').replace(/\r?\n/g, ' ').replace(/"/g, '""');
      return `"${str}"`;
    };
    const rows = this.usageLogsResponse.usageLogs.map(item => [
      escapeCsv(item.timestamp),
      escapeCsv(item.collaboratorName),
      escapeCsv(this.formatEndpointLabel(item.endpoint)),
      escapeCsv(item.searchTerm || ''),
      item.credits ?? 0,
      item.tokensUsed ?? 0
    ].join(';'));

    const csvContent = '\uFEFF' + [header, ...rows].join('\r\n');
    const blob = new Blob([csvContent], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    const startTag = this.usageStartDate || 'debut';
    const endTag = this.usageEndDate || 'fin';
    link.setAttribute('href', url);
    link.setAttribute('download', `tci-consommation-${startTag}_${endTag}.csv`);
    link.style.visibility = 'hidden';
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  private initCurrentMonthDates(): void {
    const now = new Date();
    const firstDay = new Date(now.getFullYear(), now.getMonth(), 1);
    this.usageStartDate = this.toIsoDate(firstDay);
    this.usageEndDate = this.toIsoDate(now);
  }

  private toIsoDate(d: Date): string {
    const year = d.getFullYear();
    const month = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${year}-${month}-${day}`;
  }

  copyCredentials(): void {
    if (!this.createdCredentials) return;
    const text = `Identifiant : ${this.createdCredentials.username}\nMot de passe temporaire : ${this.createdCredentials.temporaryPassword}`;
    if (navigator?.clipboard?.writeText) {
      navigator.clipboard.writeText(text).then(() => {
        this.credentialsCopied = true;
      }).catch(() => {});
    }
  }

  loadOrganization(): void {
    this.organizationAccountService.getMyOrganization().subscribe({
      next: (organization) => {
        this.organization = organization;
      },
      error: (error) => {
        console.error('Erreur lors du chargement de l’organisation', error);
      }
    });
  }

  loadCollaborators(): void {
    this.organizationAccountService.getMyCollaborators().subscribe({
      next: (response) => {
        this.organization = response.organization;
        this.collaborators = response.collaborators ?? [];
      },
      error: (error) => {
        console.error('Erreur lors du chargement des collaborateurs', error);
      }
    });
  }

  invite(): void {
    if (this.inviteForm.invalid) {
      this.inviteForm.markAllAsTouched();
      return;
    }

    this.inviteSuccess = '';
    this.inviteError = '';
    this.createdCredentials = null;
    this.credentialsCopied = false;

    if (this.organization && this.inviteForm.value.email && this.organization.email &&
        this.inviteForm.value.email.toLowerCase() === this.organization.email.toLowerCase()) {
      this.inviteError = 'L\'email du collaborateur doit être différent de celui de l\'organisation.';
      return;
    }

    if (!this.organization) {
      this.inviteError = 'Les informations de l\'organisation ne sont pas encore disponibles. Réessayez dans un instant.';
      return;
    }

    this.inviting = true;

    this.organizationAccountService.inviteCollaborator(this.inviteForm.value).subscribe({
      next: (response) => {
        this.inviting = false;
        this.inviteSuccess = response.message || (this.isLocalMode() ? 'Collaborateur créé.' : 'Invitation envoyée.');
        if (response.directCreated && response.username && response.temporaryPassword) {
          this.createdCredentials = {
            username: response.username,
            temporaryPassword: response.temporaryPassword
          };
        }
        this.inviteForm.reset();
        this.loadCollaborators();
      },
      error: (error) => {
        this.inviting = false;
        const message = error?.error?.message || 'Impossible d’envoyer l’invitation.';
        this.inviteError = message;
      }
    });
  }

  isInvalid(controlName: string): boolean {
    const control = this.inviteForm.get(controlName);
    return !!(control && control.invalid && (control.dirty || control.touched));
  }

  getError(controlName: string): string {
    const control = this.inviteForm.get(controlName);
    if (!control || !control.errors) {
      return '';
    }
    if (control.errors['required']) {
      return 'Ce champ est requis';
    }
    if (control.errors['email']) {
      return 'Email invalide';
    }
    if (control.errors['minlength']) {
      return `Minimum ${control.errors['minlength'].requiredLength} caractères`;
    }
    return 'Valeur invalide';
  }

  emailConflictsWithOrganization(): boolean {
    if (!this.organization) {
      return false;
    }
    const emailControl = this.inviteForm.get('email');
    const emailValue = emailControl?.value?.toLowerCase();
    const organizationEmail = this.organization.email?.toLowerCase();
    return !!emailValue && !!organizationEmail && emailValue === organizationEmail;
  }

  toggleCollaboratorStatus(collaborator: OrganizationCollaborator): void {
    const isCurrentlyEnabled = collaborator.enabled === true;
    const action = isCurrentlyEnabled ? 'désactiver' : 'activer';
    
    if (!confirm(`Êtes-vous sûr de vouloir ${action} ce collaborateur ?`)) {
      // Recharger les collaborateurs pour réinitialiser l'état du toggle
      this.loadCollaborators();
      return;
    }
    
    this.toggling = collaborator.keycloakUserId;
    this.inviteError = '';
    
    const operation = isCurrentlyEnabled
      ? this.organizationAccountService.disableCollaborator(collaborator.keycloakUserId)
      : this.organizationAccountService.enableCollaborator(collaborator.keycloakUserId);
    
    operation.subscribe({
      next: () => {
        this.toggling = null;
        this.loadCollaborators();
        const successMessage = isCurrentlyEnabled 
          ? 'Collaborateur désactivé avec succès' 
          : 'Collaborateur activé avec succès';
        alert(successMessage);
      },
      error: (error) => {
        this.toggling = null;
        const message = error?.error?.message || `Impossible de ${action} le collaborateur.`;
        alert('Erreur: ' + message);
        // Recharger pour réinitialiser l'état du toggle en cas d'erreur
        this.loadCollaborators();
      }
    });
  }

  deleteCollaborator(keycloakUserId: string): void {
    if (!confirm('Êtes-vous sûr de vouloir supprimer ce collaborateur ?\n\nIl perdra l\'accès à votre organisation. Son compte sera conservé (désactivé) et pourra être réactivé par une autre organisation.')) {
      return;
    }
    this.deleting = keycloakUserId;
    this.inviteError = '';
    this.organizationAccountService.deleteCollaborator(keycloakUserId).subscribe({
      next: () => {
        this.deleting = null;
        this.loadCollaborators();
        alert('Collaborateur supprimé avec succès');
      },
      error: (error) => {
        this.deleting = null;
        const message = error?.error?.message || 'Impossible de supprimer le collaborateur.';
        alert('Erreur: ' + message);
      }
    });
  }
}

