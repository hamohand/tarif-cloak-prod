import { Component, computed, inject, signal, ViewChild } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { OAuthService } from 'angular-oauth2-oidc';
import { SearchComponent } from '../search/search.component';
import { SearchStateService } from '../services/search-state.service';

/**
 * Comparateur de recherche DZ - UE : une même désignation est recherchée par l'IA
 * simultanément dans le tarif algérien (P10) et dans la nomenclature combinée UE (NC8).
 * Coût : 2 recherches (2 x 15 crédits), facturées par le service de recherche.
 */
@Component({
  selector: 'app-compare-search',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, SearchComponent],
  template: `
    <div class="compare-search">
      @if (!isAuthenticated) {
        <div class="guest-box">
          <h3>Comparateur DZ - UE réservé aux comptes connectés</h3>
          <p>Chaque comparaison lance deux recherches IA (P10 algérien et NC8 européenne) sur la même désignation.</p>
          <div class="guest-actions">
            <a routerLink="/auth/login" class="guest-login">Se connecter</a>
            <a routerLink="/auth/register" class="guest-cta">Créer un compte gratuit</a>
          </div>
        </div>
      } @else {
        <div class="search-form">
          <input
            type="text"
            [(ngModel)]="term"
            placeholder="Décrivez votre marchandise (ex : Dattes Deglet Nour, Panneaux solaires...)"
            class="search-input"
            (keydown.enter)="compare()"
          />
          <button type="button" class="search-button" (click)="compare()" [disabled]="pending() > 0 || !term.trim()">
            {{ pending() > 0 ? 'Analyse en cours...' : 'Comparer · 30 cr' }}
          </button>
        </div>

        <div class="quick-examples">
          <span class="quick-label">Exemples :</span>
          @for (ex of examples; track ex) {
            <button type="button" class="example-chip" (click)="term = ex; compare()" [disabled]="pending() > 0">{{ ex }}</button>
          }
        </div>

        <p class="cost-hint">
          Chaque comparaison lance <strong>2 recherches IA</strong> (DZ P10 + UE NC8) et consomme <strong>30 crédits</strong>.
        </p>

        @if (concordance(); as c) {
          <div class="concordance" [class.ok]="c.common.length > 0" [class.ko]="c.common.length === 0">
            @if (c.common.length > 0) {
              <span class="concordance-icon">✓</span>
              <span>HS6 concordant{{ c.common.length > 1 ? 's' : '' }} entre DZ et UE :
                @for (code of c.common; track code) { <span class="hs6-chip">{{ formatHs6(code) }}</span> }
              </span>
            } @else {
              <span class="concordance-icon">≠</span>
              <span>HS6 divergents —
                DZ : @for (code of c.dz; track code) { <span class="hs6-chip dz">{{ formatHs6(code) }}</span> }
                · UE : @for (code of c.eu; track code) { <span class="hs6-chip eu">{{ formatHs6(code) }}</span> }
              </span>
            }
          </div>
        }

        <div class="compare-cols">
          <section class="compare-col col-dz">
            <header class="col-head">
              <span class="col-code">P10</span>
              <span class="col-title">DZ Algérie</span>
              <span class="col-sub">Tarif douanier algérien · 10 chiffres</span>
            </header>
            <app-search #dzSearch
                        [embedded]="true"
                        fixedZone="DZ"
                        (hs6CodesChange)="onHs6('DZ', $event)"
                        (searchFinished)="onFinished()"></app-search>
          </section>

          <section class="compare-col col-eu">
            <header class="col-head">
              <span class="col-code">NC8</span>
              <span class="col-title">UE Europe</span>
              <span class="col-sub">Nomenclature combinée 2026 · 8 chiffres</span>
            </header>
            <app-search #euSearch
                        [embedded]="true"
                        fixedZone="EU"
                        (hs6CodesChange)="onHs6('EU', $event)"
                        (searchFinished)="onFinished()"></app-search>
          </section>
        </div>
      }
    </div>
  `,
  styles: [`
    .compare-search { animation: fadeIn 0.25s ease; }
    @keyframes fadeIn { from { opacity: 0; transform: translateY(4px); } to { opacity: 1; transform: none; } }

    .search-form {
      display: flex;
      max-width: 980px;
      margin: 0 auto 10px;
      border-radius: 12px;
      overflow: hidden;
      border: 1px solid rgba(255, 255, 255, 0.12);
      background: #0D1421;
    }

    .search-input {
      flex: 1;
      min-width: 0;
      padding: 14px 16px;
      background: transparent;
      border: none;
      color: #F8FAFC;
      font-size: 0.98rem;
      outline: none;
    }

    .search-button {
      padding: 0 22px;
      border: none;
      background: linear-gradient(90deg, #F59E0B, #3B82F6);
      color: #0B1220;
      font-weight: 800;
      font-size: 0.9rem;
      cursor: pointer;
      white-space: nowrap;
    }
    .search-button:disabled { opacity: 0.55; cursor: not-allowed; }

    .quick-examples {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 6px;
      max-width: 980px;
      margin: 0 auto 8px;
    }
    .quick-label { font-size: 0.78rem; color: #64748B; }
    .example-chip {
      padding: 4px 10px;
      border-radius: 999px;
      border: 1px solid rgba(255, 255, 255, 0.1);
      background: #0F1623;
      color: #CBD5E1;
      font-size: 0.78rem;
      cursor: pointer;
    }
    .example-chip:hover:not(:disabled) { border-color: rgba(167, 139, 250, 0.6); color: #F8FAFC; }

    .cost-hint { max-width: 980px; margin: 0 auto 14px; font-size: 0.8rem; color: #94A3B8; }

    .concordance {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 8px;
      padding: 10px 14px;
      margin-bottom: 14px;
      border-radius: 10px;
      font-size: 0.86rem;
    }
    .concordance.ok { background: rgba(16, 185, 129, 0.1); border: 1px solid rgba(16, 185, 129, 0.35); color: #A7F3D0; }
    .concordance.ko { background: rgba(245, 158, 11, 0.08); border: 1px solid rgba(245, 158, 11, 0.35); color: #FDE68A; }
    .concordance-icon { font-weight: 800; font-size: 1rem; }
    .hs6-chip {
      display: inline-block;
      margin: 0 2px;
      padding: 1px 7px;
      border-radius: 6px;
      background: rgba(255, 255, 255, 0.08);
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      font-size: 0.78rem;
      color: #F8FAFC;
    }
    .hs6-chip.dz { background: rgba(245, 158, 11, 0.18); }
    .hs6-chip.eu { background: rgba(59, 130, 246, 0.18); }

    .compare-cols {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 14px;
      align-items: start;
    }

    .compare-col {
      min-width: 0;
      padding: 12px;
      border-radius: 14px;
      background: #0B111C;
      border: 1px solid rgba(255, 255, 255, 0.07);
    }
    .col-dz { border-top: 3px solid #F59E0B; }
    .col-eu { border-top: 3px solid #3B82F6; }

    .col-head { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px; margin-bottom: 10px; }
    .col-code {
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      font-size: 0.75rem;
      font-weight: 700;
      padding: 1px 7px;
      border-radius: 6px;
    }
    .col-dz .col-code { background: rgba(245, 158, 11, 0.16); color: #FCD34D; }
    .col-eu .col-code { background: rgba(59, 130, 246, 0.16); color: #93C5FD; }
    .col-title { font-weight: 700; color: #F1F5F9; }
    .col-sub { font-size: 0.75rem; color: #64748B; }

    .guest-box {
      max-width: 640px;
      margin: 10px auto;
      padding: 22px;
      border-radius: 14px;
      text-align: center;
      background: #0F1623;
      border: 1px solid rgba(167, 139, 250, 0.35);
    }
    .guest-box h3 { margin: 0 0 8px; color: #F1F5F9; }
    .guest-box p { margin: 0 0 14px; color: #94A3B8; font-size: 0.9rem; }
    .guest-actions { display: flex; justify-content: center; gap: 10px; flex-wrap: wrap; }
    .guest-login, .guest-cta {
      padding: 8px 14px;
      border-radius: 8px;
      font-weight: 700;
      font-size: 0.86rem;
      text-decoration: none;
    }
    .guest-login { border: 1px solid rgba(255, 255, 255, 0.15); color: #E2E8F0; }
    .guest-cta { background: #F59E0B; color: #0B1220; }

    @media (max-width: 1000px) {
      .compare-cols { grid-template-columns: 1fr; }
    }

    @media (max-width: 720px) {
      .search-form { flex-direction: column; }
      .search-button { padding: 12px; }
    }
  `]
})
export class CompareSearchComponent {
  @ViewChild('dzSearch') dzSearch?: SearchComponent;
  @ViewChild('euSearch') euSearch?: SearchComponent;

  private oauthService = inject(OAuthService);
  private state = inject(SearchStateService);

  term = this.state.compareSearchTerm;
  readonly pending = signal(0);
  private readonly dzHs6 = signal<string[]>([]);
  private readonly euHs6 = signal<string[]>([]);

  readonly examples = ['Dattes Deglet Nour', 'Panneaux solaires photovoltaïques', 'Huile d\'olive vierge extra'];

  readonly concordance = computed(() => {
    const dz = this.dzHs6();
    const eu = this.euHs6();
    if (this.pending() > 0 || dz.length === 0 || eu.length === 0) {
      return null;
    }
    const euSet = new Set(eu);
    return { common: dz.filter(c => euSet.has(c)), dz, eu };
  });

  get isAuthenticated(): boolean {
    return this.oauthService.hasValidAccessToken();
  }

  compare(): void {
    const trimmed = this.term.trim();
    if (!trimmed || this.pending() > 0 || !this.dzSearch || !this.euSearch) {
      return;
    }
    this.pending.set(2);
    this.dzHs6.set([]);
    this.euHs6.set([]);
    this.state.compareSearchTerm = trimmed;
    this.dzSearch.runSearch(trimmed);
    this.euSearch.runSearch(trimmed);
  }

  onHs6(zone: 'DZ' | 'EU', codes: string[]): void {
    // Différé : les enfants émettent pendant leur initialisation (restauration d'état).
    Promise.resolve().then(() => (zone === 'DZ' ? this.dzHs6 : this.euHs6).set(codes));
  }

  onFinished(): void {
    Promise.resolve().then(() => this.pending.update(n => Math.max(0, n - 1)));
  }

  formatHs6(code: string): string {
    return code.length === 6 ? `${code.substring(0, 4)}.${code.substring(4)}` : code;
  }
}
