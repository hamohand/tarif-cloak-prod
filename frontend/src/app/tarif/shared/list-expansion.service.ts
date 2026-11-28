import { Injectable, inject } from '@angular/core';
import { Observable, from, of } from 'rxjs';
import { concatMap, map, toArray } from 'rxjs/operators';
import { DecodeBatchItem, DecodeBatchRef, DecodeResult, RegulatoryData, SearchService } from '../services/search.service';
import { TariffSearchEndpoint, TariffZone } from '../services/search-state.service';
import { ListAnswerRow, cleanDesignation } from './list-answer';
import { formatOfficialCode } from './national-code-format';

/** Ligne du fichier n° 2 : une ligne par sous-position (nationale en P10 / NC8, SH6 en HS-06). */
export interface ExpandedListRow {
  index: number;
  article: string;
  answerCode: string;
  code: string;
  designation: string;
  context: string;
  taxes: string;
  remark: string;
}

const MAX_DECODE_CODES = 200;
const digitsOf = (value: string | null | undefined): string => (value || '').replace(/[^0-9]/g, '');

export function expandedHeaders(mode: TariffSearchEndpoint): string[] {
  return [
    'N°',
    'Article',
    'Code de la réponse',
    mode === 'positions10' ? 'Code national' : 'Code SH6',
    'Désignation officielle',
    'Contexte (titres)',
    'Taxes',
    'Remarque'
  ];
}

export function expandedCells(row: ExpandedListRow): string[] {
  return [String(row.index), row.article, row.answerCode, row.code, row.designation, row.context, row.taxes, row.remark];
}

/**
 * Développe les réponses d'une liste (fichier n° 1) en un fichier détaillé (fichier n° 2)
 * à l'aide du décodage par liste (`POST /api/decode-p10/batch`) : gratuit, sans crédit IA.
 */
@Injectable({ providedIn: 'root' })
export class ListExpansionService {
  private searchService = inject(SearchService);

  expand(rows: ListAnswerRow[], mode: TariffSearchEndpoint, zone: TariffZone): Observable<ExpandedListRow[]> {
    const ref: DecodeBatchRef = mode === 'positions10' ? (zone === 'EU' ? 'EU' : 'DZ') : 'HS6';
    const codes = Array.from(new Set(
      rows.filter(r => (r.statusKey === 'ok' || r.statusKey === 'todo') && r.rawCode).map(r => r.rawCode)
    ));
    const chunks: string[][] = [];
    for (let i = 0; i < codes.length; i += MAX_DECODE_CODES) {
      chunks.push(codes.slice(i, i + MAX_DECODE_CODES));
    }

    const decoded$: Observable<DecodeBatchItem[]> = chunks.length === 0
      ? of([])
      : from(chunks).pipe(
          concatMap(chunk => this.searchService.decodeBatch(ref, chunk)),
          toArray(),
          map(lists => lists.flat())
        );

    return decoded$.pipe(
      map(items => {
        const byCode = new Map<string, DecodeBatchItem>();
        for (const item of items) {
          byCode.set(digitsOf(item.input), item);
        }
        return rows.flatMap(row => this.expandRow(row, byCode.get(row.rawCode), mode, zone));
      })
    );
  }

  private expandRow(
    row: ListAnswerRow,
    item: DecodeBatchItem | undefined,
    mode: TariffSearchEndpoint,
    zone: TariffZone
  ): ExpandedListRow[] {
    const base: ExpandedListRow = {
      index: row.index,
      article: row.article,
      answerCode: row.code,
      code: '',
      designation: '',
      context: '',
      taxes: '',
      remark: ''
    };
    if (row.statusKey === 'none' || row.statusKey === 'error') {
      return [{ ...base, remark: `${row.statut} : ${row.commentaire}` }];
    }
    const res = item?.result;
    if (!res) {
      return [{
        ...base,
        code: row.code,
        designation: row.designation,
        remark: item?.error || 'Décodage indisponible pour ce code.'
      }];
    }
    const remarkFor = () => (row.statusKey === 'ok' ? '' : `Sous-position de ${row.code}`);

    if (mode === 'positions10') {
      const target = zone === 'EU' ? 8 : 10;
      const prefix = row.rawCode.slice(0, Math.min(row.rawCode.length, target));
      const leaves = (res.positions10 || []).filter(p => {
        const d = digitsOf(p.code);
        return d.length === target && d.startsWith(prefix);
      });
      if (leaves.length === 0) {
        return [{ ...base, code: row.code, designation: row.designation, remark: 'Aucune sous-position nationale trouvée.' }];
      }
      return leaves.map(p => ({
        ...base,
        code: p.formattedCode || formatOfficialCode(p.code),
        designation: cleanDesignation(p.description),
        context: this.contextFor(res, p.code, leaves.length === 1),
        taxes: this.taxesLabel(p.regulatoryData, zone),
        remark: remarkFor()
      }));
    }

    const hs6List = (res.positions6 || []).filter(p => {
      const d = digitsOf(p.code);
      return d.length === 6 && d.startsWith(row.rawCode.slice(0, 6));
    });
    if (hs6List.length === 0) {
      return [{ ...base, code: row.code, designation: row.designation, remark: 'Aucune sous-position SH6 trouvée.' }];
    }
    const pos4Context = res.position4 ? `${res.position4.code} ${cleanDesignation(res.position4.description)}` : '';
    return hs6List.map(p => ({
      ...base,
      code: formatOfficialCode(p.code),
      designation: cleanDesignation(p.description),
      context: pos4Context,
      taxes: '—',
      remark: remarkFor()
    }));
  }

  private contextFor(res: DecodeResult, code: string, single: boolean): string {
    const titles = res.titresParPosition10?.[code]
      ?? (single && (res.niveau === 'POSITION10' || res.niveau === 'POSITION8') ? (res.titresPosition10 ?? []) : []);
    return titles.map(t => cleanDesignation(t)).filter(Boolean).join(' › ');
  }

  private taxesLabel(reg: RegulatoryData | undefined, zone: TariffZone): string {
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
}
