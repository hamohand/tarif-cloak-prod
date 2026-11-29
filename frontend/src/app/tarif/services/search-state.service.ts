import { Injectable } from '@angular/core';
import { BehaviorSubject } from 'rxjs';
import { DecodeResult, Hs6ComparisonResult, NeighborComparisonResponse } from './search.service';

export type TariffZone = 'DZ' | 'EU';
export type TariffSearchEndpoint = 'positions6' | 'positions10';

/** Catégorie de premier niveau de l'espace Recherche. */
export type SearchCategory = 'code' | 'decodage';
/** Référentiel (second niveau) : HS6 international, P10 DZ, NC8 UE ou comparateur DZ-UE. */
export type SearchRef = 'hs6' | 'dz' | 'ue' | 'comparateur';
/** Mode (troisième niveau) : recherche par produit / liste / batch, ou décodage par code / liste. */
export type SearchMode = 'produit' | 'liste' | 'batch' | 'code';

export const SEARCH_REFS: SearchRef[] = ['hs6', 'dz', 'ue', 'comparateur'];

export interface SearchResultItem {
  decoded: DecodeResult;
  justification: string | null;
  aiCode: string; // code original retourné par l'IA (avant décodage du parent)
}

@Injectable({ providedIn: 'root' })
export class SearchStateService {
  private readonly ZONE_STORAGE_KEY = 'tci_zone';

  readonly selectedZone$ = new BehaviorSubject<TariffZone>(this.readInitialZone());
  readonly compareMode$ = new BehaviorSubject<boolean>(false);

  // SearchComponent — positions6
  searchTerm_hs: string = '';
  searchResults_hs: any[] | null = null;
  searchDecoded_hs: SearchResultItem[] | null = null;
  comparison_hs: NeighborComparisonResponse | null = null;

  // SearchComponent — positions10 / NC8 par zone
  searchTerm_p10: string = '';
  searchResults_p10: any[] | null = null;
  searchDecoded_p10: SearchResultItem[] | null = null;
  comparison_p10: NeighborComparisonResponse | null = null;

  searchTerm_p10_eu: string = '';
  searchDecoded_p10_eu: SearchResultItem[] | null = null;
  comparison_p10_eu: NeighborComparisonResponse | null = null;

  // Comparateur de recherche DZ P10 + UE NC8 (même désignation, 2 résultats)
  compareSearchTerm: string = '';
  searchDecoded_cmp_dz: SearchResultItem[] | null = null;
  searchDecoded_cmp_eu: SearchResultItem[] | null = null;

  // Décodage par liste de codes (par référentiel)
  decodeListInput: Partial<Record<SearchRef, string>> = {};
  decodeListResults: Partial<Record<SearchRef, unknown[] | null>> = {};

  // DecodeComponent
  decodeInput: string = '';
  decodeResult: DecodeResult | null = null;

  // DecodeP10Component (par zone + comparateur)
  decodeP10Input: string = '';
  decodeP10Result: DecodeResult | null = null;

  decodeP10Input_eu: string = '';
  decodeP10Result_eu: DecodeResult | null = null;

  compareHs6Input: string = '';
  compareResult: Hs6ComparisonResult | null = null;

  // Recherche par liste & Batch — type de recherche ('positions10' = P10 DZ / NC8 UE, 'positions6' = HS-06)
  listSearchEndpoint: TariffSearchEndpoint = 'positions10';
  batchSearchEndpoint: TariffSearchEndpoint = 'positions10';

  get zone(): TariffZone {
    return this.selectedZone$.value;
  }

  setZone(zone: TariffZone): void {
    const norm: TariffZone = zone === 'EU' ? 'EU' : 'DZ';
    if (this.selectedZone$.value !== norm) {
      this.selectedZone$.next(norm);
    }
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem(this.ZONE_STORAGE_KEY, norm);
      }
    } catch {
      // Ignore storage errors (private mode / SSR)
    }
  }

  get compareMode(): boolean {
    return this.compareMode$.value;
  }

  set compareMode(value: boolean) {
    if (this.compareMode$.value !== value) {
      this.compareMode$.next(value);
    }
  }

  private readInitialZone(): TariffZone {
    try {
      if (typeof localStorage !== 'undefined') {
        const stored = localStorage.getItem(this.ZONE_STORAGE_KEY);
        if (stored === 'EU' || stored === 'DZ') {
          return stored;
        }
      }
    } catch {
      // Ignore storage errors
    }
    return 'DZ';
  }
}
