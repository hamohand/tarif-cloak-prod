import { TariffSearchEndpoint, TariffZone } from '../services/search-state.service';
import { formatOfficialCode } from './national-code-format';

/**
 * Réponse standardisée renvoyée par le search-service pour les recherches par listes
 * (temps réel `format=liste` et résultats batch).
 */
export interface ListAnswerItem {
  code: string;
  description?: string;
  justification?: string;
  /** P10, NC8, SH6, POSITION4 ou CHAPITRE */
  niveau?: string;
  /** CODE_RETENU ou A_PRECISER */
  statut?: string;
  nbCodesNationaux?: number | null;
  commentaire?: string;
}

export type ListAnswerStatusKey = 'ok' | 'todo' | 'none' | 'error';

/** Ligne du tableau commun des listes (une ligne par article), identique à l'écran et dans le fichier n° 1. */
export interface ListAnswerRow {
  index: number;
  article: string;
  /** Code en notation officielle (1206.00.10.00, 1206.00, 8544) */
  code: string;
  /** Code brut (chiffres uniquement) */
  rawCode: string;
  niveau: string;
  statut: string;
  statusKey: ListAnswerStatusKey;
  designation: string;
  nbCodes: number | null;
  commentaire: string;
  justification: string;
  autres: string;
}

const digitsOf = (value: string | null | undefined): string => (value || '').replace(/[^0-9]/g, '');

/** Retire les tirets de niveau et le « : » final des libellés officiels. */
export function cleanDesignation(text: string | null | undefined): string {
  return (text || '').replace(/^[-–—\s]+/, '').replace(/\s*:\s*$/, '').trim();
}

export function retainedStatusLabel(mode: TariffSearchEndpoint): string {
  return mode === 'positions10' ? 'Code national' : 'Code SH6';
}

function niveauLabel(niveau: string | undefined, code: string, zone: TariffZone): string {
  switch ((niveau || '').toUpperCase()) {
    case 'P10': return 'P10';
    case 'NC8': return 'NC8';
    case 'SH6': return 'SH6';
    case 'POSITION4': return 'Position 4';
    case 'CHAPITRE': return 'Chapitre';
  }
  const len = digitsOf(code).length;
  if (len === 10) return 'P10';
  if (len === 8) return zone === 'EU' ? 'NC8' : 'Sous-position (8)';
  if (len === 6) return 'SH6';
  if (len === 4) return 'Position 4';
  return len > 0 ? 'Chapitre' : '';
}

function isRetained(item: ListAnswerItem, mode: TariffSearchEndpoint, zone: TariffZone): boolean {
  if (item.statut) {
    return item.statut === 'CODE_RETENU';
  }
  const len = digitsOf(item.code).length;
  return mode === 'positions10' ? len === (zone === 'EU' ? 8 : 10) : len === 6;
}

/**
 * Construit la ligne standardisée d'un article (même logique pour la liste temps réel et la liste batch).
 * La première réponse est la réponse principale ; les suivantes alimentent « Autres propositions ».
 */
export function buildListAnswerRow(
  index: number,
  article: string,
  items: ListAnswerItem[] | null | undefined,
  mode: TariffSearchEndpoint,
  zone: TariffZone,
  error?: string | null
): ListAnswerRow {
  const empty = {
    index,
    article,
    code: '',
    rawCode: '',
    niveau: '',
    designation: '',
    nbCodes: null,
    justification: '',
    autres: ''
  };
  if (error) {
    return { ...empty, statut: 'Erreur', statusKey: 'error', commentaire: error };
  }
  const valid = (items || []).filter(i => i && digitsOf(i.code).length > 0);
  if (valid.length === 0) {
    return {
      ...empty,
      statut: 'Aucun code',
      statusKey: 'none',
      commentaire: "L'IA n'a retourné aucun code exploitable pour cet article."
    };
  }
  const main = valid[0];
  const ok = isRetained(main, mode, zone);
  return {
    index,
    article,
    code: formatOfficialCode(main.code),
    rawCode: digitsOf(main.code),
    niveau: niveauLabel(main.niveau, main.code, zone),
    statut: ok ? retainedStatusLabel(mode) : 'À préciser',
    statusKey: ok ? 'ok' : 'todo',
    designation: cleanDesignation(main.description),
    nbCodes: main.nbCodesNationaux ?? (ok ? 1 : null),
    commentaire: main.commentaire
      || (ok ? '' : 'Code à préciser : utilisez « Développer les codes à préciser » ou le décodage par liste.'),
    justification: (main.justification || '').trim(),
    autres: valid.slice(1).map(i => formatOfficialCode(i.code)).join(' · ')
  };
}

export function listAnswerHeaders(mode: TariffSearchEndpoint): string[] {
  return [
    'N°',
    'Article',
    'Code',
    'Niveau',
    'Statut',
    'Désignation officielle',
    mode === 'positions10' ? 'Codes nationaux possibles' : 'Codes SH6 possibles',
    'Commentaire',
    'Justification IA',
    'Autres propositions'
  ];
}

export function listAnswerCells(row: ListAnswerRow): string[] {
  return [
    String(row.index),
    row.article,
    row.code,
    row.niveau,
    row.statut,
    row.designation,
    row.nbCodes == null ? '' : String(row.nbCodes),
    row.commentaire,
    row.justification,
    row.autres
  ];
}

export function listModeSlug(mode: TariffSearchEndpoint, zone: TariffZone): string {
  if (mode === 'positions10') {
    return zone === 'EU' ? 'nc8-ue' : 'p10-dz';
  }
  return 'hs6';
}

/** Télécharge un fichier TSV UTF-8 (avec BOM pour Excel), format commun des deux listes. */
export function downloadTsv(fileName: string, headers: string[], rows: string[][]): void {
  const esc = (value: unknown) => String(value ?? '').replace(/[\t\r\n]+/g, ' ').trim();
  const content = [headers, ...rows].map(r => r.map(esc).join('\t')).join('\r\n');
  const blob = new Blob(['\uFEFF' + content], { type: 'text/tab-separated-values;charset=utf-8;' });
  const url = window.URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  link.style.display = 'none';
  document.body.appendChild(link);
  link.click();
  setTimeout(() => {
    link.parentNode?.removeChild(link);
    window.URL.revokeObjectURL(url);
  }, 1000);
}
