import { Component, EventEmitter, inject, Input, OnDestroy, OnInit, Output } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { OAuthService } from 'angular-oauth2-oidc';
import { AuthService } from '../../core/services/auth.service';
import { defer, forkJoin, Observable, of, Subscription } from 'rxjs';
import { catchError, map, retry, shareReplay, switchMap } from 'rxjs/operators';
import { DecodeResult, NeighborAlternative, NeighborComparisonResponse, RegulatoryData, SearchService } from '../services/search.service';
import { SearchResultItem, SearchStateService, TariffZone } from '../services/search-state.service';
import { CustomsCardComponent } from '../components/customs-card/customs-card.component';
import { environment } from '../../../environments/environment';

interface GroupedP10 {
  code: string;
  formattedCode?: string;
  checkDigit?: string;
  description: string;
  justification: string | null;
  titres: string[] | null;
  fullTitres: string[];
  regulatoryData?: RegulatoryData;
  enriched: boolean;
  glossary?: Record<string, string>;
}

interface GroupedP6 {
  code: string;
  description: string;
  justification: string | null;
  codes10: GroupedP10[];
  glossary?: Record<string, string>;
}

interface GroupedP4 {
  code: string;
  description: string;
  justification: string | null;
  codes6: GroupedP6[];
}

@Component({
  selector: 'app-search',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, CustomsCardComponent],
  template: `
    <div class="search-container" [class.embedded]="embedded">
      @if (!embedded) {
      <!-- Bandeau aperçu découverte pour visiteurs non connectés -->
      @if (!isAuthenticated) {
        <div class="guest-banner">
          <div class="guest-banner-info">
            <span class="guest-pill">Aperçu sans compte</span>
            @if ((guestTrialsRemaining$ | async); as rem) {
              <span>Il vous reste <strong>{{ rem }}</strong> recherche{{ rem > 1 ? 's' : '' }} découverte sans compte aujourd'hui · Ouvrez un compte entreprise gratuit pour continuer.</span>
            } @else if ((guestTrialsRemaining$ | async) === 0) {
              <span>Votre essai découverte du jour est utilisé · Créez un compte entreprise gratuit ou connectez-vous pour poursuivre.</span>
            } @else {
              <span>1 recherche découverte offerte sans compte · Créez un compte entreprise gratuit pour accéder à votre espace.</span>
            }
          </div>
          <div class="guest-actions">
            <a routerLink="/auth/login" class="guest-login">Se connecter</a>
            <a routerLink="/auth/register" class="guest-cta">Créer un compte gratuit</a>
          </div>
        </div>
      }

      <div class="search-form">
        <input
          type="text"
          [(ngModel)]="searchTerm"
          [placeholder]="endpoint === 'positions10' && zone === 'EU'
            ? 'Décrivez votre marchandise pour la NC8 UE (ex : Chevaux reproducteurs, Panneaux solaires...)'
            : 'Décrivez votre marchandise (ex : Chevaux pur sang arabe, Canards sauvages, Dattes...)'"
          class="search-input"
          (keydown.enter)="search()"
        />
        <button
          type="button"
          (click)="search()"
          class="search-button"
          [disabled]="isLoading || !searchTerm.trim()"
        >
          {{ isLoading ? 'Analyse en cours...' : 'Rechercher' }}
        </button>
      </div>

      <div class="quick-examples">
        <span class="quick-label">Exemples :</span>
        @for (ex of exampleQueries; track ex) {
          <button type="button" class="example-chip" (click)="searchExample(ex)">{{ ex }}</button>
        }
      </div>
      }

      @if (isLoading) {
        <div class="loading">{{ loadingStageLabel }}</div>
      }

      @if (error) {
        <div class="error">
          <p>{{ error }}</p>
          @if (!isAuthenticated) {
            <div class="error-actions">
              <a routerLink="/auth/register" class="error-cta">Créer un compte entreprise gratuit →</a>
              <a routerLink="/auth/login" class="error-link">Se connecter</a>
            </div>
          } @else if (errorStatus === 429) {
            <div class="error-actions">
              <a routerLink="/recherche/decodage/dz/code" class="error-free-btn">Décodage par code (gratuit)</a>
              <a routerLink="/recherche/decodage/comparateur/code" class="error-free-btn">Comparateur de codes DZ ↔ UE (gratuit)</a>
              @if (isOrganizationAccount && !isBetaMode) {
                <a routerLink="/choose-plan" class="error-cta">Gérer mon plan</a>
              }
            </div>
          }
        </div>
      }

      @if (groupedResults && !isLoading) {
        <div class="results">
          <h3>Résultats officiels</h3>

          @if (groupedResults.length === 0) {
            <p class="no-results">Aucune position trouvée pour cette désignation. Essayez des termes plus précis.</p>
          }

          @for (g4 of groupedResults; track g4.code) {
            <div class="result-card">
              <div class="level level-position4">
                <span class="level-label">Position 4</span>
                <span class="level-code">{{ g4.code }}</span>
                <span class="level-desc">{{ g4.description }}</span>
              </div>
              @if (g4.justification) {
                <div class="position-justif">{{ g4.justification }}</div>
              }

              @for (p6 of g4.codes6; track p6.code) {
                @if (endpoint === 'positions6') {
                  <app-customs-card
                    [code]="p6.code"
                    [zone]="zone"
                    [description]="p6.description"
                    [position4]="{ code: g4.code, description: g4.description }"
                    [showPosition4]="false"
                    [justification]="p6.justification"
                    [highlight]="true"
                    (hs6MatchRequest)="onHs6Match($event)">
                  </app-customs-card>
                } @else {
                  <div class="hs6-subheader">
                    <span class="hs6-tag">HS6 {{ p6.code }}</span>
                    <span class="hs6-desc">{{ p6.description }}</span>
                  </div>
                  @if (p6.justification) {
                    <div class="hs6-justif">{{ p6.justification }}</div>
                  }

                  @let featured = getFeaturedP10(p6);
                  @let siblings = getSiblingP10(p6);

                  <div class="featured-stack">
                    @for (p10 of featured; track p10.code) {
                      <app-customs-card
                        [code]="p10.code"
                        [formattedCode]="p10.formattedCode"
                        [checkDigit]="p10.checkDigit"
                        [zone]="zone"
                        [description]="p10.description"
                        [titles]="p10.fullTitres"
                        [position4]="{ code: g4.code, description: g4.description }"
                        [showPosition4]="false"
                        [justification]="p10.justification"
                        [regulatoryData]="p10.regulatoryData"
                        [glossary]="p10.glossary || p6.glossary"
                        [enriched]="p10.enriched"
                        [highlight]="!!p10.justification"
                        (hs6MatchRequest)="onHs6Match($event)">
                      </app-customs-card>
                    }
                  </div>

                  @if (siblings.length > 0) {
                    <details class="siblings-accordion">
                      <summary>
                        Voir les {{ siblings.length }} autre{{ siblings.length > 1 ? 's' : '' }} sous-position{{ siblings.length > 1 ? 's' : '' }} officielle{{ siblings.length > 1 ? 's' : '' }} sous {{ p6.code }}
                      </summary>
                      <div class="siblings-table-wrap">
                        <table>
                          <thead>
                            <tr>
                              <th>{{ zone === 'EU' ? 'Code NC8' : 'Code P10' }}</th>
                              <th>Désignation</th>
                              @if (zone === 'EU') {
                                <th>Droit TDC</th>
                                <th>Unité suppl.</th>
                              } @else {
                                <th>DD / TVA</th>
                                <th>FAP</th>
                              }
                            </tr>
                          </thead>
                          <tbody>
                            @for (p10 of siblings; track p10.code) {
                              @if (p10.titres && p10.titres.length > 0) {
                                <tr class="titre-row">
                                  <td colspan="4" class="titres-cell">
                                    @for (titre of p10.titres; track titre) {
                                      <div class="titre-p10">{{ titre }}</div>
                                    }
                                  </td>
                                </tr>
                              }
                              <tr>
                                <td class="code-cell p10">
                                  {{ p10.formattedCode || p10.code }}
                                  @if (p10.checkDigit) {
                                    <span class="mini-key">{{ p10.checkDigit }}</span>
                                  }
                                </td>
                                <td class="desc-cell">{{ p10.description }}</td>
                                @if (zone === 'EU') {
                                  <td class="tax-cell">{{ formatSiblingDuty(p10.regulatoryData?.dd) }}</td>
                                  <td class="fap-cell">{{ p10.regulatoryData?.uqn || '—' }}</td>
                                } @else {
                                  <td class="tax-cell">
                                    @if (p10.regulatoryData?.dd || p10.regulatoryData?.tva) {
                                      {{ formatSiblingDuty(p10.regulatoryData?.dd) }} / {{ formatSiblingDuty(p10.regulatoryData?.tva) }}
                                    } @else {
                                      —
                                    }
                                  </td>
                                  <td class="fap-cell">
                                    {{ p10.regulatoryData?.fap?.join(', ') || '—' }}
                                  </td>
                                }
                              </tr>
                            }
                          </tbody>
                        </table>
                      </div>
                    </details>
                  }
                }
              }
            </div>
          }

          @if (!embedded && groupedResults.length > 0) {
            <div class="neighbor-compare-section">
              @if (isAuthenticated) {
                <div class="neighbor-compare-bar">
                  <button
                    type="button"
                    class="neighbor-compare-btn"
                    (click)="compareWithNeighbors()"
                    [disabled]="isComparingNeighbors || !!comparisonResult">
                    {{ isComparingNeighbors
                      ? 'Analyse comparative en cours...'
                      : (comparisonResult ? 'Comparaison avec les codes voisins effectuée' : 'Comparer avec les codes voisins (5 crédits)') }}
                  </button>
                  <span class="neighbor-compare-hint">
                    Contre-vérifie jusqu'à 3 codes SH6 concurrents à partir des libellés et notes légales de la nomenclature.
                  </span>
                </div>
              } @else {
                <div class="neighbor-compare-bar guest">
                  <button
                    type="button"
                    class="neighbor-compare-btn disabled-guest"
                    disabled
                    title="Créez un compte gratuit pour comparer avec les codes voisins">
                    Comparer avec les codes voisins (5 crédits)
                  </button>
                  <span class="neighbor-compare-guest-msg">
                    Créez un compte gratuit pour comparer avec les codes voisins ·
                    <a routerLink="/auth/register" class="neighbor-guest-link">Créer un compte gratuit →</a>
                  </span>
                </div>
              }

              @if (comparisonError) {
                <div class="neighbor-error">{{ comparisonError }}</div>
              }

              @if (comparisonResult) {
                <div class="neighbor-panel" [class.needs-review]="comparisonResult.statut === 'A_VERIFIER'">
                  <div class="neighbor-panel-header">
                    <span class="neighbor-status-badge"
                          [class.confirmed]="comparisonResult.statut === 'CONFIRME'"
                          [class.review]="comparisonResult.statut === 'A_VERIFIER'">
                      {{ comparisonResult.statut === 'A_VERIFIER' ? '⚠️ À vérifier' : '✅ Confirmé' }}
                    </span>
                    @if (comparisonResult.codesRetenus.length > 1 && comparisonResult.codeRetenuPlusSolide) {
                      <span class="neighbor-strongest">
                        Code retenu le plus solide : <strong>{{ formatHs6Code(comparisonResult.codeRetenuPlusSolide) }}</strong>
                      </span>
                    }
                  </div>

                  @if (comparisonResult.synthese) {
                    <p class="neighbor-synthese">{{ comparisonResult.synthese }}</p>
                  }

                  @if (comparisonResult.alternatives.length === 0) {
                    <p class="neighbor-empty">{{ comparisonResult.message || 'Aucun code voisin crédible trouvé.' }}</p>
                  } @else {
                    <div class="neighbor-table-wrap">
                      <table class="neighbor-table">
                        <thead>
                          <tr>
                            <th>Alternative SH6</th>
                            <th>Libellé officiel</th>
                            <th>Verdict</th>
                            <th>Raison</th>
                            <th>Source</th>
                            <th>Question à se poser</th>
                            <th>Actions</th>
                          </tr>
                        </thead>
                        <tbody>
                          @for (alt of comparisonResult.alternatives; track alt.code) {
                            <tr [class.alt-highlight]="alt.verdict !== 'ECARTE'">
                              <td class="code-cell p10">{{ alt.formattedCode || formatHs6Code(alt.code) }}</td>
                              <td class="desc-cell">{{ alt.description }}</td>
                              <td class="verdict-cell">
                                <span class="verdict-badge"
                                      [class.verdict-plus]="alt.verdict === 'PLUS_PLAUSIBLE'"
                                      [class.verdict-equal]="alt.verdict === 'AUSSI_PLAUSIBLE'"
                                      [class.verdict-rejected]="alt.verdict === 'ECARTE'">
                                  {{ verdictLabel(alt.verdict) }}
                                </span>
                              </td>
                              <td>{{ alt.raison }}</td>
                              <td class="source-cell">{{ alt.source || '—' }}</td>
                              <td class="question-cell">{{ alt.question || '—' }}</td>
                              <td class="actions-cell">
                                <button type="button" class="alt-action-btn decode" (click)="decodeAlternative(alt)">
                                  Décoder
                                </button>
                                <button type="button" class="alt-action-btn relaunch" (click)="openRelaunchWithPrecision(alt)">
                                  Relancer avec cette précision
                                </button>
                              </td>
                            </tr>
                          }
                        </tbody>
                      </table>
                    </div>
                  }

                  @if (pendingRelaunchAlt) {
                    <div class="relaunch-box">
                      <div class="relaunch-box-title">
                        Relancer la recherche en précisant la désignation (vs {{ pendingRelaunchAlt.formattedCode }}) :
                      </div>
                      @if (pendingRelaunchAlt.question) {
                        <div class="relaunch-box-question">{{ pendingRelaunchAlt.question }}</div>
                      }
                      <div class="relaunch-box-form">
                        <input
                          type="text"
                          [(ngModel)]="relaunchQuery"
                          class="relaunch-input"
                          (keydown.enter)="confirmRelaunch()"
                        />
                        <button type="button" class="relaunch-confirm-btn" (click)="confirmRelaunch()" [disabled]="!relaunchQuery.trim()">
                          Lancer ({{ endpoint === 'positions10' ? '15' : '10' }} crédits)
                        </button>
                        <button type="button" class="relaunch-cancel-btn" (click)="cancelRelaunch()">
                          Annuler
                        </button>
                      </div>
                    </div>
                  }
                </div>
              }
            </div>
          }
        </div>
      }
    </div>
  `,
  styles: [`
    .search-container {
      padding: 4px 0 16px;
      max-width: 980px;
      margin: 0 auto;
      animation: fadeIn 0.25s ease;
    }

    .search-container.embedded {
      padding: 0;
      max-width: none;
    }

    @keyframes fadeIn {
      from { opacity: 0; transform: translateY(6px); }
      to { opacity: 1; transform: translateY(0); }
    }

    .guest-banner {
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: 10px;
      padding: 10px 14px;
      margin-bottom: 14px;
      border-radius: 10px;
      background: rgba(59, 130, 246, 0.1);
      border: 1px solid rgba(59, 130, 246, 0.28);
      color: #CBD5E1;
      font-size: 0.85rem;
    }

    .guest-banner-info {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 8px;
    }

    .guest-pill {
      padding: 2px 8px;
      border-radius: 999px;
      background: rgba(59, 130, 246, 0.22);
      color: #93C5FD;
      font-size: 0.72rem;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }

    .guest-actions {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 8px;
    }

    .guest-login {
      padding: 5px 10px;
      border-radius: 7px;
      border: 1px solid rgba(255, 255, 255, 0.16);
      color: #CBD5E1;
      font-weight: 600;
      font-size: 0.8rem;
      text-decoration: none;
      white-space: nowrap;
    }
    .guest-login:hover { color: #F8FAFC; border-color: rgba(255, 255, 255, 0.3); }

    .guest-cta {
      padding: 5px 11px;
      border-radius: 7px;
      background: #F59E0B;
      color: #070B14;
      font-weight: 700;
      font-size: 0.8rem;
      text-decoration: none;
      white-space: nowrap;
    }

    .search-form {
      display: flex;
      margin-bottom: 10px;
      background: #0D1421;
      border: 1px solid rgba(255, 255, 255, 0.12);
      border-radius: 12px;
      overflow: hidden;
      transition: border-color 0.2s ease, box-shadow 0.2s ease;
    }

    .search-form:focus-within {
      border-color: #F59E0B;
      box-shadow: 0 0 0 3px rgba(245, 158, 11, 0.18);
    }

    .search-input {
      flex: 1;
      padding: 14px 16px;
      min-height: 46px;
      font-size: 16px;
      border: none;
      outline: none;
      background: transparent;
      color: #F8FAFC;
    }

    .search-input::placeholder { color: #64748B; }

    .search-button {
      padding: 14px 24px;
      min-height: 46px;
      font-size: 15px;
      font-family: var(--font-display, 'Space Grotesk', sans-serif);
      background: #F59E0B;
      color: #070B14;
      border: none;
      font-weight: 700;
      cursor: pointer;
      white-space: nowrap;
      transition: background 0.2s ease;
    }

    .search-button:hover:not(:disabled) { background: #D97706; }
    .search-button:disabled { opacity: 0.45; cursor: not-allowed; }

    .quick-examples {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 7px;
      margin-bottom: 18px;
    }

    .quick-label { font-size: 0.79rem; color: #94A3B8; font-weight: 600; }

    .example-chip {
      padding: 4px 11px;
      border-radius: 999px;
      background: #111827;
      border: 1px solid rgba(255, 255, 255, 0.1);
      color: #CBD5E1;
      font-size: 0.79rem;
      cursor: pointer;
      transition: border-color 0.15s ease, color 0.15s ease;
    }

    .example-chip:hover { border-color: rgba(245, 158, 11, 0.5); color: #FCD34D; }

    .loading {
      margin: 22px 0;
      padding: 12px 16px;
      border-radius: 10px;
      background: rgba(245, 158, 11, 0.08);
      border: 1px solid rgba(245, 158, 11, 0.25);
      text-align: center;
      color: #FCD34D;
      font-size: 0.92rem;
      font-weight: 600;
    }

    .error {
      margin: 18px 0;
      color: #FCA5A5;
      background: rgba(239, 68, 68, 0.1);
      border: 1px solid rgba(239, 68, 68, 0.3);
      padding: 13px 16px;
      border-radius: 10px;
    }

    .error p { margin: 0; }
    .error-actions {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 12px;
      margin-top: 8px;
    }
    .error-cta {
      display: inline-block;
      color: #FCD34D;
      font-weight: 700;
      text-decoration: none;
    }
    .error-link {
      color: #CBD5E1;
      font-weight: 600;
      font-size: 0.88rem;
      text-decoration: underline;
    }
    .error-free-btn {
      padding: 5px 11px;
      border-radius: 7px;
      background: rgba(16, 185, 129, 0.16);
      border: 1px solid rgba(16, 185, 129, 0.38);
      color: #34D399;
      font-weight: 700;
      font-size: 0.82rem;
      text-decoration: none;
    }
    .error-free-btn:hover { background: rgba(16, 185, 129, 0.25); }

    .results h3 {
      margin: 0 0 14px;
      color: #F8FAFC;
      font-family: var(--font-serif, 'Source Serif 4', Georgia, serif);
      font-size: 1.3rem;
      font-weight: 600;
    }

    .no-results {
      text-align: center;
      color: #94A3B8;
      padding: 20px;
      background: #111827;
      border-radius: 12px;
    }

    .result-card {
      margin-bottom: 18px;
      padding: 16px;
      background: #0D1421;
      border: 1px solid rgba(255, 255, 255, 0.08);
      border-radius: 14px;
      display: flex;
      flex-direction: column;
      gap: 12px;
    }

    .level-position4 {
      display: flex;
      align-items: baseline;
      flex-wrap: wrap;
      gap: 9px;
      padding: 10px 14px;
      background: #111827;
      border: 1px solid rgba(255, 255, 255, 0.06);
      border-left: 3px solid #F59E0B;
      border-radius: 9px;
    }

    .level-label {
      font-size: 0.7rem;
      font-weight: 700;
      text-transform: uppercase;
      color: #94A3B8;
    }

    .level-code {
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      font-weight: 700;
      font-size: 0.96rem;
      color: #F59E0B;
    }

    .level-desc { color: #E2E8F0; font-size: 0.92rem; }

    .position-justif,
    .hs6-justif {
      font-style: italic;
      color: #CBD5E1;
      font-size: 0.84rem;
      line-height: 1.4;
      padding: 5px 11px;
      border-left: 2px solid rgba(96, 165, 250, 0.45);
      background: rgba(17, 24, 39, 0.55);
      border-radius: 0 7px 7px 0;
    }

    .position-justif { border-left-color: rgba(245, 158, 11, 0.55); margin-top: -4px; }
    .hs6-justif { margin: -2px 0 2px 4px; }

    .hs6-subheader {
      display: flex;
      align-items: baseline;
      flex-wrap: wrap;
      gap: 8px;
      padding: 2px 2px 0;
    }

    .hs6-tag {
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      font-size: 0.82rem;
      font-weight: 700;
      color: #60A5FA;
      background: rgba(59, 130, 246, 0.14);
      padding: 2px 8px;
      border-radius: 5px;
    }

    .hs6-desc { color: #CBD5E1; font-size: 0.9rem; font-weight: 500; }

    .featured-stack { display: flex; flex-direction: column; gap: 10px; }

    .siblings-accordion {
      background: #111827;
      border: 1px solid rgba(255, 255, 255, 0.07);
      border-radius: 10px;
      padding: 10px 14px;
    }

    .siblings-accordion summary {
      cursor: pointer;
      color: #93C5FD;
      font-size: 0.85rem;
      font-weight: 600;
      user-select: none;
    }

    .siblings-table-wrap { margin-top: 10px; overflow-x: auto; }
    table { width: 100%; border-collapse: collapse; }

    th {
      padding: 7px 10px;
      text-align: left;
      color: #94A3B8;
      font-size: 0.7rem;
      text-transform: uppercase;
      letter-spacing: 0.05em;
      border-bottom: 1px solid rgba(255, 255, 255, 0.08);
    }

    td {
      padding: 8px 10px;
      color: #CBD5E1;
      font-size: 0.86rem;
      border-bottom: 1px solid rgba(255, 255, 255, 0.04);
      vertical-align: top;
    }

    .code-cell.p10 {
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      font-weight: 700;
      color: #F59E0B;
      white-space: nowrap;
    }

    .mini-key {
      margin-left: 4px;
      padding: 1px 5px;
      border-radius: 4px;
      background: rgba(245, 158, 11, 0.16);
      color: #FCD34D;
      font-size: 0.7rem;
    }

    .tax-cell, .fap-cell { white-space: nowrap; font-size: 0.8rem; color: #94A3B8; }

    .titre-row td { border-bottom: none; padding: 5px 10px 2px; }

    .titre-p10 {
      font-style: italic;
      color: #94A3B8;
      font-size: 0.8rem;
      padding-left: 8px;
      border-left: 2px solid rgba(245, 158, 11, 0.45);
    }

    .neighbor-compare-section {
      margin-top: 16px;
      display: flex;
      flex-direction: column;
      gap: 12px;
    }

    .neighbor-compare-bar {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 12px;
      padding: 12px 14px;
      background: #0D1421;
      border: 1px solid rgba(59, 130, 246, 0.25);
      border-radius: 12px;
    }

    .neighbor-compare-bar.guest {
      border-color: rgba(148, 163, 184, 0.2);
    }

    .neighbor-compare-btn {
      padding: 9px 16px;
      border-radius: 9px;
      border: 1px solid rgba(59, 130, 246, 0.45);
      background: rgba(59, 130, 246, 0.16);
      color: #93C5FD;
      font-weight: 700;
      font-size: 0.88rem;
      cursor: pointer;
      transition: background 0.15s ease;
    }

    .neighbor-compare-btn:hover:not(:disabled) {
      background: rgba(59, 130, 246, 0.28);
      color: #DBEAFE;
    }

    .neighbor-compare-btn:disabled {
      opacity: 0.5;
      cursor: not-allowed;
    }

    .neighbor-compare-hint,
    .neighbor-compare-guest-msg {
      color: #94A3B8;
      font-size: 0.82rem;
    }

    .neighbor-guest-link {
      color: #FCD34D;
      font-weight: 700;
      text-decoration: none;
    }

    .neighbor-error {
      padding: 10px 14px;
      border-radius: 10px;
      background: rgba(239, 68, 68, 0.1);
      border: 1px solid rgba(239, 68, 68, 0.3);
      color: #FCA5A5;
      font-size: 0.86rem;
    }

    .neighbor-panel {
      padding: 16px;
      border-radius: 14px;
      background: #0D1421;
      border: 1px solid rgba(16, 185, 129, 0.3);
      display: flex;
      flex-direction: column;
      gap: 12px;
    }

    .neighbor-panel.needs-review {
      border-color: rgba(245, 158, 11, 0.45);
    }

    .neighbor-panel-header {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 12px;
    }

    .neighbor-status-badge {
      padding: 4px 10px;
      border-radius: 999px;
      font-size: 0.8rem;
      font-weight: 700;
    }

    .neighbor-status-badge.confirmed {
      background: rgba(16, 185, 129, 0.16);
      color: #34D399;
      border: 1px solid rgba(16, 185, 129, 0.35);
    }

    .neighbor-status-badge.review {
      background: rgba(245, 158, 11, 0.16);
      color: #FCD34D;
      border: 1px solid rgba(245, 158, 11, 0.4);
    }

    .neighbor-strongest {
      color: #CBD5E1;
      font-size: 0.85rem;
    }

    .neighbor-strongest strong {
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      color: #60A5FA;
    }

    .neighbor-synthese {
      margin: 0;
      color: #E2E8F0;
      font-size: 0.89rem;
      line-height: 1.45;
    }

    .neighbor-empty {
      margin: 0;
      color: #94A3B8;
      font-size: 0.86rem;
    }

    .neighbor-table-wrap {
      overflow-x: auto;
      border-radius: 10px;
      border: 1px solid rgba(255, 255, 255, 0.07);
    }

    .neighbor-table {
      width: 100%;
      border-collapse: collapse;
    }

    .neighbor-table tr.alt-highlight td {
      background: rgba(245, 158, 11, 0.05);
    }

    .verdict-cell { white-space: nowrap; }

    .verdict-badge {
      display: inline-block;
      padding: 2px 8px;
      border-radius: 6px;
      font-size: 0.74rem;
      font-weight: 700;
    }

    .verdict-plus {
      background: rgba(239, 68, 68, 0.18);
      color: #FCA5A5;
    }

    .verdict-equal {
      background: rgba(245, 158, 11, 0.18);
      color: #FCD34D;
    }

    .verdict-rejected {
      background: rgba(148, 163, 184, 0.16);
      color: #CBD5E1;
    }

    .source-cell { font-size: 0.79rem; color: #94A3B8; min-width: 120px; }
    .question-cell { font-size: 0.82rem; color: #FDE68A; min-width: 180px; }

    .actions-cell {
      display: flex;
      flex-direction: column;
      gap: 6px;
      min-width: 150px;
    }

    .alt-action-btn {
      padding: 5px 9px;
      border-radius: 7px;
      font-size: 0.76rem;
      font-weight: 600;
      cursor: pointer;
      text-align: center;
      border: 1px solid transparent;
    }

    .alt-action-btn.decode {
      background: rgba(16, 185, 129, 0.14);
      border-color: rgba(16, 185, 129, 0.35);
      color: #34D399;
    }

    .alt-action-btn.decode:hover { background: rgba(16, 185, 129, 0.25); }

    .alt-action-btn.relaunch {
      background: rgba(245, 158, 11, 0.14);
      border-color: rgba(245, 158, 11, 0.35);
      color: #FCD34D;
    }

    .alt-action-btn.relaunch:hover { background: rgba(245, 158, 11, 0.25); }

    .relaunch-box {
      padding: 12px 14px;
      border-radius: 10px;
      background: #111827;
      border: 1px solid rgba(245, 158, 11, 0.35);
      display: flex;
      flex-direction: column;
      gap: 8px;
    }

    .relaunch-box-title { color: #F8FAFC; font-size: 0.85rem; font-weight: 600; }
    .relaunch-box-question { color: #FDE68A; font-size: 0.82rem; font-style: italic; }

    .relaunch-box-form {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }

    .relaunch-input {
      flex: 1;
      min-width: 240px;
      padding: 8px 12px;
      border-radius: 8px;
      border: 1px solid rgba(255, 255, 255, 0.15);
      background: #0D1421;
      color: #F8FAFC;
      font-size: 0.9rem;
    }

    .relaunch-confirm-btn {
      padding: 8px 14px;
      border-radius: 8px;
      border: none;
      background: #F59E0B;
      color: #070B14;
      font-weight: 700;
      font-size: 0.84rem;
      cursor: pointer;
    }

    .relaunch-confirm-btn:disabled { opacity: 0.45; cursor: not-allowed; }

    .relaunch-cancel-btn {
      padding: 8px 12px;
      border-radius: 8px;
      border: 1px solid rgba(255, 255, 255, 0.15);
      background: transparent;
      color: #CBD5E1;
      font-size: 0.84rem;
      cursor: pointer;
    }

    @media (max-width: 720px) {
      .search-form { flex-direction: column; }
      .search-button { border-radius: 0 0 12px 12px; }
    }
  `]
})
export class SearchComponent implements OnInit, OnDestroy {
  /** Zone imposée (mode comparateur) : P10 DZ ou NC8 UE, indépendamment de la zone partagée. */
  @Input() fixedZone?: TariffZone;
  /** Mode intégré (comparateur) : masque formulaire, exemples et bandeau invité. */
  @Input() embedded = false;
  /** Codes HS6 présents dans les résultats (pour le badge de concordance du comparateur). */
  @Output() hs6CodesChange = new EventEmitter<string[]>();
  /** Fin d'une recherche (succès ou erreur). */
  @Output() searchFinished = new EventEmitter<void>();

  searchTerm: string = '';
  groupedResults: GroupedP4[] | null = null;
  isLoading: boolean = false;
  error: string | null = null;
  errorStatus: number | null = null;
  endpoint: 'positions6' | 'positions10' = 'positions6';
  zone: TariffZone = 'DZ';
  loadingStageIndex: number = 0;

  comparisonResult: NeighborComparisonResponse | null = null;
  isComparingNeighbors: boolean = false;
  comparisonError: string | null = null;
  pendingRelaunchAlt: NeighborAlternative | null = null;
  relaunchQuery: string = '';

  private readonly loadingStages = [
    '1/3 Analyse des sections et chapitres...',
    '2/3 Vérification des positions et notes légales...',
    '3/3 Extraction des sous-positions officielles...'
  ];
  private stageTimerId?: ReturnType<typeof setInterval>;

  private readonly exampleQueriesDz = [
    'Chevaux pur sang arabe',
    'Canards sauvages',
    'Dattes Deglet Nour',
    'Voiture électrique'
  ];

  private readonly exampleQueriesEu = [
    'Chevaux reproducteurs race pure',
    'Voiture électrique',
    'Panneaux solaires photovoltaïques',
    'Huile d’olive vierge'
  ];

  get loadingStageLabel(): string {
    return this.loadingStages[this.loadingStageIndex] || this.loadingStages[0];
  }

  get exampleQueries(): string[] {
    return (this.endpoint === 'positions10' && this.zone === 'EU')
      ? this.exampleQueriesEu
      : this.exampleQueriesDz;
  }

  private searchService = inject(SearchService);
  private oauthService = inject(OAuthService);
  private authService = inject(AuthService);
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private state = inject(SearchStateService);
  private zoneSub?: Subscription;

  guestTrialsRemaining$ = this.searchService.guestTrialsRemaining$;

  get isAuthenticated(): boolean {
    return this.oauthService.hasValidAccessToken();
  }

  get isOrganizationAccount(): boolean {
    return this.authService.hasRole('ORGANIZATION');
  }

  get isBetaMode(): boolean {
    return environment.betaMode === true;
  }

  ngOnInit(): void {
    if (this.fixedZone) {
      this.endpoint = 'positions10';
      this.zone = this.fixedZone;
      this.loadStateForZone();
      return;
    }

    const mode = this.route.snapshot.data['mode'];
    this.endpoint = mode === 'position10' ? 'positions10' : 'positions6';

    this.zoneSub = this.state.selectedZone$.subscribe(z => {
      this.zone = z;
      this.error = null;
      this.loadStateForZone();
    });

    if (!this.isAuthenticated) {
      this.searchService.getGuestQuota().subscribe({ error: () => {} });
    }
  }

  ngOnDestroy(): void {
    this.zoneSub?.unsubscribe();
    this.stopLoadingStages();
  }

  formatSiblingDuty(value?: string): string {
    if (!value) return '—';
    const trimmed = value.trim();
    if (!trimmed || trimmed === '-') return '—';
    if (trimmed.includes('%')) return trimmed;
    const starMatch = trimmed.match(/^(\d+(?:[.,]\d+)?)\s*\*$/);
    if (starMatch) return `${starMatch[1]} % *`;
    return /^\d+(?:[.,]\d+)?$/.test(trimmed) ? `${trimmed} %` : trimmed;
  }

  searchExample(term: string): void {
    this.searchTerm = term;
    this.search();
  }

  /** Lance une recherche pilotée par un composant parent (comparateur). */
  runSearch(term: string): void {
    this.searchTerm = term;
    this.search();
  }

  private setGroupedResults(groups: GroupedP4[] | null): void {
    this.groupedResults = groups;
    const hs6 = new Set<string>();
    for (const g4 of groups || []) {
      for (const p6 of g4.codes6) {
        const digits = p6.code.replace(/[^0-9]/g, '');
        if (digits.length >= 6) {
          hs6.add(digits.substring(0, 6));
        }
      }
    }
    this.hs6CodesChange.emit(Array.from(hs6));
  }

  private startLoadingStages(): void {
    this.stopLoadingStages();
    this.loadingStageIndex = 0;
    this.stageTimerId = setInterval(() => {
      if (this.loadingStageIndex < this.loadingStages.length - 1) {
        this.loadingStageIndex++;
      }
    }, 2200);
  }

  private stopLoadingStages(): void {
    if (this.stageTimerId !== undefined) {
      clearInterval(this.stageTimerId);
      this.stageTimerId = undefined;
    }
  }

  search(): void {
    const trimmed = this.searchTerm.trim();
    if (!trimmed) {
      this.error = 'Veuillez entrer une désignation à rechercher.';
      return;
    }

    this.isLoading = true;
    this.error = null;
    this.errorStatus = null;
    this.groupedResults = null;
    this.comparisonResult = null;
    this.comparisonError = null;
    this.pendingRelaunchAlt = null;
    this.saveComparisonState(null);
    this.startLoadingStages();

    this.searchService.searchCodes(trimmed, this.endpoint, this.zone).subscribe({
      next: (results: any[]) => {
        if (!results || results.length === 0) {
          this.setGroupedResults([]);
          this.stopLoadingStages();
          this.isLoading = false; this.searchFinished.emit();
          this.saveState([]);
          return;
        }

        const validResults = results.filter((r: any) => {
          const code = (r.code || '').replace(/[^0-9]/g, '');
          return code.length > 0;
        });

        if (validResults.length === 0) {
          this.error = 'L\'IA n\'a retourné aucun code valide. Veuillez reformuler votre recherche.';
          this.stopLoadingStages();
          this.isLoading = false; this.searchFinished.emit();
          return;
        }

        const decodeCache = new Map<string, Observable<DecodeResult | null>>();
        const getDecoded = (code: string, useP10: boolean): Observable<DecodeResult | null> => {
          const cacheKey = `${useP10 ? 'p10' : 'p6'}:${this.zone}:${code}`;
          const cached = decodeCache.get(cacheKey);
          if (cached) {
            return cached;
          }
          const req$ = (useP10
            ? defer(() => this.searchService.decodeP10Code(code, this.zone, true))
            : defer(() => this.searchService.decodeCode(code, this.zone, true))
          ).pipe(
            retry(1),
            catchError(() => of(null)),
            shareReplay(1)
          );
          decodeCache.set(cacheKey, req$);
          return req$;
        };

        const decodeObservables = validResults.map((r: any) => {
          const rawDigits = (r.code || '').replace(/[^0-9]/g, '');
          const targetLeafLen = this.zone === 'EU' ? 8 : 10;
          const aiCode = this.endpoint === 'positions6' && rawDigits.length > 6
            ? rawDigits.substring(0, 6)
            : (rawDigits.length > 6 && rawDigits.length !== targetLeafLen ? rawDigits.substring(0, 6) : rawDigits);
          const justification: string | null = r.justification ?? null;

          if (this.endpoint === 'positions10' && aiCode.length === 4) {
            return getDecoded(aiCode, true).pipe(
              switchMap(p4Decoded => {
                if (!p4Decoded || !p4Decoded.position4) {
                  return of([] as SearchResultItem[]);
                }
                const hs6List = p4Decoded.positions6 || [];
                if (hs6List.length === 0) {
                  return of([{ decoded: p4Decoded, justification, aiCode } as SearchResultItem]);
                }
                const childCalls = hs6List.map(p6 =>
                  getDecoded(p6.code.replace(/[^0-9]/g, ''), true).pipe(
                    map(p6Decoded => {
                      if (!p6Decoded || (!p6Decoded.position4 && (!p6Decoded.positions6 || p6Decoded.positions6.length === 0))) {
                        return null;
                      }
                      return { decoded: p6Decoded, justification, aiCode } as SearchResultItem;
                    })
                  )
                );
                return forkJoin(childCalls).pipe(
                  map(children => {
                    const validChildren = children.filter((c): c is SearchResultItem => c !== null);
                    return validChildren.length > 0
                      ? validChildren
                      : [{ decoded: p4Decoded, justification, aiCode } as SearchResultItem];
                  })
                );
              })
            );
          }

          const codeToDecode = this.endpoint === 'positions10' && aiCode.length >= 6
            ? aiCode.substring(0, 6)
            : aiCode;

          return getDecoded(codeToDecode, this.endpoint === 'positions10').pipe(
            map(decoded => {
              if (!decoded || (!decoded.position4 && (!decoded.positions6 || decoded.positions6.length === 0))) {
                return [] as SearchResultItem[];
              }
              return [{ decoded, justification, aiCode } as SearchResultItem];
            })
          );
        });

        forkJoin(decodeObservables).subscribe({
          next: (itemLists: SearchResultItem[][]) => {
            const valid = itemLists.flat().filter(i => i != null);
            this.stopLoadingStages();
            if (valid.length === 0) {
              this.error = 'Le décodage des codes retournés a échoué. Veuillez réessayer.';
              this.isLoading = false; this.searchFinished.emit();
              return;
            }
            this.setGroupedResults(this.buildGrouped(valid));
            this.saveState(valid);
            this.isLoading = false; this.searchFinished.emit();
          },
          error: () => {
            this.stopLoadingStages();
            this.error = 'Erreur lors du décodage des résultats. Veuillez réessayer.';
            this.isLoading = false; this.searchFinished.emit();
          }
        });
      },
      error: (err: any) => {
        this.stopLoadingStages();
        if ((err.status === 401 || err.status === 403) && this.oauthService.hasValidAccessToken()) {
          this.oauthService.logOut();
        }
        this.errorStatus = typeof err?.status === 'number' ? err.status : null;
        this.error = err.message || 'Une erreur est survenue lors de la recherche.';
        this.isLoading = false; this.searchFinished.emit();
      }
    });
  }

  getFeaturedP10(p6: GroupedP6): GroupedP10[] {
    const highlighted = p6.codes10.filter(c => !!c.justification);
    if (highlighted.length > 0) return highlighted;
    return p6.codes10.slice(0, 1);
  }

  getSiblingP10(p6: GroupedP6): GroupedP10[] {
    const highlighted = p6.codes10.filter(c => !!c.justification);
    if (highlighted.length > 0) return p6.codes10.filter(c => !c.justification);
    return p6.codes10.slice(1);
  }

  onHs6Match(event: { hs6: string; zone: string; sourceCode: string }): void {
    this.state.compareMode = true;
    this.state.compareHs6Input = event.hs6;
    this.state.compareResult = null;
    this.router.navigate(['/recherche/decodage/comparateur/code']);
  }

  compareWithNeighbors(): void {
    if (!this.isAuthenticated || !this.groupedResults || this.groupedResults.length === 0 || this.isComparingNeighbors) {
      return;
    }
    const codes = new Set<string>();
    for (const g4 of this.groupedResults) {
      if (g4.codes6 && g4.codes6.length > 0) {
        for (const p6 of g4.codes6) {
          const digits = p6.code.replace(/[^0-9]/g, '');
          if (digits.length >= 6) {
            codes.add(digits.substring(0, 6));
          }
        }
      } else {
        const d4 = g4.code.replace(/[^0-9]/g, '');
        if (d4.length >= 4) {
          codes.add(d4.substring(0, 4));
        }
      }
    }
    const retainedList = Array.from(codes);
    if (retainedList.length === 0) {
      return;
    }

    this.isComparingNeighbors = true;
    this.comparisonError = null;
    this.pendingRelaunchAlt = null;

    this.searchService.compareNeighbors(this.searchTerm.trim(), this.zone, retainedList).subscribe({
      next: res => {
        this.comparisonResult = res;
        this.saveComparisonState(res);
        this.isComparingNeighbors = false;
      },
      error: err => {
        this.comparisonError = err?.message || 'Erreur lors de la comparaison avec les codes voisins.';
        this.isComparingNeighbors = false;
      }
    });
  }

  verdictLabel(verdict: string): string {
    switch (verdict) {
      case 'PLUS_PLAUSIBLE': return 'Plus plausible';
      case 'AUSSI_PLAUSIBLE': return 'Aussi plausible';
      default: return 'Écarté';
    }
  }

  formatHs6Code(code: string | null | undefined): string {
    const d = (code || '').replace(/[^0-9]/g, '');
    return d.length === 6 ? `${d.substring(0, 4)}.${d.substring(4)}` : (code || '');
  }

  decodeAlternative(alt: NeighborAlternative): void {
    const code = alt.code.replace(/[^0-9]/g, '');
    if (this.endpoint === 'positions6') {
      this.state.decodeInput = code;
      this.state.decodeResult = null;
      this.router.navigate(['/recherche/decodage/hs6/code']);
      return;
    }
    if (this.zone === 'EU') {
      this.state.decodeP10Input_eu = code;
      this.state.decodeP10Result_eu = null;
      this.router.navigate(['/recherche/decodage/ue/code']);
    } else {
      this.state.decodeP10Input = code;
      this.state.decodeP10Result = null;
      this.router.navigate(['/recherche/decodage/dz/code']);
    }
  }

  openRelaunchWithPrecision(alt: NeighborAlternative): void {
    this.pendingRelaunchAlt = alt;
    const base = this.searchTerm.trim();
    const suggestion = (alt.precisionSuggestion || '').trim();
    this.relaunchQuery = suggestion ? `${base}, ${suggestion}` : `${base} `;
  }

  confirmRelaunch(): void {
    const refined = this.relaunchQuery.trim();
    if (!refined) {
      return;
    }
    this.pendingRelaunchAlt = null;
    this.searchTerm = refined;
    this.search();
  }

  cancelRelaunch(): void {
    this.pendingRelaunchAlt = null;
    this.relaunchQuery = '';
  }

  /** Construit la structure groupée : P4 → P6 → P10, sans doublons. */
  private buildGrouped(items: SearchResultItem[]): GroupedP4[] {
    const mapP4 = new Map<string, GroupedP4>();
    const prevTitlesMap = new Map<string, string[]>();

    for (const item of items) {
      const p4 = item.decoded.position4;
      if (!p4) continue;

      const p4Clean = p4.code.replace(/[^0-9]/g, '');
      if (!mapP4.has(p4.code)) {
        mapP4.set(p4.code, {
          code: p4.code,
          description: p4.description,
          justification: null,
          codes6: []
        });
      }
      const group4 = mapP4.get(p4.code)!;
      if (this.endpoint === 'positions10' && item.aiCode === p4Clean && item.justification && !group4.justification) {
        group4.justification = item.justification;
      }

      for (const p6 of (item.decoded.positions6 || [])) {
        const p6Clean = p6.code.replace(/[^0-9]/g, '');
        let group6 = group4.codes6.find(g => g.code.replace(/[^0-9]/g, '') === p6Clean);
        if (!group6) {
          group6 = {
            code: p6.code,
            description: p6.description,
            justification: null,
            codes10: [],
            glossary: item.decoded.glossary
          };
          group4.codes6.push(group6);
        }

        if (this.endpoint === 'positions6') {
          if (!group6.justification) group6.justification = item.justification;
        } else {
          if (item.aiCode === p6Clean && item.justification && !group6.justification) {
            group6.justification = item.justification;
          }

          const p10ForGroup6 = (item.decoded.positions10 || []).filter(
            p10 => p10.code.replace(/[^0-9]/g, '').startsWith(p6Clean)
          );

          for (const p10 of p10ForGroup6) {
            const p10Code = p10.code.replace(/[^0-9]/g, '');
            const existing = group6.codes10.find(g => g.code.replace(/[^0-9]/g, '') === p10Code);
            if (!existing) {
              const allTitres = item.decoded.titresParPosition10?.[p10.code]
                ?? ((item.decoded.niveau === 'POSITION10' || item.decoded.niveau === 'POSITION8') ? (item.decoded.titresPosition10 ?? []) : []);
              const prevTitres = prevTitlesMap.get(p6Clean) ?? [];
              const delta = this.titreDelta(allTitres, prevTitres);
              prevTitlesMap.set(p6Clean, allTitres);
              group6.codes10.push({
                code: p10.code,
                formattedCode: p10.formattedCode,
                checkDigit: p10.checkDigit,
                description: p10.description,
                justification: p10Code === item.aiCode ? item.justification : null,
                titres: delta.length > 0 ? delta : null,
                fullTitres: allTitres,
                regulatoryData: p10.regulatoryData,
                enriched: !!p10.enriched,
                glossary: item.decoded.glossary
              });
            } else if (p10Code === item.aiCode && item.justification) {
              existing.justification = item.justification;
            }
          }
        }
      }
    }

    return Array.from(mapP4.values());
  }

  private titreDelta(current: string[], prev: string[]): string[] {
    let i = 0;
    while (i < Math.min(current.length, prev.length) && current[i] === prev[i]) i++;
    return current.slice(i);
  }

  private loadStateForZone(): void {
    this.comparisonError = null;
    this.pendingRelaunchAlt = null;
    if (this.embedded) {
      this.searchTerm = this.state.compareSearchTerm;
      this.comparisonResult = null;
      const saved = this.zone === 'EU' ? this.state.searchDecoded_cmp_eu : this.state.searchDecoded_cmp_dz;
      this.setGroupedResults(saved ? this.buildGrouped(saved) : null);
      return;
    }
    if (this.endpoint === 'positions10') {
      if (this.zone === 'EU') {
        this.searchTerm = this.state.searchTerm_p10_eu;
        this.groupedResults = this.state.searchDecoded_p10_eu ? this.buildGrouped(this.state.searchDecoded_p10_eu) : null;
        this.comparisonResult = this.state.comparison_p10_eu;
      } else {
        this.searchTerm = this.state.searchTerm_p10;
        this.groupedResults = this.state.searchDecoded_p10 ? this.buildGrouped(this.state.searchDecoded_p10) : null;
        this.comparisonResult = this.state.comparison_p10;
      }
    } else {
      this.searchTerm = this.state.searchTerm_hs;
      this.groupedResults = this.state.searchDecoded_hs ? this.buildGrouped(this.state.searchDecoded_hs) : null;
      this.comparisonResult = this.state.comparison_hs;
    }
  }

  private saveComparisonState(res: NeighborComparisonResponse | null): void {
    if (this.embedded) {
      return;
    }
    if (this.endpoint === 'positions10') {
      if (this.zone === 'EU') {
        this.state.comparison_p10_eu = res;
      } else {
        this.state.comparison_p10 = res;
      }
    } else {
      this.state.comparison_hs = res;
    }
  }

  private saveState(decoded: SearchResultItem[]): void {
    if (this.embedded) {
      this.state.compareSearchTerm = this.searchTerm;
      if (this.zone === 'EU') {
        this.state.searchDecoded_cmp_eu = decoded;
      } else {
        this.state.searchDecoded_cmp_dz = decoded;
      }
      return;
    }
    if (this.endpoint === 'positions10') {
      if (this.zone === 'EU') {
        this.state.searchTerm_p10_eu = this.searchTerm;
        this.state.searchDecoded_p10_eu = decoded;
      } else {
        this.state.searchTerm_p10 = this.searchTerm;
        this.state.searchDecoded_p10 = decoded;
      }
    } else {
      this.state.searchTerm_hs = this.searchTerm;
      this.state.searchDecoded_hs = decoded;
    }
  }
}
