import { Component, OnInit, OnDestroy, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { EditionService } from '../../core/services/edition.service';
import { SearchStateService, TariffSearchEndpoint, TariffZone } from '../services/search-state.service';
import { ListAnswerRow, buildListAnswerRow } from '../shared/list-answer';
import { ListAnswersPanelComponent } from '../shared/list-answers-panel.component';
import {
  BatchSearchService,
  SearchItem,
  BatchStatusResponse,
  BatchResultsResponse
} from '../services/batch-search.service';
import { Subscription } from 'rxjs';
import * as XLSX from 'xlsx';

interface BatchInfo {
  batchId: string;
  submittedAt: Date;
  endpoint?: TariffSearchEndpoint;
  zone?: TariffZone;
  status?: BatchStatusResponse;
  results?: BatchResultsResponse;
  rows?: ListAnswerRow[];
  error?: string;
  searchTermsMap?: Map<string, string>; // customId -> searchTerm
}

@Component({
  selector: 'app-batch-search',
  standalone: true,
  imports: [CommonModule, FormsModule, ListAnswersPanelComponent],
  templateUrl: './batch-search.component.html',
  styleUrls: ['./batch-search.component.css']
})
export class BatchSearchComponent implements OnInit, OnDestroy {
  // État de l'upload de fichier
  selectedFile: File | null = null;
  fileContent: string = '';

  // Terme de recherche manuel (pour test rapide)
  manualSearchTerms: string = '';

  // Liste des batches soumis
  batches: BatchInfo[] = [];

  // Batch actuellement sélectionné pour affichage
  selectedBatch: BatchInfo | null = null;

  // État de chargement
  isSubmitting: boolean = false;
  isLoadingResults: boolean = false;

  // Subscriptions pour le polling
  private pollingSubscriptions: Map<string, Subscription> = new Map();
  private parsedContentCache: Map<string, any[]> = new Map();
  private editionService = inject(EditionService);
  public state = inject(SearchStateService);
  private zoneSub?: Subscription;
  currentZone: TariffZone = this.state.zone;

  get isLocalMode(): boolean {
    return this.editionService.isLocalMode();
  }

  get maxBatchItems(): number {
    return this.isLocalMode ? 300 : 1000;
  }

  get searchEndpoint(): TariffSearchEndpoint {
    return this.state.batchSearchEndpoint;
  }

  setSearchEndpoint(endpoint: TariffSearchEndpoint): void {
    if (this.isSubmitting) return;
    this.state.batchSearchEndpoint = endpoint;
  }

  getBatchModeBadge(batch: BatchInfo | null | undefined): string {
    const ep = batch?.endpoint || 'positions10';
    const zn = batch?.zone || 'DZ';
    if (ep === 'positions10') {
      return zn === 'EU' ? 'NC8 · UE' : 'P10 · DZ';
    }
    return 'HS-06';
  }

  getTokenTotals(batch: BatchInfo | null): { input: number; output: number } {
    const list = batch?.results?.results || [];
    return {
      input: list.reduce((sum, r) => sum + (r.inputTokens || 0), 0),
      output: list.reduce((sum, r) => sum + (r.outputTokens || 0), 0)
    };
  }

  constructor(private batchSearchService: BatchSearchService) {}

  ngOnInit(): void {
    this.zoneSub = this.state.selectedZone$.subscribe(z => { this.currentZone = z; });
    // Charger les batches depuis localStorage si disponible
    this.loadBatchesFromStorage();

    // Reprendre le polling pour les batches en cours
    this.resumePollingForInProgressBatches();

    // Pré-sélectionner le batch le plus récent (et charger ses résultats s'il est terminé)
    if (this.batches.length > 0 && !this.selectedBatch) {
      this.selectBatch(this.batches[0]);
    }
  }

  ngOnDestroy(): void {
    this.zoneSub?.unsubscribe();
    // Nettoyer toutes les subscriptions de polling
    this.pollingSubscriptions.forEach(sub => sub.unsubscribe());
    this.pollingSubscriptions.clear();
  }

  /**
   * Gère la sélection d'un fichier.
   */
  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    if (input.files && input.files.length > 0) {
      this.selectedFile = input.files[0];
      this.readFile();
    }
  }

  /**
   * Lit le contenu du fichier sélectionné.
   * Pour Excel/ODS: utilise ArrayBuffer
   * Pour TXT/CSV/TSV: utilise Text
   */
  private readFile(): void {
    if (!this.selectedFile) return;

    const extension = this.selectedFile.name.split('.').pop()?.toLowerCase();
    const isExcelOrOds = ['xls', 'xlsx', 'ods'].includes(extension || '');

    const reader = new FileReader();

    if (isExcelOrOds) {
      // Pour Excel/ODS: lire comme ArrayBuffer
      reader.onload = (e) => {
        const data = e.target?.result as ArrayBuffer;
        if (data) {
          try {
            const workbook = XLSX.read(data, { type: 'array' });
            // Prendre la première feuille
            const firstSheetName = workbook.SheetNames[0];
            const worksheet = workbook.Sheets[firstSheetName];
            // Convertir en CSV (avec tabulation comme séparateur)
            this.fileContent = XLSX.utils.sheet_to_csv(worksheet, { FS: '\t' });
          } catch (error) {
            console.error('Erreur lors de la lecture du fichier Excel/ODS:', error);
            alert('Erreur lors de la lecture du fichier. Assurez-vous que c\'est un fichier Excel/ODS valide.');
          }
        }
      };
      reader.readAsArrayBuffer(this.selectedFile);
    } else {
      // Pour TXT/CSV/TSV: lire comme texte
      reader.onload = (e) => {
        this.fileContent = e.target?.result as string;
      };
      reader.readAsText(this.selectedFile);
    }
  }

  /**
   * Soumet un batch de recherches depuis le fichier ou le texte manuel.
   */
  submitBatch(): void {
    // Déterminer la source des termes de recherche
    let searchTerms: string[] = [];

    if (this.manualSearchTerms.trim()) {
      // Mode manuel : split par ligne
      searchTerms = this.manualSearchTerms
        .split('\n')
        .map(term => term.trim())
        .filter(term => term.length > 0);
    } else if (this.fileContent) {
      // Mode fichier : détecter le format et parser en conséquence
      searchTerms = this.parseFileContent(this.fileContent, this.selectedFile?.name || '');
    }

    if (searchTerms.length === 0) {
      alert('Veuillez saisir des termes de recherche ou sélectionner un fichier.');
      return;
    }

    if (searchTerms.length > this.maxBatchItems) {
      alert(`Maximum ${this.maxBatchItems} recherches par batch. Veuillez réduire la liste.`);
      return;
    }

    const endpoint: TariffSearchEndpoint = this.searchEndpoint;
    const zone: TariffZone = this.currentZone;

    // Créer les items de recherche et le mapping customId -> searchTerm
    const searchTermsMap = new Map<string, string>();
    const searches: SearchItem[] = searchTerms.map((term, index) => {
      const customId = `search-${Date.now()}-${index}`;
      searchTermsMap.set(customId, term);
      return {
        customId: customId,
        searchTerm: term,
        ragContext: this.buildDefaultRagContext(endpoint, zone)
      };
    });

    // Soumettre le batch
    this.isSubmitting = true;

    this.batchSearchService.submitBatch(searches, endpoint, zone).subscribe({
      next: (response) => {
        console.log('Batch soumis avec succès:', response);

        // Créer une entrée de batch avec le mapping des termes de recherche
        const batchInfo: BatchInfo = {
          batchId: response.batchId,
          submittedAt: new Date(),
          endpoint,
          zone,
          searchTermsMap: searchTermsMap
        };

        this.batches.unshift(batchInfo);
        this.selectedBatch = batchInfo;
        this.saveBatchesToStorage();

        // Démarrer le polling pour ce batch
        this.startPollingForBatch(response.batchId);

        // Réinitialiser le formulaire
        this.manualSearchTerms = '';
        this.fileContent = '';
        this.selectedFile = null;

        this.isSubmitting = false;
      },
      error: (error) => {
        console.error('Erreur lors de la soumission du batch:', error);
        alert('Erreur lors de la soumission: ' + error.message);
        this.isSubmitting = false;
      }
    });
  }

  /**
   * Sélectionne un batch pour afficher ses détails.
   */
  selectBatch(batch: BatchInfo): void {
    this.selectedBatch = batch;

    // Si le batch est terminé mais n'a pas de résultats, les charger
    if (batch.status?.status === 'ended' && batch.status.resultsAvailable && !batch.results) {
      this.loadBatchResults(batch.batchId);
    }
  }

  /**
   * Charge les résultats d'un batch terminé.
   */
  loadBatchResults(batchId: string): void {
    this.isLoadingResults = true;
    const existing = this.batches.find(b => b.batchId === batchId);
    const endpoint: TariffSearchEndpoint = existing?.endpoint || 'positions10';
    const zone: TariffZone = existing?.zone || 'DZ';

    this.batchSearchService.getBatchResults(batchId, endpoint, zone).subscribe({
      next: (results) => {
        const batch = this.batches.find(b => b.batchId === batchId);
        if (batch) {
          batch.results = results;
          batch.rows = this.buildRows(batch, results);
          this.saveBatchesToStorage();
        }
        this.isLoadingResults = false;
      },
      error: (error) => {
        console.error('Erreur lors du chargement des résultats:', error);
        const batch = this.batches.find(b => b.batchId === batchId);
        if (batch) {
          batch.error = error.message;
        }
        this.isLoadingResults = false;
      }
    });
  }

  private buildRows(batch: BatchInfo, results: BatchResultsResponse): ListAnswerRow[] {
    const mode: TariffSearchEndpoint = batch.endpoint || 'positions10';
    const zone: TariffZone = batch.zone || 'DZ';
    const list = Array.isArray(results?.results) ? results.results : [];
    const order = (customId: string, fallback: number): number => {
      const m = /-(\d+)$/.exec(customId || '');
      return m ? Number(m[1]) : fallback;
    };
    return list
      .map((r, i) => ({ r, pos: order(r.customId, i) }))
      .sort((a, b) => a.pos - b.pos)
      .map(({ r, pos }) => {
        const article = batch.searchTermsMap?.get(r.customId) || r.customId;
        if (r.resultType !== 'succeeded') {
          return buildListAnswerRow(pos + 1, article, null, mode, zone,
            r.errorMessage || r.errorType || 'Erreur lors du traitement de cet article.');
        }
        const parsed = r.content ? this.parseResultContent(r.content) : [];
        return buildListAnswerRow(pos + 1, article, parsed, mode, zone);
      });
  }

  /**
   * Annule un batch en cours.
   */
  cancelBatch(batchId: string): void {
    if (!confirm('Êtes-vous sûr de vouloir annuler ce batch ?')) {
      return;
    }

    this.batchSearchService.cancelBatch(batchId).subscribe({
      next: (response) => {
        console.log('Batch annulé:', response);
        // Arrêter le polling
        this.stopPollingForBatch(batchId);
        // Recharger le statut
        this.refreshBatchStatus(batchId);
      },
      error: (error) => {
        console.error('Erreur lors de l\'annulation:', error);
        alert('Erreur lors de l\'annulation: ' + error.message);
      }
    });
  }

  /**
   * Rafraîchit le statut d'un batch.
   */
  refreshBatchStatus(batchId: string): void {
    this.batchSearchService.getBatchStatus(batchId).subscribe({
      next: (status) => {
        const batch = this.batches.find(b => b.batchId === batchId);
        if (batch) {
          batch.status = status;
          this.saveBatchesToStorage();
        }
      },
      error: (error) => {
        console.error('Erreur lors du rafraîchissement du statut:', error);
      }
    });
  }

  /**
   * Démarre le polling pour un batch.
   */
  private startPollingForBatch(batchId: string): void {
    // Éviter les doublons
    if (this.pollingSubscriptions.has(batchId)) {
      return;
    }

    const pollIntervalMs = this.isLocalMode ? 5000 : 30000;
    const subscription = this.batchSearchService.pollBatchStatus(batchId, pollIntervalMs).subscribe({
      next: (status) => {
        const batch = this.batches.find(b => b.batchId === batchId);
        if (batch) {
          batch.status = status;
          this.saveBatchesToStorage();

          // Si terminé, arrêter le polling et charger les résultats
          if (status.status === 'ended') {
            this.stopPollingForBatch(batchId);
            if (status.resultsAvailable) {
              this.loadBatchResults(batchId);
            }
          }
        }
      },
      error: (error) => {
        console.error('Erreur lors du polling:', error);
        this.stopPollingForBatch(batchId);
      }
    });

    this.pollingSubscriptions.set(batchId, subscription);
  }

  /**
   * Arrête le polling pour un batch.
   */
  private stopPollingForBatch(batchId: string): void {
    const subscription = this.pollingSubscriptions.get(batchId);
    if (subscription) {
      subscription.unsubscribe();
      this.pollingSubscriptions.delete(batchId);
    }
  }

  /**
   * Reprend le polling pour les batches en cours.
   */
  private resumePollingForInProgressBatches(): void {
    this.batches
      .filter(b => b.status?.status === 'in_progress')
      .forEach(b => this.startPollingForBatch(b.batchId));
  }

  /**
   * Parse le contenu d'un résultat JSON (avec mémoïsation pour éviter le re-rendu *ngFor).
   */
  parseResultContent(content: string): any[] {
    if (!content) {
      return [];
    }
    const cached = this.parsedContentCache.get(content);
    if (cached) {
      return cached;
    }
    const parsed = this.batchSearchService.parseResultContent(content);
    const list = Array.isArray(parsed) ? parsed : [];
    this.parsedContentCache.set(content, list);
    return list;
  }

  /**
   * Sauvegarde les batches dans localStorage.
   */
  private saveBatchesToStorage(): void {
    try {
      // Ne sauvegarder que les métadonnées essentielles (pas les résultats complets)
      const batchesToSave = this.batches.map(b => ({
        batchId: b.batchId,
        submittedAt: b.submittedAt,
        endpoint: b.endpoint || 'positions10',
        zone: b.zone || 'DZ',
        status: b.status,
        // Convertir Map en objet pour la sérialisation JSON
        searchTermsMap: b.searchTermsMap ? Object.fromEntries(b.searchTermsMap) : undefined
      }));
      localStorage.setItem('batches', JSON.stringify(batchesToSave));
    } catch (e) {
      console.warn('Impossible de sauvegarder les batches dans localStorage:', e);
    }
  }

  /**
   * Charge les batches depuis localStorage.
   */
  private loadBatchesFromStorage(): void {
    try {
      const saved = localStorage.getItem('batches');
      if (saved) {
        this.batches = JSON.parse(saved).map((b: any) => ({
          ...b,
          submittedAt: new Date(b.submittedAt),
          // Reconvertir l'objet en Map
          searchTermsMap: b.searchTermsMap ? new Map(Object.entries(b.searchTermsMap)) : undefined
        }));
      }
    } catch (e) {
      console.warn('Impossible de charger les batches depuis localStorage:', e);
    }
  }

  /**
   * Parse le contenu d'un fichier selon son extension.
   * Supporte .txt, .csv, .tsv, .xls, .xlsx, .ods
   */
  private parseFileContent(content: string, fileName: string): string[] {
    const extension = fileName.split('.').pop()?.toLowerCase();

    // Excel et ODS sont convertis en TSV dans readFile(), donc on les traite comme TSV
    if (extension === 'tsv' || extension === 'xls' || extension === 'xlsx' || extension === 'ods') {
      // Fichier TSV/Excel/ODS : extraire la première colonne de chaque ligne
      return content
        .split('\n')
        .map(line => {
          const columns = line.split('\t');
          // Prendre la première colonne (ou toute la ligne si pas de tabulation)
          return columns[0].trim();
        })
        .filter(term => term.length > 0);
    } else if (extension === 'csv') {
      // Fichier CSV : extraire la première colonne de chaque ligne
      // Note: pour un parsing CSV plus robuste (avec guillemets, etc.),
      // utilisez une bibliothèque comme PapaParse
      return content
        .split('\n')
        .map(line => {
          // Simple parsing CSV : split par virgule
          const columns = line.split(',');
          return columns[0].trim().replace(/^["']|["']$/g, ''); // Enlever les guillemets
        })
        .filter(term => term.length > 0);
    } else {
      // Fichier TXT ou autre : une ligne = un terme
      return content
        .split('\n')
        .map(term => term.trim())
        .filter(term => term.length > 0);
    }
  }

  /**
   * Construit un contexte RAG par défaut simplifié.
   * En production, vous devriez récupérer le vrai RAG depuis le backend.
   */
  private buildDefaultRagContext(endpoint: TariffSearchEndpoint, zone: TariffZone): string {
    if (endpoint === 'positions10') {
      return zone === 'EU'
        ? 'RAG pour la recherche des : POSITIONS10 (NC8 UE)\n\n'
        : 'RAG pour la recherche des : POSITIONS10 (P10 DZ)\n\n';
    }
    return 'RAG pour la recherche des : POSITIONS6\n\n';
  }

  /**
   * Télécharge les résultats en CSV.
   */
  downloadResultsAsCsv(batch: BatchInfo): void {
    if (!batch.results) return;

    const csvLines: string[] = [
      'ID,Terme de recherche,Statut,Code HS,Justification,Input Tokens,Output Tokens'
    ];

    batch.results.results.forEach(result => {
      // Récupérer le terme de recherche original depuis le mapping
      const searchTerm = batch.searchTermsMap?.get(result.customId) || '';

      if (result.resultType === 'succeeded' && result.content) {
        const codes = this.parseResultContent(result.content);
        if (codes.length > 0) {
          codes.forEach(code => {
            csvLines.push([
              result.customId,
              `"${searchTerm.replace(/"/g, '""')}"`,
              'Succès',
              `"${String(code?.code || '').replace(/"/g, '""')}"`,
              `"${String(code?.justification || '').replace(/"/g, '""')}"`,
              result.inputTokens || 0,
              result.outputTokens || 0
            ].join(','));
          });
        } else {
          csvLines.push([
            result.customId,
            `"${searchTerm.replace(/"/g, '""')}"`,
            'Aucun résultat',
            '',
            '',
            result.inputTokens || 0,
            result.outputTokens || 0
          ].join(','));
        }
      } else {
        csvLines.push([
          result.customId,
          `"${searchTerm.replace(/"/g, '""')}"`, // Terme de recherche aussi pour les erreurs
          'Erreur',
          '',
          `"${(result.errorMessage || '').replace(/"/g, '""')}"`, // Échapper les guillemets
          0,
          0
        ].join(','));
      }
    });

    const csvContent = csvLines.join('\n');
    // Ajouter le BOM UTF-8 pour que les accents s'affichent correctement dans Excel
    const blob = new Blob(['\uFEFF' + csvContent], { type: 'text/csv;charset=utf-8;' });
    const link = document.createElement('a');
    const url = URL.createObjectURL(blob);
    link.setAttribute('href', url);
    link.setAttribute('download', `batch-${batch.batchId}-results.csv`);
    link.style.visibility = 'hidden';
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
}
