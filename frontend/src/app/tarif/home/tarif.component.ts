import { Component, DestroyRef, inject, signal } from '@angular/core';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { CommonModule, AsyncPipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { combineLatest, of } from 'rxjs';
import { catchError, filter, map, shareReplay, switchMap } from 'rxjs/operators';
import { AuthService } from '../../core/services/auth.service';
import { OrganizationAccountService } from '../../core/services/organization-account.service';
import { SEARCH_REFS, SearchCategory, SearchMode, SearchRef, SearchStateService } from '../services/search-state.service';
import { environment } from '../../../environments/environment';

interface RefDef {
  id: SearchRef;
  code: string;
  label: string;
  sub: string;
}

interface ModeDef {
  id: SearchMode;
  label: string;
}

/** Crédits par recherche IA (alignés sur credits.* de application.yml). */
const SEARCH_CREDITS: Record<SearchRef, number> = { hs6: 10, dz: 15, ue: 15, comparateur: 30 };
/** Crédits par ligne en batch (demi-tarif, arrondi au supérieur). */
const BATCH_CREDITS: Record<SearchRef, number> = { hs6: 5, dz: 8, ue: 8, comparateur: 16 };

@Component({
  selector: 'app-tarif-shell',
  standalone: true,
  imports: [RouterOutlet, RouterLink, CommonModule, AsyncPipe],
  template: `
    <div class="tarif-shell">
      <header class="tarif-header">
        <span class="header-kicker">
          <span class="trust-dot"></span>
          Nomenclature officielle · DGD &amp; EUR-Lex
        </span>
        <h1>Nomenclature Douanière &amp; Recherche Tarifaire</h1>
        <p class="subtitle">
          Algérie (P10 · DD, TVA, UQN, FAP) &amp; Union Européenne (NC8 2026 · TDC) — recherche, décodage et alignement HS6.
        </p>
      </header>

      <!-- Niveau 1 : catégorie -->
      <nav class="cat-tabs" aria-label="Catégorie de recherche">
        <a class="cat-tab cat-code"
           [class.active]="category() === 'code'"
           [routerLink]="categoryLink('code')">
          <span class="cat-icon" aria-hidden="true">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="11" cy="11" r="7"/><line x1="21" y1="21" x2="16.65" y2="16.65"/></svg>
          </span>
          <span class="cat-text">
            <span class="cat-title">Recherche de code tarifaire</span>
            <span class="cat-sub">À partir d'une désignation de marchandise · analyse IA</span>
          </span>
          @if (isExhausted$ | async) {
            <span class="cat-badge cat-badge-exhausted">Épuisé</span>
          }
        </a>
        <a class="cat-tab cat-decode"
           [class.active]="category() === 'decodage'"
           [routerLink]="categoryLink('decodage')">
          <span class="cat-icon" aria-hidden="true">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 7h16M4 12h10M4 17h7"/><path d="M17 15l2 2 3-4"/></svg>
          </span>
          <span class="cat-text">
            <span class="cat-title">Recherche de désignation - décodage</span>
            <span class="cat-sub">À partir d'un code · hiérarchie et données officielles</span>
          </span>
          <span class="cat-badge cat-badge-free">{{ (isAuthenticated$ | async) ? 'Gratuit' : 'Aperçu' }}</span>
        </a>
      </nav>

      <!-- Niveau 2 : référentiel -->
      <div class="ref-grid" role="tablist" aria-label="Référentiel">
        @for (r of refs(); track r.id) {
          <a class="ref-card"
             role="tab"
             [attr.aria-selected]="ref() === r.id"
             [class]="'ref-card ref-' + r.id"
             [class.active]="ref() === r.id"
             [routerLink]="refLink(r.id)">
            <span class="ref-top">
              <span class="ref-code">{{ r.code }}</span>
              <span class="ref-cost" [class.ref-cost-free]="category() === 'decodage'" [class.ref-cost-exhausted]="category() === 'code' && (isExhausted$ | async)">
                {{ refCostLabel(r.id, (isAuthenticated$ | async) === true, (isExhausted$ | async) === true) }}
              </span>
            </span>
            <span class="ref-label">{{ r.label }}</span>
            <span class="ref-sub">{{ r.sub }}</span>
          </a>
        }
      </div>

      <!-- Niveau 3 : mode -->
      <div class="mode-row">
        <span class="mode-row-label">{{ category() === 'code' ? 'Mode de recherche' : 'Mode de décodage' }}</span>
        <div class="mode-seg" role="tablist" aria-label="Mode">
          @for (m of modes(); track m.id) {
            @if (isModeComingSoon(m.id)) {
              <span class="mode-pill disabled" title="Disponible prochainement pour le comparateur">
                {{ m.label }} <span class="mode-cost">Bientôt</span>
              </span>
            } @else {
              <a class="mode-pill"
                 role="tab"
                 [attr.aria-selected]="mode() === m.id"
                 [class.active]="mode() === m.id"
                 [class.locked]="isModeLocked(m.id, (isAuthenticated$ | async) === true)"
                 [attr.title]="isModeLocked(m.id, (isAuthenticated$ | async) === true) ? 'Connectez-vous pour accéder à ce mode' : null"
                 [routerLink]="modeLink(m.id)">
                @if (isModeLocked(m.id, (isAuthenticated$ | async) === true)) {
                  <svg class="lock-icon" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" aria-hidden="true"><rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/></svg>
                }
                {{ m.label }}
                <span class="mode-cost">{{ modeCostLabel(m.id, (isAuthenticated$ | async) === true) }}</span>
              </a>
            }
          }
        </div>
      </div>

      @if ((isExhausted$ | async) && category() === 'code') {
        <div class="exhausted-info-bar" role="status">
          <span>
            Quota de recherche IA épuisé — la catégorie <strong>Recherche de désignation - décodage</strong> reste gratuite et illimitée.
          </span>
          <div class="exhausted-actions">
            <a routerLink="/recherche/decodage/dz/code" class="exhausted-free-btn">Décodage par code</a>
            <a routerLink="/recherche/decodage/comparateur/code" class="exhausted-free-btn">Comparateur de codes DZ ↔ UE</a>
            @if ((isOrganizationAccount$ | async) && !isBetaMode) {
              <a routerLink="/choose-plan" class="exhausted-plan-btn">Gérer mon plan</a>
            }
          </div>
        </div>
      }

      <div class="tarif-main">
        <router-outlet></router-outlet>
      </div>

      <footer class="tarif-footer">
        <p>&copy; 2025-2026 Enclume-Numérique — Données officielles DGD / EUR-Lex (NC 2026) / OMD</p>
      </footer>
    </div>
  `,
  styles: [`
    :host {
      display: block;
      min-height: 100vh;
      background: var(--neu-bg, #070B14);
      color: #E2E8F0;
    }

    .tarif-shell {
      max-width: 1140px;
      margin: 0 auto;
      padding: 20px 20px 32px;
      display: flex;
      flex-direction: column;
      min-height: calc(100vh - 64px);
    }

    .tarif-header { margin-bottom: 16px; }

    .header-kicker {
      display: inline-flex;
      align-items: center;
      gap: 7px;
      font-family: var(--font-sans, 'Inter', sans-serif);
      font-size: 0.74rem;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.06em;
      color: #34D399;
      margin-bottom: 6px;
    }

    .trust-dot {
      width: 6px;
      height: 6px;
      border-radius: 50%;
      background: #10B981;
      box-shadow: 0 0 8px rgba(16, 185, 129, 0.75);
    }

    .tarif-header h1 {
      margin: 0 0 6px;
      color: #F8FAFC;
      font-family: var(--font-serif, 'Source Serif 4', Georgia, serif);
      font-size: 1.75rem;
      font-weight: 700;
      letter-spacing: -0.015em;
    }

    .subtitle {
      margin: 0;
      color: #94A3B8;
      font-size: 0.9rem;
      line-height: 1.45;
    }

    /* ── Niveau 1 : catégories ── */
    .cat-tabs {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 0;
      border-bottom: 1px solid rgba(255, 255, 255, 0.1);
      margin-bottom: 16px;
    }

    .cat-tab {
      position: relative;
      display: flex;
      align-items: center;
      gap: 14px;
      padding: 16px 18px 15px;
      text-decoration: none;
      color: #94A3B8;
      border-bottom: 4px solid transparent;
      margin-bottom: -1px;
      transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
      border-radius: 12px 12px 0 0;
    }

    .cat-tab:hover { background: rgba(255, 255, 255, 0.03); color: #E2E8F0; }

    .cat-icon {
      flex-shrink: 0;
      width: 42px;
      height: 42px;
      border-radius: 11px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      background: rgba(255, 255, 255, 0.05);
      border: 1px solid rgba(255, 255, 255, 0.08);
    }

    .cat-text { display: flex; flex-direction: column; gap: 3px; min-width: 0; }

    .cat-title {
      font-family: var(--font-serif, 'Source Serif 4', Georgia, serif);
      font-size: 1.2rem;
      font-weight: 700;
      letter-spacing: -0.01em;
      color: inherit;
    }

    .cat-sub { font-size: 0.8rem; color: #64748B; }

    .cat-code.active {
      color: #FCD34D;
      border-bottom-color: #F59E0B;
      background: linear-gradient(180deg, rgba(245, 158, 11, 0.09), rgba(245, 158, 11, 0));
    }
    .cat-code.active .cat-icon { background: rgba(245, 158, 11, 0.16); border-color: rgba(245, 158, 11, 0.45); }

    .cat-decode.active {
      color: #6EE7B7;
      border-bottom-color: #10B981;
      background: linear-gradient(180deg, rgba(16, 185, 129, 0.09), rgba(16, 185, 129, 0));
    }
    .cat-decode.active .cat-icon { background: rgba(16, 185, 129, 0.16); border-color: rgba(16, 185, 129, 0.45); }

    .cat-badge {
      margin-left: auto;
      font-size: 0.7rem;
      font-weight: 700;
      padding: 2px 9px;
      border-radius: 999px;
      white-space: nowrap;
    }
    .cat-badge-free { background: rgba(16, 185, 129, 0.16); color: #34D399; border: 1px solid rgba(16, 185, 129, 0.3); }
    .cat-badge-exhausted { background: rgba(239, 68, 68, 0.16); color: #FCA5A5; border: 1px solid rgba(239, 68, 68, 0.3); }

    /* ── Niveau 2 : référentiels ── */
    .ref-grid {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: 10px;
      margin-bottom: 14px;
    }

    .ref-card {
      --accent: #94A3B8;
      --accent-bg: rgba(148, 163, 184, 0.12);
      display: flex;
      flex-direction: column;
      gap: 5px;
      padding: 12px 14px;
      border-radius: 12px;
      background: #0F1623;
      border: 1px solid rgba(255, 255, 255, 0.08);
      text-decoration: none;
      color: #CBD5E1;
      transition: border-color 0.15s ease, box-shadow 0.15s ease, transform 0.15s ease;
    }

    .ref-card:hover { border-color: var(--accent); transform: translateY(-1px); }

    .ref-card.active {
      border-color: var(--accent);
      background: linear-gradient(180deg, var(--accent-bg), #0F1623 75%);
      box-shadow: 0 0 0 1px var(--accent), 0 6px 18px -8px var(--accent);
    }

    .ref-hs6 { --accent: #94A3B8; --accent-bg: rgba(148, 163, 184, 0.14); }
    .ref-dz { --accent: #F59E0B; --accent-bg: rgba(245, 158, 11, 0.14); }
    .ref-ue { --accent: #3B82F6; --accent-bg: rgba(59, 130, 246, 0.14); }
    .ref-comparateur { --accent: #A78BFA; --accent-bg: rgba(139, 92, 246, 0.12); }
    .ref-comparateur .ref-code {
      background: linear-gradient(90deg, rgba(245, 158, 11, 0.25), rgba(59, 130, 246, 0.25));
    }

    .ref-top { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 4px 8px; }

    .ref-code {
      white-space: nowrap;
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      font-size: 0.78rem;
      font-weight: 700;
      padding: 2px 7px;
      border-radius: 6px;
      background: var(--accent-bg);
      color: var(--accent);
      letter-spacing: 0.02em;
    }
    .ref-comparateur .ref-code { color: #E2E8F0; }

    .ref-cost {
      font-size: 0.68rem;
      font-weight: 700;
      padding: 1px 7px;
      border-radius: 999px;
      background: rgba(255, 255, 255, 0.06);
      color: #94A3B8;
      white-space: nowrap;
    }
    .ref-cost-free { background: rgba(16, 185, 129, 0.14); color: #34D399; }
    .ref-cost-exhausted { background: rgba(239, 68, 68, 0.16); color: #FCA5A5; }

    .ref-label { font-size: 0.92rem; font-weight: 700; color: #F1F5F9; }
    .ref-card.active .ref-label { color: #FFFFFF; }
    .ref-sub { font-size: 0.74rem; color: #64748B; line-height: 1.35; }

    /* ── Niveau 3 : modes ── */
    .mode-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 10px;
      margin-bottom: 18px;
    }

    .mode-row-label {
      font-size: 0.7rem;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.06em;
      color: #64748B;
    }

    .mode-seg {
      display: inline-flex;
      flex-wrap: wrap;
      gap: 3px;
      padding: 3px;
      border-radius: 9px;
      background: #0D1421;
      border: 1px solid rgba(255, 255, 255, 0.08);
    }

    .mode-pill {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 5px 11px;
      border-radius: 7px;
      font-size: 0.8rem;
      font-weight: 600;
      color: #94A3B8;
      text-decoration: none;
      cursor: pointer;
      white-space: nowrap;
      transition: background 0.15s ease, color 0.15s ease;
    }
    .mode-pill:hover { color: #F8FAFC; background: rgba(255, 255, 255, 0.05); }
    .mode-pill.active { background: rgba(255, 255, 255, 0.1); color: #F8FAFC; }
    .mode-pill.locked { opacity: 0.7; }
    .mode-pill.disabled { opacity: 0.45; cursor: not-allowed; }
    .mode-pill.disabled:hover { background: transparent; color: #94A3B8; }

    .mode-cost { font-size: 0.66rem; font-weight: 600; color: #64748B; }
    .mode-pill.active .mode-cost { color: #CBD5E1; }
    .lock-icon { flex-shrink: 0; }

    /* ── Quota épuisé ── */
    .exhausted-info-bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      padding: 11px 14px;
      margin-bottom: 16px;
      border-radius: 10px;
      background: rgba(16, 185, 129, 0.09);
      border: 1px solid rgba(16, 185, 129, 0.3);
      color: #E2E8F0;
      font-size: 0.86rem;
    }

    .exhausted-actions { display: flex; flex-wrap: wrap; gap: 8px; }

    .exhausted-free-btn {
      padding: 5px 11px;
      border-radius: 7px;
      background: rgba(16, 185, 129, 0.18);
      border: 1px solid rgba(16, 185, 129, 0.4);
      color: #34D399;
      font-weight: 700;
      font-size: 0.8rem;
      text-decoration: none;
    }
    .exhausted-free-btn:hover { background: rgba(16, 185, 129, 0.28); }

    .exhausted-plan-btn {
      padding: 5px 11px;
      border-radius: 7px;
      background: rgba(245, 158, 11, 0.16);
      border: 1px solid rgba(245, 158, 11, 0.4);
      color: #FCD34D;
      font-weight: 700;
      font-size: 0.8rem;
      text-decoration: none;
    }
    .exhausted-plan-btn:hover { background: rgba(245, 158, 11, 0.26); }

    .tarif-main { flex-grow: 1; }

    .tarif-footer {
      margin-top: 28px;
      padding-top: 14px;
      border-top: 1px solid rgba(255, 255, 255, 0.06);
      text-align: center;
      color: #64748B;
      font-size: 0.82rem;
    }

    @media (max-width: 900px) {
      .ref-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
    }

    @media (max-width: 720px) {
      .tarif-shell { padding: 14px 12px 24px; }
      .tarif-header h1 { font-size: 1.45rem; }
      .cat-tabs { grid-template-columns: 1fr; }
      .cat-tab { padding: 12px; }
      .cat-title { font-size: 1.05rem; }
      .cat-sub { display: none; }
    }
  `]
})
export class TarifComponent {
  private authService = inject(AuthService);
  private organizationAccountService = inject(OrganizationAccountService);
  private router = inject(Router);
  private destroyRef = inject(DestroyRef);
  public state = inject(SearchStateService);

  isAuthenticated$ = this.authService.isAuthenticated();
  isOrganizationAccount$ = this.authService.isOrganizationAccount();
  isCollaboratorAccount$ = this.authService.isCollaboratorAccount();
  isBetaMode = environment.betaMode === true;

  readonly category = signal<SearchCategory>('code');
  readonly ref = signal<SearchRef>('dz');
  readonly mode = signal<SearchMode>('produit');

  private readonly codeRefs: RefDef[] = [
    { id: 'hs6', code: 'HS6', label: 'HScode international', sub: '6 chiffres · Système harmonisé OMD' },
    { id: 'dz', code: 'P10', label: 'DZ Algérie - P10', sub: '10 chiffres · DD, TVA, UQN, FAP' },
    { id: 'ue', code: 'NC8', label: 'UE Europe - NC8', sub: '8 chiffres · NC 2026, droit TDC' },
    { id: 'comparateur', code: 'DZ ⇄ UE', label: 'Comparateur DZ - UE', sub: 'P10 + NC8 · 2 résultats côte à côte' }
  ];

  private readonly decodeRefs: RefDef[] = [
    { id: 'hs6', code: 'HS6', label: 'HScode international', sub: 'Code de 2 à 6 chiffres' },
    { id: 'dz', code: 'P10', label: 'DZ Algérie - P10', sub: 'Code de 2 à 10 chiffres · taxes DZ' },
    { id: 'ue', code: 'NC8', label: 'UE Europe - NC8', sub: 'Code de 2 à 8 chiffres · droit TDC' },
    { id: 'comparateur', code: 'DZ ⇄ UE', label: 'Comparateur DZ ↔ UE', sub: 'Concordance HS6 des deux nomenclatures' }
  ];

  private readonly codeModes: ModeDef[] = [
    { id: 'produit', label: 'Par produit' },
    { id: 'liste', label: 'Liste en temps réel' },
    { id: 'batch', label: 'Liste en batch' }
  ];

  private readonly decodeModes: ModeDef[] = [
    { id: 'code', label: 'Par code' },
    { id: 'liste', label: 'Par liste de codes' }
  ];

  canMakeRequests$ = combineLatest([
    this.isAuthenticated$,
    this.isOrganizationAccount$,
    this.isCollaboratorAccount$
  ]).pipe(
    switchMap(([isAuth, isOrg, isCollab]) => {
      if (!isAuth || (!isOrg && !isCollab)) {
        return of(true);
      }
      return this.organizationAccountService.getOrganizationStatus().pipe(
        map(status => status.canMakeRequests),
        catchError(() => of(true))
      );
    }),
    shareReplay({ bufferSize: 1, refCount: true })
  );

  isExhausted$ = combineLatest([
    this.isAuthenticated$,
    this.isOrganizationAccount$,
    this.isCollaboratorAccount$,
    this.canMakeRequests$
  ]).pipe(
    map(([isAuth, isOrg, isCollab, canMake]) => isAuth && (isOrg || isCollab) && !canMake),
    shareReplay({ bufferSize: 1, refCount: true })
  );

  constructor() {
    this.syncFromUrl(this.router.url);
    this.router.events
      .pipe(
        filter((e): e is NavigationEnd => e instanceof NavigationEnd),
        takeUntilDestroyed(this.destroyRef)
      )
      .subscribe(e => this.syncFromUrl(e.urlAfterRedirects));
  }

  refs(): RefDef[] {
    return this.category() === 'code' ? this.codeRefs : this.decodeRefs;
  }

  modes(): ModeDef[] {
    const list = this.category() === 'code' ? this.codeModes : this.decodeModes;
    if (this.isBetaMode && this.category() === 'code') {
      return list.filter(m => m.id === 'produit');
    }
    return list;
  }

  categoryLink(cat: SearchCategory): string {
    const r = this.ref();
    return cat === 'code' ? `/recherche/code/${r}/produit` : `/recherche/decodage/${r}/code`;
  }

  refLink(r: SearchRef): string {
    const cat = this.category();
    let m = this.mode();
    if (cat === 'code') {
      if (r === 'comparateur' || m === 'code' || (this.isBetaMode && m !== 'produit')) {
        m = 'produit';
      }
    } else if (m !== 'liste') {
      m = 'code';
    }
    return `/recherche/${cat}/${r}/${m}`;
  }

  modeLink(m: SearchMode): string {
    return `/recherche/${this.category()}/${this.ref()}/${m}`;
  }

  /** Comparateur en modes Liste / Batch : prévu au lot 2. */
  isModeComingSoon(m: SearchMode): boolean {
    return this.category() === 'code' && this.ref() === 'comparateur' && (m === 'liste' || m === 'batch');
  }

  isModeLocked(m: SearchMode, isAuth: boolean): boolean {
    return !isAuth && (m === 'liste' || m === 'batch');
  }

  refCostLabel(r: SearchRef, isAuth: boolean, isExhausted: boolean): string {
    if (this.category() === 'decodage') {
      return isAuth ? 'Gratuit' : 'Aperçu · 3/j';
    }
    if (isExhausted) {
      return 'Épuisé';
    }
    if (!isAuth) {
      return r === 'comparateur' ? 'Connexion requise' : 'Essai';
    }
    return r === 'comparateur' ? `${SEARCH_CREDITS[r]} cr · 2 résultats` : `${SEARCH_CREDITS[r]} cr`;
  }

  modeCostLabel(m: SearchMode, isAuth: boolean): string {
    if (this.category() === 'decodage') {
      if (m === 'liste') {
        return isAuth ? '200 codes max' : 'Connexion';
      }
      return isAuth ? 'Gratuit' : 'Aperçu';
    }
    const r = this.ref();
    switch (m) {
      case 'produit':
        return isAuth ? `${SEARCH_CREDITS[r]} cr` : (r === 'comparateur' ? 'Connexion' : 'Essai');
      case 'liste':
        return `${SEARCH_CREDITS[r]} cr/ligne`;
      case 'batch':
        return `Demi-tarif · ${BATCH_CREDITS[r]} cr/ligne`;
      default:
        return '';
    }
  }

  private syncFromUrl(url: string): void {
    const path = (url || '').split(/[?#]/)[0];
    const parts = path.split('/').filter(Boolean);
    // /recherche/{categorie}/{referentiel}/{mode}
    if (parts[0] !== 'recherche') {
      return;
    }
    const cat: SearchCategory = parts[1] === 'decodage' ? 'decodage' : 'code';
    const ref = (SEARCH_REFS as string[]).includes(parts[2]) ? (parts[2] as SearchRef) : 'dz';
    const fallbackMode: SearchMode = cat === 'code' ? 'produit' : 'code';
    const allowed: SearchMode[] = cat === 'code' ? ['produit', 'liste', 'batch'] : ['code', 'liste'];
    const mode = allowed.includes(parts[3] as SearchMode) ? (parts[3] as SearchMode) : fallbackMode;
    this.category.set(cat);
    this.ref.set(ref);
    this.mode.set(mode);
  }
}
