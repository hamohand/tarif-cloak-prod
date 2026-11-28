import { Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, throwError, interval } from 'rxjs';
import { catchError, switchMap, takeWhile, startWith } from 'rxjs/operators';
import { TariffSearchEndpoint, TariffZone } from './search-state.service';

// Modèles TypeScript pour les batches
export interface SearchItem {
  customId: string;
  searchTerm: string;
  ragContext: string;
}

export interface BatchSearchRequest {
  searches: SearchItem[];
  endpoint?: TariffSearchEndpoint;
  zone?: TariffZone;
}

export interface BatchSubmitResponse {
  batchId: string;
  message: string;
  statusCode: number;
}

export interface BatchStatusResponse {
  batchId: string;
  status: string; // 'in_progress' | 'ended'
  requestCounts: {
    processing: number;
    succeeded: number;
    errored: number;
    canceled: number;
    expired: number;
  };
  createdAt: string;
  endedAt?: string;
  resultsAvailable: boolean;
  message: string;
}

export interface ParsedHsCode {
  code: string;
  description?: string;
  justification: string;
  /** Réponse standardisée des listes (voir ListAnswerItem) */
  niveau?: string;
  statut?: string;
  nbCodesNationaux?: number | null;
  commentaire?: string;
}

export interface BatchResult {
  customId: string;
  resultType: string; // 'succeeded' | 'errored' | 'canceled' | 'expired'
  content?: string;
  inputTokens?: number;
  outputTokens?: number;
  errorType?: string;
  errorMessage?: string;
  parsedCodes?: ParsedHsCode[];
}

export interface BatchResultsResponse {
  batchId: string;
  results: BatchResult[];
  message: string;
  totalResults: number;
  successCount: number;
  errorCount: number;
}

export interface UserBatchSummary {
  batchId: string;
  submittedAt: string;
  endpoint?: TariffSearchEndpoint;
  zone?: TariffZone;
  searchTerms?: Record<string, string>;
}

export class BatchApiError extends Error {
  constructor(message: string, public readonly status: number) {
    super(message);
    this.name = 'BatchApiError';
  }
}

@Injectable({
  providedIn: 'root'
})
export class BatchSearchService {
  private apiUrl = '/api/batch-search';

  constructor(private http: HttpClient) {}

  /**
   * Soumet un batch de recherches de codes douaniers (HS-06, P10 DZ ou NC8 UE).
   * @param searches Liste des recherches à traiter
   * @param endpoint Type de recherche ('positions6' | 'positions10')
   * @param zone Zone tarifaire ('DZ' | 'EU')
   * @returns Observable avec l'ID du batch créé
   */
  submitBatch(
    searches: SearchItem[],
    endpoint: TariffSearchEndpoint = 'positions6',
    zone: TariffZone = 'DZ'
  ): Observable<BatchSubmitResponse> {
    const request: BatchSearchRequest = { searches, endpoint, zone };

    return this.http.post<BatchSubmitResponse>(`${this.apiUrl}/submit`, request).pipe(
      catchError(this.handleError)
    );
  }

  /**
   * Récupère uniquement la liste des batches soumis par l'utilisateur connecté.
   */
  getMyBatches(): Observable<UserBatchSummary[]> {
    return this.http.get<UserBatchSummary[]>(`${this.apiUrl}/my-batches`).pipe(
      catchError(this.handleError)
    );
  }

  /**
   * Récupère le statut d'un batch.
   * @param batchId L'ID du batch
   * @returns Observable avec le statut du batch
   */
  getBatchStatus(batchId: string): Observable<BatchStatusResponse> {
    return this.http.get<BatchStatusResponse>(`${this.apiUrl}/status/${batchId}`).pipe(
      catchError(this.handleError)
    );
  }

  /**
   * Récupère les résultats d'un batch terminé et les normalise selon le type / la zone.
   * @param batchId L'ID du batch
   * @param endpoint Type de recherche ('positions6' | 'positions10')
   * @param zone Zone tarifaire ('DZ' | 'EU')
   * @returns Observable avec les résultats du batch
   */
  getBatchResults(
    batchId: string,
    endpoint: TariffSearchEndpoint = 'positions6',
    zone: TariffZone = 'DZ'
  ): Observable<BatchResultsResponse> {
    return this.http.get<BatchResultsResponse>(`${this.apiUrl}/results/${batchId}`, {
      params: { endpoint, zone }
    }).pipe(
      catchError(this.handleError)
    );
  }

  /**
   * Annule un batch en cours de traitement.
   * @param batchId L'ID du batch à annuler
   * @returns Observable avec le résultat de l'annulation
   */
  cancelBatch(batchId: string): Observable<{ batchId: string; canceled: boolean; message: string }> {
    return this.http.post<{ batchId: string; canceled: boolean; message: string }>(
      `${this.apiUrl}/cancel/${batchId}`,
      {}
    ).pipe(
      catchError(this.handleError)
    );
  }

  /**
   * Poll automatique du statut d'un batch jusqu'à ce qu'il soit terminé.
   * @param batchId L'ID du batch
   * @param intervalMs Intervalle de polling en millisecondes (défaut: 30 secondes)
   * @returns Observable qui émet le statut à chaque poll jusqu'à la fin
   */
  pollBatchStatus(batchId: string, intervalMs: number = 30000): Observable<BatchStatusResponse> {
    return interval(intervalMs).pipe(
      startWith(0), // Émettre immédiatement
      switchMap(() => this.getBatchStatus(batchId)),
      takeWhile(
        status => status.status === 'in_progress',
        true // Inclure la dernière émission (quand status !== 'in_progress')
      )
    );
  }

  /**
   * Parse le contenu JSON d'un résultat de batch.
   * Supporte aussi bien un tableau direct `[...]` qu'un objet `{"codes": [...]}`
   * (avec ou sans blocs markdown).
   * @param content Le contenu JSON en string
   * @returns Les codes HS parsés ou null en cas d'erreur
   */
  parseResultContent(content: string): ParsedHsCode[] | null {
    try {
      let cleaned = (content || '').trim();
      if (!cleaned) {
        return null;
      }
      if (cleaned.startsWith('```json')) {
        cleaned = cleaned.slice(7);
      } else if (cleaned.startsWith('```')) {
        cleaned = cleaned.slice(3);
      }
      if (cleaned.endsWith('```')) {
        cleaned = cleaned.slice(0, -3);
      }
      const parsed = JSON.parse(cleaned.trim());
      let rawItems: any[] | null = null;

      if (Array.isArray(parsed)) {
        rawItems = parsed;
      } else if (parsed && typeof parsed === 'object') {
        if (Array.isArray(parsed.items)) {
          rawItems = parsed.items;
        } else if (Array.isArray(parsed.codes)) {
          rawItems = parsed.codes;
        } else {
          for (const val of Object.values(parsed)) {
            if (Array.isArray(val)) {
              rawItems = val;
              break;
            }
          }
          if (!rawItems && 'code' in parsed) {
            rawItems = [parsed];
          }
        }
      }

      if (!rawItems) {
        return null;
      }

      return rawItems
        .filter((item: any) => item !== null && item !== undefined)
        .map((item: any): ParsedHsCode => {
          if (typeof item === 'string' || typeof item === 'number') {
            return { code: String(item).trim(), justification: '' };
          }
          if (typeof item === 'object') {
            const codeVal = item.code ?? item.hsCode ?? item.hs_code ?? '';
            const descVal = typeof item.description === 'string' ? item.description.trim() : '';
            const rawJustif = item.justification ?? '';
            const justifStr = Array.isArray(rawJustif)
              ? rawJustif.map((v: unknown) => String(v ?? '')).join(' ')
              : (typeof rawJustif === 'string' ? rawJustif : String(rawJustif ?? ''));
            return {
              code: typeof codeVal === 'string' ? codeVal.trim() : String(codeVal ?? ''),
              ...(descVal ? { description: descVal } : {}),
              justification: justifStr,
              ...(typeof item.niveau === 'string' ? { niveau: item.niveau } : {}),
              ...(typeof item.statut === 'string' ? { statut: item.statut } : {}),
              ...(typeof item.nbCodesNationaux === 'number' ? { nbCodesNationaux: item.nbCodesNationaux } : {}),
              ...(typeof item.commentaire === 'string' ? { commentaire: item.commentaire } : {})
            };
          }
          return { code: String(item), justification: '' };
        })
        .filter((item: ParsedHsCode) =>
          item.code.length > 0 || (item.description?.length ?? 0) > 0 || item.justification.length > 0
        );
    } catch (e) {
      console.error('Erreur lors du parsing du contenu:', e);
      return null;
    }
  }

  /**
   * Calcule les statistiques d'un batch.
   */
  calculateBatchStats(results: BatchResult[]): {
    total: number;
    succeeded: number;
    errored: number;
    totalInputTokens: number;
    totalOutputTokens: number;
    totalTokens: number;
  } {
    const succeeded = results.filter(r => r.resultType === 'succeeded').length;
    const errored = results.filter(r => r.resultType === 'errored').length;

    const totalInputTokens = results.reduce((sum, r) => sum + (r.inputTokens || 0), 0);
    const totalOutputTokens = results.reduce((sum, r) => sum + (r.outputTokens || 0), 0);

    return {
      total: results.length,
      succeeded,
      errored,
      totalInputTokens,
      totalOutputTokens,
      totalTokens: totalInputTokens + totalOutputTokens
    };
  }

  /**
   * Gestion des erreurs HTTP.
   */
  private handleError(error: HttpErrorResponse): Observable<never> {
    let errorMessage = 'Une erreur est survenue';

    if (error.status === 0) {
      errorMessage = 'Impossible de contacter le serveur. Vérifiez votre connexion.';
    } else if (error.status === 401) {
      errorMessage = 'Session expirée. Veuillez vous reconnecter.';
    } else if (error.status === 403) {
      errorMessage = 'Accès refusé. Vous n\'avez pas les permissions nécessaires.';
    } else if (error.status === 404) {
      errorMessage = 'Batch introuvable ou résultats non disponibles.';
    } else if (error.status >= 500) {
      errorMessage = 'Erreur serveur. Veuillez réessayer plus tard.';
    } else if (error.error) {
      if (typeof error.error === 'string') {
        errorMessage = error.error;
      } else if (error.error.message) {
        errorMessage = error.error.message;
      }
    }

    console.error('Erreur HTTP Batch:', {
      status: error.status,
      message: errorMessage,
      error: error
    });

    return throwError(() => new BatchApiError(errorMessage, error.status));
  }
}
