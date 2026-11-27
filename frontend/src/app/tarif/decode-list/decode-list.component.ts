import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { DecodeBatchItem, DecodeBatchRef, DecodeResult, SearchService } from '../services/search.service';
import { SearchRef, SearchStateService } from '../services/search-state.service';

interface DecodeRow {
  input: string;
  ok: boolean;
  error: string | null;
  officialCode: string;
  level: string;
  designation: string;
  context: string;
  taxes: string;
  zone: string;
  // Comparateur
  hs6?: string;
  dzCount?: number;
  euCount?: number;
}

const MAX_CODES = 200;

/**
 * Décodage par liste de codes (catégorie « Recherche de désignation - décodage »).
 * Gratuit pour les comptes connectés, 200 codes maximum par liste, export CSV.
 */
@Component({
  selector: 'app-decode-list',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="decode-list">
      <div class="input-card">
        <div class="input-head">
          <h3>{{ title }}</h3>
          <span class="free-pill">Gratuit · {{ maxCodes }} codes max</span>
        </div>
        <p class="hint">{{ hint }}</p>

        <textarea
          [(ngModel)]="input"
          rows="7"
          class="codes-input"
          [placeholder]="placeholder"
          [disabled]="isLoading"></textarea>

        <div class="input-actions">
          <label class="file-btn" [class.disabled]="isLoading">
            Importer un fichier (.csv, .txt)
            <input type="file" accept=".csv,.txt,.tsv" (change)="onFile($event)" [disabled]="isLoading" hidden />
          </label>
          <span class="count" [class.over]="parsedCodes.length > maxCodes">
            {{ parsedCodes.length }} code{{ parsedCodes.length > 1 ? 's' : '' }} détecté{{ parsedCodes.length > 1 ? 's' : '' }}
          </span>
          <span class="spacer"></span>
          @if (input.trim()) {
            <button type="button" class="btn-ghost" (click)="clear()" [disabled]="isLoading">Effacer</button>
          }
          <button type="button" class="btn-primary" (click)="decode()" [disabled]="isLoading || parsedCodes.length === 0 || parsedCodes.length > maxCodes">
            {{ isLoading ? 'Décodage en cours...' : 'Décoder la liste' }}
          </button>
        </div>

        @if (error) {
          <div class="error">{{ error }}</div>
        }
      </div>

      @if (rows.length > 0 && !isLoading) {
        <div class="results-card">
          <div class="results-head">
            <h3>Résultats <span class="muted">· {{ okCount }} décodé{{ okCount > 1 ? 's' : '' }} / {{ rows.length }}</span></h3>
            <button type="button" class="btn-ghost" (click)="exportCsv()">Exporter en CSV</button>
          </div>

          <div class="table-wrap">
            @if (ref === 'comparateur') {
              <table>
                <thead>
                  <tr>
                    <th>Code saisi</th>
                    <th>HS6</th>
                    <th>Désignation HS6</th>
                    <th class="num">Lignes DZ P10</th>
                    <th class="num">Lignes UE NC8</th>
                    <th></th>
                  </tr>
                </thead>
                <tbody>
                  @for (r of rows; track $index) {
                    <tr [class.row-error]="!r.ok">
                      <td class="mono">{{ r.input }}</td>
                      @if (r.ok) {
                        <td class="mono">{{ r.hs6 }}</td>
                        <td>{{ r.designation }}<div class="ctx">{{ r.context }}</div></td>
                        <td class="num">{{ r.dzCount }}</td>
                        <td class="num">{{ r.euCount }}</td>
                        <td><button type="button" class="link-btn" (click)="openDetail(r)">Détail</button></td>
                      } @else {
                        <td colspan="5" class="err-cell">{{ r.error }}</td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            } @else {
              <table>
                <thead>
                  <tr>
                    <th>Code saisi</th>
                    <th>Code officiel</th>
                    <th>Niveau</th>
                    <th>Désignation</th>
                    @if (ref !== 'hs6') { <th>Taxes</th> }
                    <th></th>
                  </tr>
                </thead>
                <tbody>
                  @for (r of rows; track $index) {
                    <tr [class.row-error]="!r.ok">
                      <td class="mono">{{ r.input }}</td>
                      @if (r.ok) {
                        <td class="mono">{{ r.officialCode }}@if (r.zone && ref !== 'hs6') { <span class="zone-tag">{{ r.zone }}</span> }</td>
                        <td>{{ r.level }}</td>
                        <td>{{ r.designation }}<div class="ctx">{{ r.context }}</div></td>
                        @if (ref !== 'hs6') { <td class="taxes">{{ r.taxes }}</td> }
                        <td><button type="button" class="link-btn" (click)="openDetail(r)">Détail</button></td>
                      } @else {
                        <td [attr.colspan]="ref !== 'hs6' ? 5 : 4" class="err-cell">{{ r.error }}</td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            }
          </div>
        </div>
      }
    </div>
  `,
  styles: [`
    .decode-list { max-width: 1000px; margin: 0 auto; display: flex; flex-direction: column; gap: 16px; }

    .input-card, .results-card {
      padding: 16px;
      border-radius: 14px;
      background: #0F1623;
      border: 1px solid rgba(255, 255, 255, 0.08);
    }

    .input-head, .results-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
    h3 { margin: 0; font-size: 1.02rem; color: #F1F5F9; }
    .muted { color: #64748B; font-weight: 500; font-size: 0.9rem; }
    .free-pill {
      font-size: 0.72rem;
      font-weight: 700;
      padding: 2px 9px;
      border-radius: 999px;
      background: rgba(16, 185, 129, 0.16);
      color: #34D399;
      border: 1px solid rgba(16, 185, 129, 0.3);
    }
    .hint { margin: 6px 0 10px; font-size: 0.82rem; color: #94A3B8; }

    .codes-input {
      width: 100%;
      box-sizing: border-box;
      padding: 12px;
      border-radius: 10px;
      border: 1px solid rgba(255, 255, 255, 0.12);
      background: #0B111C;
      color: #F8FAFC;
      font-family: var(--font-mono, 'JetBrains Mono', monospace);
      font-size: 0.86rem;
      resize: vertical;
    }

    .input-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin-top: 10px; }
    .spacer { flex: 1; }
    .count { font-size: 0.8rem; color: #94A3B8; }
    .count.over { color: #FCA5A5; font-weight: 700; }

    .file-btn {
      padding: 7px 12px;
      border-radius: 8px;
      border: 1px dashed rgba(255, 255, 255, 0.2);
      color: #CBD5E1;
      font-size: 0.8rem;
      cursor: pointer;
    }
    .file-btn:hover { border-color: rgba(16, 185, 129, 0.6); }
    .file-btn.disabled { opacity: 0.5; cursor: not-allowed; }

    .btn-primary {
      padding: 8px 16px;
      border-radius: 8px;
      border: none;
      background: #10B981;
      color: #052E1F;
      font-weight: 800;
      font-size: 0.86rem;
      cursor: pointer;
    }
    .btn-primary:disabled { opacity: 0.5; cursor: not-allowed; }
    .btn-ghost {
      padding: 7px 12px;
      border-radius: 8px;
      border: 1px solid rgba(255, 255, 255, 0.15);
      background: transparent;
      color: #E2E8F0;
      font-size: 0.82rem;
      cursor: pointer;
    }

    .error {
      margin-top: 10px;
      padding: 10px 12px;
      border-radius: 8px;
      background: rgba(239, 68, 68, 0.1);
      border: 1px solid rgba(239, 68, 68, 0.35);
      color: #FCA5A5;
      font-size: 0.85rem;
    }

    .table-wrap { margin-top: 12px; overflow-x: auto; }
    table { width: 100%; border-collapse: collapse; font-size: 0.84rem; }
    th {
      text-align: left;
      padding: 8px 10px;
      font-size: 0.72rem;
      text-transform: uppercase;
      letter-spacing: 0.04em;
      color: #64748B;
      border-bottom: 1px solid rgba(255, 255, 255, 0.1);
      white-space: nowrap;
    }
    td { padding: 8px 10px; border-bottom: 1px solid rgba(255, 255, 255, 0.05); color: #E2E8F0; vertical-align: top; }
    .num { text-align: right; }
    .mono { font-family: var(--font-mono, 'JetBrains Mono', monospace); white-space: nowrap; }
    .ctx { font-size: 0.74rem; color: #64748B; margin-top: 2px; }
    .taxes { white-space: nowrap; color: #FCD34D; }
    .zone-tag {
      margin-left: 6px;
      font-size: 0.66rem;
      padding: 0 5px;
      border-radius: 4px;
      background: rgba(255, 255, 255, 0.08);
      color: #94A3B8;
    }
    .row-error td { color: #94A3B8; }
    .err-cell { color: #FCA5A5 !important; font-size: 0.8rem; }
    .link-btn {
      border: none;
      background: none;
      color: #34D399;
      font-weight: 700;
      font-size: 0.8rem;
      cursor: pointer;
      padding: 0;
    }
    .link-btn:hover { text-decoration: underline; }
  `]
})
export class DecodeListComponent implements OnInit {
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private searchService = inject(SearchService);
  private state = inject(SearchStateService);

  readonly maxCodes = MAX_CODES;
  ref: SearchRef = 'dz';
  input = '';
  rows: DecodeRow[] = [];
  isLoading = false;
  error: string | null = null;

  ngOnInit(): void {
    this.ref = (this.route.snapshot.data['ref'] as SearchRef) || 'dz';
    this.input = this.state.decodeListInput[this.ref] || '';
    const saved = this.state.decodeListResults[this.ref] as DecodeRow[] | null | undefined;
    this.rows = saved || [];
  }

  get title(): string {
    switch (this.ref) {
      case 'hs6': return 'Décodage HS6 international par liste';
      case 'ue': return 'Décodage UE NC8 par liste';
      case 'comparateur': return 'Comparateur de codes DZ ↔ UE par liste';
      default: return 'Décodage DZ P10 par liste';
    }
  }

  get hint(): string {
    switch (this.ref) {
      case 'hs6': return 'Un code par ligne (2, 4 ou 6 chiffres). Séparateurs acceptés : retour à la ligne, point-virgule, virgule, tabulation.';
      case 'ue': return 'Un code par ligne (2 à 8 chiffres ; un code à 10 chiffres est décodé dans le tarif DZ).';
      case 'comparateur': return 'Un code par ligne (6 chiffres minimum : HS6, NC8 ou P10). Chaque code est comparé entre DZ et UE.';
      default: return 'Un code par ligne (2 à 10 chiffres ; un code à 8 chiffres est décodé dans la NC8 UE).';
    }
  }

  get placeholder(): string {
    switch (this.ref) {
      case 'hs6': return '08\n0804\n080410';
      case 'ue': return '0804.10.00\n87038010\n0101';
      case 'comparateur': return '080410\n870380\n0101.21';
      default: return '0804.10.00.00\n0101219100\n0808';
    }
  }

  /** Codes uniques détectés (première colonne de chaque ligne, au moins 2 chiffres). */
  get parsedCodes(): string[] {
    const seen = new Set<string>();
    const codes: string[] = [];
    for (const rawLine of (this.input || '').split(/\r?\n/)) {
      for (const cell of rawLine.split(/[;,\t]/)) {
        const value = cell.trim().replace(/^"+|"+$/g, '').trim();
        const digits = value.replace(/[^0-9]/g, '');
        if (digits.length < 2 || seen.has(digits)) {
          continue;
        }
        seen.add(digits);
        codes.push(value);
      }
    }
    return codes;
  }

  get okCount(): number {
    return this.rows.filter(r => r.ok).length;
  }

  onFile(event: Event): void {
    const target = event.target as HTMLInputElement;
    const file = target.files?.[0];
    if (!file) {
      return;
    }
    const reader = new FileReader();
    reader.onload = () => {
      const text = String(reader.result || '');
      // Première colonne uniquement pour les fichiers tabulaires
      this.input = text
        .split(/\r?\n/)
        .map(line => line.split(/[;,\t]/)[0] || '')
        .filter(line => line.replace(/[^0-9]/g, '').length >= 2)
        .join('\n');
      target.value = '';
    };
    reader.readAsText(file);
  }

  clear(): void {
    this.input = '';
    this.rows = [];
    this.error = null;
    this.state.decodeListInput[this.ref] = '';
    this.state.decodeListResults[this.ref] = null;
  }

  decode(): void {
    const codes = this.parsedCodes;
    if (codes.length === 0) {
      this.error = 'Aucun code détecté.';
      return;
    }
    if (codes.length > MAX_CODES) {
      this.error = `Maximum ${MAX_CODES} codes par liste (${codes.length} détectés).`;
      return;
    }
    this.isLoading = true;
    this.error = null;
    this.rows = [];

    this.searchService.decodeBatch(this.apiRef(), codes).subscribe({
      next: items => {
        this.rows = items.map(item => this.toRow(item));
        this.state.decodeListInput[this.ref] = this.input;
        this.state.decodeListResults[this.ref] = this.rows;
        this.isLoading = false;
      },
      error: err => {
        this.error = err?.message || 'Erreur lors du décodage de la liste.';
        this.isLoading = false;
      }
    });
  }

  openDetail(row: DecodeRow): void {
    const code = row.input;
    switch (this.ref) {
      case 'hs6':
        this.state.decodeInput = code;
        this.state.decodeResult = null;
        break;
      case 'comparateur':
        this.state.compareHs6Input = code;
        this.state.compareResult = null;
        break;
      default:
        if (row.zone === 'EU') {
          this.state.decodeP10Input_eu = code;
          this.state.decodeP10Result_eu = null;
        } else {
          this.state.decodeP10Input = code;
          this.state.decodeP10Result = null;
        }
    }
    const targetRef = this.ref === 'dz' || this.ref === 'ue' ? (row.zone === 'EU' ? 'ue' : 'dz') : this.ref;
    this.router.navigate(['/recherche/decodage', targetRef, 'code']);
  }

  exportCsv(): void {
    const sep = ';';
    const esc = (v: unknown) => `"${String(v ?? '').replace(/"/g, '""')}"`;
    const lines: string[] = [];
    if (this.ref === 'comparateur') {
      lines.push(['Code saisi', 'HS6', 'Désignation HS6', 'Lignes DZ P10', 'Lignes UE NC8', 'Erreur'].map(esc).join(sep));
      for (const r of this.rows) {
        lines.push([r.input, r.hs6 ?? '', r.designation, r.dzCount ?? '', r.euCount ?? '', r.error ?? ''].map(esc).join(sep));
      }
    } else {
      lines.push(['Code saisi', 'Code officiel', 'Zone', 'Niveau', 'Désignation', 'Contexte', 'Taxes', 'Erreur'].map(esc).join(sep));
      for (const r of this.rows) {
        lines.push([r.input, r.officialCode, r.zone, r.level, r.designation, r.context, r.taxes, r.error ?? ''].map(esc).join(sep));
      }
    }
    const blob = new Blob(['\uFEFF' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `decodage-${this.ref}-${new Date().toISOString().slice(0, 10)}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  }

  private apiRef(): DecodeBatchRef {
    switch (this.ref) {
      case 'hs6': return 'HS6';
      case 'ue': return 'EU';
      case 'comparateur': return 'COMPARE';
      default: return 'DZ';
    }
  }

  private toRow(item: DecodeBatchItem): DecodeRow {
    const base: DecodeRow = {
      input: item.input,
      ok: false,
      error: item.error || 'Code introuvable.',
      officialCode: '',
      level: '',
      designation: '',
      context: '',
      taxes: '',
      zone: ''
    };
    if (this.ref === 'comparateur') {
      const c = item.comparison;
      if (!c) {
        return base;
      }
      return {
        ...base,
        ok: true,
        error: null,
        hs6: this.formatHs6(c.hs6),
        designation: this.clean(c.position6?.description || c.position4?.description || c.chapitre?.description),
        context: this.clean(`Chapitre ${c.chapitre?.code ?? ''} · ${c.chapitre?.description ?? ''}`),
        dzCount: c.dz?.positions10?.length ?? 0,
        euCount: c.eu?.positions10?.length ?? 0
      };
    }
    const res = item.result;
    if (!res) {
      return base;
    }
    const leaf = this.leafItem(res);
    const zone = (res.zone || (this.ref === 'ue' ? 'EU' : 'DZ')).toUpperCase();
    return {
      ...base,
      ok: true,
      error: null,
      zone,
      officialCode: leaf?.formattedCode
        ? `${leaf.formattedCode}${leaf.checkDigit ? ' ' + leaf.checkDigit : ''}`
        : (leaf?.code || res.codeRecherche),
      level: this.levelLabel(res, zone),
      designation: this.clean(leaf?.description || res.position4?.description || res.chapitre?.description),
      context: this.contextLabel(res),
      taxes: this.taxesLabel(res, zone)
    };
  }

  private leafItem(res: DecodeResult) {
    if ((res.niveau === 'POSITION10' || res.niveau === 'POSITION8') && res.positions10?.length) {
      return res.positions10[0];
    }
    if (res.niveau === 'POSITION6' && res.positions6?.length) {
      return res.positions6[0];
    }
    if (res.niveau === 'POSITION4') {
      return res.position4;
    }
    return res.niveau === 'CHAPITRE' ? res.chapitre : null;
  }

  private levelLabel(res: DecodeResult, zone: string): string {
    switch (res.niveau) {
      case 'CHAPITRE': return 'Chapitre';
      case 'POSITION4': return 'Position (4)';
      case 'POSITION6': return 'Sous-position HS6';
      case 'POSITION8': return zone === 'EU' ? 'NC8' : 'Sous-position (8)';
      case 'POSITION10': return 'P10';
      default: return res.niveau || '';
    }
  }

  private contextLabel(res: DecodeResult): string {
    const parts: string[] = [];
    if (res.niveau !== 'CHAPITRE' && res.chapitre) {
      parts.push(`Ch. ${res.chapitre.code}`);
    }
    if ((res.niveau === 'POSITION6' || res.niveau === 'POSITION8' || res.niveau === 'POSITION10') && res.position4) {
      parts.push(`${res.position4.code} ${this.clean(res.position4.description)}`);
    }
    const children = res.niveau === 'POSITION6' || res.niveau === 'POSITION4' || res.niveau === 'CHAPITRE'
      ? (res.positions10?.length || 0)
      : 0;
    if (children > 1) {
      parts.push(`${children} lignes tarifaires`);
    }
    return parts.join(' · ');
  }

  private taxesLabel(res: DecodeResult, zone: string): string {
    if (this.ref === 'hs6' || !(res.niveau === 'POSITION10' || res.niveau === 'POSITION8')) {
      return '—';
    }
    const reg = res.positions10?.[0]?.regulatoryData;
    if (!reg) {
      return '—';
    }
    const pct = (v?: string) => {
      const t = (v || '').trim();
      if (!t || t === '-') return '—';
      return /^\d+(?:[.,]\d+)?$/.test(t) ? `${t} %` : t;
    };
    return zone === 'EU' ? `TDC ${pct(reg.dd)}` : `DD ${pct(reg.dd)} · TVA ${pct(reg.tva)}`;
  }

  private clean(text?: string | null): string {
    return (text || '').replace(/^[-–—\s]+/, '').trim();
  }

  private formatHs6(code: string): string {
    const d = (code || '').replace(/[^0-9]/g, '');
    return d.length === 6 ? `${d.substring(0, 4)}.${d.substring(4)}` : code;
  }
}
