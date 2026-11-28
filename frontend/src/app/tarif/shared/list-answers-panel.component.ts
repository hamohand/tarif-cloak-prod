import { Component, Input, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { TariffSearchEndpoint, TariffZone } from '../services/search-state.service';
import {
  ListAnswerRow,
  downloadTsv,
  listAnswerCells,
  listAnswerHeaders,
  listModeSlug
} from './list-answer';
import { ListExpansionService, expandedCells, expandedHeaders } from './list-expansion.service';

/**
 * Panneau de résultats commun aux listes temps réel et batch :
 * même tableau (une ligne par article), même fichier de réponses (n° 1)
 * et même développement des codes à préciser (fichier n° 2, via le décodage par liste).
 */
@Component({
  selector: 'app-list-answers-panel',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="la-panel">
      <div class="la-summary">
        <span class="la-chip">{{ rows.length }} article{{ rows.length > 1 ? 's' : '' }}</span>
        <span class="la-chip ok">{{ okCount }} {{ retainedLabel }}{{ okCount > 1 ? 's' : '' }}</span>
        <span class="la-chip todo">{{ todoCount }} à préciser</span>
        @if (failCount > 0) {
          <span class="la-chip fail">{{ failCount }} sans code / erreur</span>
        }
      </div>

      @if (todoCount > 0) {
        <p class="la-notice">
          <strong>{{ todoCount }} article{{ todoCount > 1 ? 's' : '' }} à préciser :</strong>
          aucune justification ne privilégie une sous-position, le code commun ({{ mode === 'positions10' ? 'SH6 ou position 4' : 'position 4' }}) est donné.
          « Développer les codes à préciser » produit un 2e fichier avec toutes les sous-positions possibles (gratuit, sans crédit IA).
        </p>
      }

      <div class="la-actions">
        <button type="button" class="la-btn primary" (click)="downloadAnswers()" [disabled]="rows.length === 0">
          Télécharger les réponses
        </button>
        <button type="button" class="la-btn secondary" (click)="downloadExpanded()" [disabled]="rows.length === 0 || isExpanding">
          {{ isExpanding ? 'Décodage en cours...' : 'Développer les codes à préciser' }}
        </button>
      </div>

      @if (message) {
        <div class="la-message">{{ message }}</div>
      }
      @if (error) {
        <div class="la-error">{{ error }}</div>
      }

      <div class="la-table-wrap">
        <table class="la-table">
          <thead>
            <tr>
              @for (h of headers; track h) {
                <th>{{ h }}</th>
              }
            </tr>
          </thead>
          <tbody>
            @for (r of rows; track r.index) {
              <tr [class.row-todo]="r.statusKey === 'todo'" [class.row-fail]="r.statusKey === 'none' || r.statusKey === 'error'">
                <td class="num">{{ r.index }}</td>
                <td class="article">{{ r.article }}</td>
                <td class="code">{{ r.code || '—' }}</td>
                <td class="nowrap">{{ r.niveau }}</td>
                <td class="nowrap">
                  <span class="la-badge" [ngClass]="'badge-' + r.statusKey">{{ r.statut }}</span>
                </td>
                <td>{{ r.designation }}</td>
                <td class="num">{{ r.nbCodes ?? '' }}</td>
                <td class="comment">{{ r.commentaire }}</td>
                <td class="justif">{{ r.justification }}</td>
                <td class="code small">{{ r.autres }}</td>
              </tr>
            }
          </tbody>
        </table>
      </div>
    </div>
  `,
  styles: [`
    .la-panel { display: flex; flex-direction: column; gap: 12px; margin-top: 12px; }
    .la-summary { display: flex; flex-wrap: wrap; gap: 8px; }
    .la-chip {
      padding: 4px 10px; border-radius: 999px; font-size: 0.8rem; font-weight: 600;
      background: rgba(148, 163, 184, 0.14); color: #CBD5E1; border: 1px solid rgba(148, 163, 184, 0.25);
    }
    .la-chip.ok { background: rgba(16, 185, 129, 0.14); color: #34D399; border-color: rgba(16, 185, 129, 0.35); }
    .la-chip.todo { background: rgba(245, 158, 11, 0.14); color: #FCD34D; border-color: rgba(245, 158, 11, 0.35); }
    .la-chip.fail { background: rgba(239, 68, 68, 0.12); color: #FCA5A5; border-color: rgba(239, 68, 68, 0.3); }
    .la-notice {
      margin: 0; padding: 10px 14px; border-radius: 10px; font-size: 0.86rem; line-height: 1.45;
      background: rgba(245, 158, 11, 0.08); border: 1px solid rgba(245, 158, 11, 0.25); color: #E2E8F0;
    }
    .la-actions { display: flex; flex-wrap: wrap; gap: 10px; }
    .la-btn {
      padding: 9px 16px; border-radius: 9px; font-weight: 700; font-size: 0.88rem; cursor: pointer; border: 1px solid transparent;
    }
    .la-btn.primary { background: #F59E0B; color: #070B14; }
    .la-btn.primary:hover:not(:disabled) { background: #D97706; }
    .la-btn.secondary { background: rgba(59, 130, 246, 0.14); color: #93C5FD; border-color: rgba(59, 130, 246, 0.4); }
    .la-btn.secondary:hover:not(:disabled) { background: rgba(59, 130, 246, 0.24); }
    .la-btn:disabled { opacity: 0.5; cursor: not-allowed; }
    .la-message {
      padding: 8px 12px; border-radius: 8px; font-size: 0.85rem;
      background: rgba(16, 185, 129, 0.1); border: 1px solid rgba(16, 185, 129, 0.3); color: #6EE7B7;
    }
    .la-error {
      padding: 8px 12px; border-radius: 8px; font-size: 0.85rem;
      background: rgba(239, 68, 68, 0.1); border: 1px solid rgba(239, 68, 68, 0.3); color: #FCA5A5;
    }
    .la-table-wrap { overflow: auto; max-height: 560px; border-radius: 10px; border: 1px solid rgba(255, 255, 255, 0.08); }
    .la-table { width: 100%; border-collapse: collapse; font-size: 0.83rem; }
    .la-table th {
      position: sticky; top: 0; z-index: 1; background: #111827; color: #94A3B8; text-align: left;
      padding: 8px 10px; font-size: 0.7rem; text-transform: uppercase; letter-spacing: 0.04em; white-space: nowrap;
      border-bottom: 1px solid rgba(255, 255, 255, 0.1);
    }
    .la-table td { padding: 8px 10px; color: #CBD5E1; vertical-align: top; border-bottom: 1px solid rgba(255, 255, 255, 0.05); }
    .la-table tr.row-todo td { background: rgba(245, 158, 11, 0.04); }
    .la-table tr.row-fail td { background: rgba(239, 68, 68, 0.04); }
    .la-table td.num { text-align: right; white-space: nowrap; }
    .la-table td.code { font-family: var(--font-mono, 'JetBrains Mono', monospace); font-weight: 700; color: #F59E0B; white-space: nowrap; }
    .la-table td.code.small { font-weight: 500; font-size: 0.76rem; color: #94A3B8; white-space: normal; }
    .la-table td.article { min-width: 160px; color: #F8FAFC; }
    .la-table td.comment { min-width: 200px; font-size: 0.78rem; color: #FCD34D; }
    .la-table td.justif { min-width: 220px; font-size: 0.76rem; font-style: italic; color: #94A3B8; }
    .la-table td.nowrap { white-space: nowrap; }
    .la-badge { padding: 2px 8px; border-radius: 6px; font-size: 0.74rem; font-weight: 700; }
    .badge-ok { background: rgba(16, 185, 129, 0.16); color: #34D399; }
    .badge-todo { background: rgba(245, 158, 11, 0.16); color: #FCD34D; }
    .badge-none, .badge-error { background: rgba(239, 68, 68, 0.14); color: #FCA5A5; }
  `]
})
export class ListAnswersPanelComponent {
  @Input() rows: ListAnswerRow[] = [];
  @Input() mode: TariffSearchEndpoint = 'positions10';
  @Input() zone: TariffZone = 'DZ';
  /** Nom de base des fichiers téléchargés (sans extension). */
  @Input() baseFileName = 'liste';

  isExpanding = false;
  message: string | null = null;
  error: string | null = null;

  private expansion = inject(ListExpansionService);

  get headers(): string[] {
    return listAnswerHeaders(this.mode);
  }

  get retainedLabel(): string {
    return this.mode === 'positions10' ? 'code national' : 'code SH6';
  }

  get okCount(): number {
    return this.rows.filter(r => r.statusKey === 'ok').length;
  }

  get todoCount(): number {
    return this.rows.filter(r => r.statusKey === 'todo').length;
  }

  get failCount(): number {
    return this.rows.filter(r => r.statusKey === 'none' || r.statusKey === 'error').length;
  }

  private get slug(): string {
    return listModeSlug(this.mode, this.zone);
  }

  downloadAnswers(): void {
    const fileName = `reponses-${this.slug}-${this.baseFileName}.tsv`;
    downloadTsv(fileName, listAnswerHeaders(this.mode), this.rows.map(listAnswerCells));
    this.error = null;
    this.message = `Fichier des réponses téléchargé : ${fileName}`;
  }

  downloadExpanded(): void {
    this.isExpanding = true;
    this.error = null;
    this.message = null;
    this.expansion.expand(this.rows, this.mode, this.zone).subscribe({
      next: expanded => {
        const fileName = `reponses-detaillees-${this.slug}-${this.baseFileName}.tsv`;
        downloadTsv(fileName, expandedHeaders(this.mode), expanded.map(expandedCells));
        this.message = `Fichier détaillé téléchargé : ${fileName} (${expanded.length} ligne${expanded.length > 1 ? 's' : ''})`;
        this.isExpanding = false;
      },
      error: err => {
        this.error = err?.message || 'Erreur lors du décodage des codes à préciser.';
        this.isExpanding = false;
      }
    });
  }
}
