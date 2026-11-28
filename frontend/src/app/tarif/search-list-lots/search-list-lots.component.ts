import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Article } from '../shared/model/articles';
import { SearchService } from '../services/search.service';
import { SearchStateService, TariffSearchEndpoint, TariffZone } from '../services/search-state.service';
import { AuthService } from '../../core/services/auth.service';
import { ListAnswerRow, buildListAnswerRow } from '../shared/list-answer';
import { ListAnswersPanelComponent } from '../shared/list-answers-panel.component';
import * as Papa from 'papaparse';
import {
  Subscription,
  bufferCount,
  catchError,
  concatMap,
  finalize,
  forkJoin,
  from,
  map,
  Observable,
  of,
  switchMap,
  tap,
  timer
} from 'rxjs';

@Component({
  selector: 'app-search-list-lots',
  standalone: true,
  imports: [CommonModule, ListAnswersPanelComponent],
  templateUrl: './search-list-lots.component.html',
  styleUrl: './search-list-lots.component.css'
})
export class SearchListLotsComponent implements OnInit, OnDestroy {
  lesarticles: Article[] = [];
  /** Réponses standardisées (une ligne par article), identiques à la liste batch. */
  rows: ListAnswerRow[] = [];
  fileName: string = '';
  reponse: string = '';
  isLoading: boolean = false;
  error: string | null = null;
  isSearchComplete: boolean = false;

  completedCount: number = 0;
  totalCount: number = 0;

  private readonly BATCH_SIZE = 5;
  private readonly DELAY_BETWEEN_BATCHES_MS = 2000;

  public state = inject(SearchStateService);
  private searchService = inject(SearchService);
  private authService = inject(AuthService);
  private zoneSub?: Subscription;

  currentZone: TariffZone = this.state.zone;
  executedEndpoint: TariffSearchEndpoint = this.state.listSearchEndpoint;
  executedZone: TariffZone = this.state.zone;

  ngOnInit(): void {
    this.zoneSub = this.state.selectedZone$.subscribe(zone => {
      this.currentZone = zone;
    });
  }

  ngOnDestroy(): void {
    this.zoneSub?.unsubscribe();
  }

  get searchEndpoint(): TariffSearchEndpoint {
    return this.state.listSearchEndpoint;
  }

  setSearchEndpoint(endpoint: TariffSearchEndpoint): void {
    if (this.isLoading) {
      return;
    }
    this.state.listSearchEndpoint = endpoint;
  }

  get executedModeSummary(): string {
    if (this.executedEndpoint === 'positions10') {
      return this.executedZone === 'EU' ? 'NC8 (UE) · 8 chiffres' : 'P10 (DZ) · 10 chiffres';
    }
    return 'HS-06 International · 6 chiffres';
  }

  get baseFileName(): string {
    return this.fileName.substring(0, this.fileName.lastIndexOf('.')) || this.fileName || 'liste';
  }

  reset(): void {
    this.lesarticles = [];
    this.rows = [];
    this.fileName = '';
    this.isSearchComplete = false;
    this.completedCount = 0;
    this.totalCount = 0;
    this.error = null;
  }

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    if (!input.files?.length) return;

    const file = input.files[0];
    this.fileName = file.name;
    this.isLoading = true;
    this.lesarticles = [];
    this.rows = [];
    this.error = null;
    this.isSearchComplete = false;
    this.completedCount = 0;
    this.totalCount = 0;

    const lower = file.name.toLowerCase();
    if (lower.endsWith('.xls') || lower.endsWith('.xlsx') || lower.endsWith('.ods')) {
      this.searchService.convertFile(file).subscribe({
        next: (tsvContent: string) => this.parseCsvData(tsvContent),
        error: (err: { error: any; message: any }) => {
          this.error = `Erreur lors de la conversion du fichier : ${err.error || err.message}`;
          this.isLoading = false;
        }
      });
    } else if (lower.endsWith('.csv') || lower.endsWith('.tsv') || lower.endsWith('.txt')) {
      const reader = new FileReader();
      reader.onload = () => this.parseCsvData(reader.result as string);
      reader.onerror = () => {
        this.error = 'Impossible de lire le fichier sélectionné.';
        this.isLoading = false;
      };
      reader.readAsText(file, 'UTF-8');
    } else {
      this.error = 'Format de fichier non supporté. Veuillez sélectionner un fichier .txt, .csv, .tsv, .xls, .xlsx, ou .ods.';
      this.isLoading = false;
    }
  }

  private parseCsvData(csvContent: string): void {
    Papa.parse<any>(csvContent, {
      header: true,
      skipEmptyLines: true,
      delimiter: '\t',
      transformHeader: (header: string) => {
        const normalizedHeader = header.toLowerCase().trim();
        return normalizedHeader === 'articles' ? 'article' : normalizedHeader;
      },
      complete: (results: { errors: any[]; data: any[] }) => {
        const hasArticleColumn = results.data.length > 0 && 'article' in results.data[0];
        if (hasArticleColumn) {
          this.lesarticles = (results.data as Article[]).filter(a => a.article?.trim());
          this.totalCount = this.lesarticles.length;
          this.isLoading = false;
        } else {
          this.parsePlainText(csvContent);
        }
      },
      error: (err: any) => {
        this.error = `Erreur de lecture : ${err.message}`;
        this.isLoading = false;
      }
    });
  }

  private parsePlainText(content: string): void {
    const lines = content.split(/\r?\n/).map(l => l.trim()).filter(l => l.length > 0);
    if (lines.length === 0) {
      this.error = 'Le fichier est vide ou ne contient aucun article.';
      this.isLoading = false;
      return;
    }
    this.lesarticles = lines.map(line => ({ article: line, code: '', description: '' }));
    this.totalCount = this.lesarticles.length;
    this.isLoading = false;
  }

  search(): void {
    if (!this.authService.isTokenValid()) {
      this.error = 'Vous devez être connecté pour effectuer une recherche.';
      return;
    }
    if (!this.lesarticles?.length) return;

    const endpointToRun: TariffSearchEndpoint = this.searchEndpoint;
    const zoneToRun: TariffZone = this.currentZone;
    this.executedEndpoint = endpointToRun;
    this.executedZone = zoneToRun;

    this.isLoading = true;
    this.error = null;
    this.isSearchComplete = false;
    this.completedCount = 0;
    this.rows = new Array<ListAnswerRow>(this.lesarticles.length);
    const positions = new Map<Article, number>(this.lesarticles.map((a, i) => [a, i]));

    from(this.lesarticles).pipe(
      bufferCount(this.BATCH_SIZE),
      concatMap((batchOfArticles: Article[], index: number) => {
        const searchRequests$ = batchOfArticles.map(article => {
          const pos = positions.get(article) ?? 0;
          return this.createArticleSearchObservable(article, pos + 1, endpointToRun, zoneToRun).pipe(
            tap((row: ListAnswerRow) => {
              this.rows[pos] = row;
              this.completedCount++;
            })
          );
        });
        const hasMore = (index + 1) * this.BATCH_SIZE < this.totalCount;
        return forkJoin(searchRequests$).pipe(
          switchMap(res => hasMore ? timer(this.DELAY_BETWEEN_BATCHES_MS).pipe(map(() => res)) : of(res))
        );
      }),
      finalize(() => {
        this.isLoading = false;
        this.isSearchComplete = true;
        this.rows = this.rows.filter(r => !!r);
      })
    ).subscribe({
      next: () => {},
      error: (err: any) => {
        this.error = err?.message || 'Une erreur majeure est survenue pendant le traitement des paquets.';
        console.error(err);
      }
    });
  }

  private createArticleSearchObservable(
    article: Article,
    index: number,
    endpoint: TariffSearchEndpoint,
    zone: TariffZone
  ): Observable<ListAnswerRow> {
    return this.searchService.searchCodes(article.article, endpoint, zone, true).pipe(
      map((results: any[]) => buildListAnswerRow(index, article.article, results, endpoint, zone)),
      catchError((err: any) => {
        console.error(err);
        return of(buildListAnswerRow(index, article.article, null, endpoint, zone,
          err?.message || 'Erreur lors de la recherche de cet article.'));
      })
    );
  }

  // En savoir plus ...
  showMore: boolean = false;
  showMoreDonnees: boolean = false;
  showMore2: boolean = false;
  showMoreResultat: boolean = false;
  toggleMoreFormatDonnees() { this.showMore = !this.showMore; }
  toggleAfficheDonnees() { this.showMoreDonnees = !this.showMoreDonnees; }
  toggleMoreFormatResultat() { this.showMore2 = !this.showMore2; }
  toggleAfficheResultat() { this.showMoreResultat = !this.showMoreResultat; }
}
