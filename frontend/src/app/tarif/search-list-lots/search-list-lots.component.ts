import {Component, OnDestroy, OnInit, inject} from '@angular/core';
import {CommonModule} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {Article} from "../shared/model/articles";
import {SearchService} from "../services/search.service";
import {SearchStateService, TariffSearchEndpoint, TariffZone} from "../services/search-state.service";
import {environment} from "../../../environments/environment";
import {ListAnswerRow, buildListAnswerRow} from "../shared/list-answer";
import {ListAnswersPanelComponent} from "../shared/list-answers-panel.component";
import * as Papa from "papaparse";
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
} from "rxjs";
import {OAuthService} from 'angular-oauth2-oidc';

@Component({
  selector: 'app-search-list-lots',
  standalone: true,
    imports: [CommonModule, FormsModule, ListAnswersPanelComponent],
  templateUrl: './search-list-lots.component.html',
  styleUrl: './search-list-lots.component.css'
})
export class SearchListLotsComponent implements OnInit, OnDestroy {
    lesarticles: Article[] = [];
    /** Réponses standardisées (une ligne par article), identiques à la liste batch. */
    rows: ListAnswerRow[] = [];
    fileName: string = '';
    reponse: string = ''
    isLoading: boolean = false;
    error: string | null = null;
    isSearchComplete: boolean = false;

    completedCount: number = 0;
    totalCount: number = 0;

    // Paramètres configurables (valeurs initiales issues de l'environnement, modifiables avant lancement)
    batchSize: number = environment.listBatchSize ?? 5;
    delaySeconds: number = environment.listBatchDelaySeconds ?? 2;
    isWaitingBetweenBatches: boolean = false;

    public state = inject(SearchStateService);
    private searchService = inject(SearchService);
    private oauthService = inject(OAuthService);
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

    set searchEndpoint(val: TariffSearchEndpoint) {
        this.state.listSearchEndpoint = val;
    }

    setSearchEndpoint(endpoint: TariffSearchEndpoint): void {
        if (this.isLoading) {
            return;
        }
        this.searchEndpoint = endpoint;
    }

    get nationalCodeShortLabel(): string {
        return this.currentZone === 'EU' ? 'NC8 (UE)' : 'P10 (DZ)';
    }

    get nationalCodeDigitsLabel(): string {
        return this.currentZone === 'EU'
            ? '8 chiffres · Nomenclature Combinée UE'
            : '10 chiffres · Tarif douanier algérien';
    }

    get selectedModeSummary(): string {
        if (this.searchEndpoint === 'positions10') {
            return this.currentZone === 'EU'
                ? 'NC8 (UE) — 8 chiffres'
                : 'P10 (DZ) — 10 chiffres';
        }
        return 'HS-06 International — 6 chiffres';
    }

    get creditsPerArticle(): number {
        return this.searchEndpoint === 'positions10' ? 15 : 10;
    }

    get estimatedTotalCredits(): number {
        return this.totalCount * this.creditsPerArticle;
    }

    get executedCodeColumnHeader(): string {
        if (this.executedEndpoint === 'positions10') {
            return this.executedZone === 'EU' ? 'Code NC8 (UE)' : 'Code P10 (DZ)';
        }
        return 'Code HS-06';
    }

    get executedModeSummary(): string {
        if (this.executedEndpoint === 'positions10') {
            return this.executedZone === 'EU'
                ? 'NC8 (UE) · 8 chiffres'
                : 'P10 (DZ) · 10 chiffres';
        }
        return 'HS-06 International · 6 chiffres';
    }

    /** Nom de base des fichiers de réponses (nom du fichier importé, sans extension). */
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

        const fileName = file.name.toLowerCase();

        // Pour les fichiers .xls, .xlsx, .ods, on les envoie au backend pour conversion en TSV.
        if (fileName.endsWith('.xls') || fileName.endsWith('.xlsx') || fileName.endsWith('.ods')) {
            this.searchService.convertFile(file).subscribe({
                next: (tsvContent: string) => {
                    this.parseCsvData(tsvContent);
                },
                error: (err: { error: any; message: any; }) => {
                    this.error = `Erreur lors de la conversion du fichier : ${err.error || err.message}`;
                    this.isLoading = false;
                }
            });
            // Pour les fichiers .csv, .tsv et .txt, on les lit directement.
        } else if (fileName.endsWith('.csv') || fileName.endsWith('.tsv') || fileName.endsWith('.txt')) {
            const reader = new FileReader();
            reader.onload = () => {
                const fileContent = reader.result as string;
                this.parseCsvData(fileContent);
            };
            reader.onerror = () => {
                this.error = "Impossible de lire le fichier sélectionné.";
                this.isLoading = false;
            };
            reader.readAsText(file, 'UTF-8');
        } else {
            this.error = "Format de fichier non supporté. Veuillez sélectionner un fichier .txt, .csv, .tsv, .xls, .xlsx, ou .ods.";
            this.isLoading = false;
        }
    }

    private parseCsvData(csvContent: string): void {
        Papa.parse<any>(csvContent, {
            header: true,
            skipEmptyLines: true,
            delimiter: "\t",
            transformHeader: (header: string) => {
                const normalizedHeader = header.toLowerCase().trim();
                if (normalizedHeader === 'articles') return 'article';
                return normalizedHeader;
            },
            complete: (results: { errors: any[]; data: any[]; }) => {
                const hasArticleColumn = results.data.length > 0 && 'article' in results.data[0];
                if (hasArticleColumn) {
                    this.lesarticles = (results.data as Article[]).filter(a => a.article?.trim());
                    this.totalCount = this.lesarticles.length;
                    this.isLoading = false;
                } else {
                    // Format simplifié : une ligne = un article, pas d'en-tête requis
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
            this.error = "Le fichier est vide ou ne contient aucun article.";
            this.isLoading = false;
            return;
        }
        this.lesarticles = lines.map(line => ({ article: line, code: '', description: '' }));
        this.totalCount = this.lesarticles.length;
        this.isLoading = false;
    }

    /**
     * Lance la recherche par paquets avec taille et pause paramétrables.
     */
    search(): void {
      if (!this.oauthService.hasValidAccessToken()) {
        this.error = 'Vous devez être connecté pour effectuer une recherche.';
        console.log('Utilisateur non authentifié');
        return;
      }
      if (!this.lesarticles?.length) return;

      const effectiveBatchSize = Math.max(1, Math.min(15, Math.floor(Number(this.batchSize) || 5)));
      const rawDelay = Number(this.delaySeconds);
      const effectiveDelayMs = Number.isFinite(rawDelay) && rawDelay >= 0 ? rawDelay * 1000 : 2000;
      this.batchSize = effectiveBatchSize;
      this.delaySeconds = effectiveDelayMs / 1000;

      const endpointToRun: TariffSearchEndpoint = this.searchEndpoint;
      const zoneToRun: TariffZone = this.currentZone;
      this.executedEndpoint = endpointToRun;
      this.executedZone = zoneToRun;

      this.isLoading = true;
      this.isWaitingBetweenBatches = false;
      this.error = null;
      this.isSearchComplete = false;
      this.completedCount = 0;
      this.rows = new Array<ListAnswerRow>(this.lesarticles.length);
      const positions = new Map<Article, number>(this.lesarticles.map((a, i) => [a, i]));

      from(this.lesarticles).pipe(
          // 1. Crée des paquets de taille paramétrable (1 à 15 pour respecter le burst Traefik)
          bufferCount(effectiveBatchSize),

          // 2. Traite chaque paquet l'un après l'autre
          concatMap((batchOfArticles: Article[], index: number) => {
              console.log(`Traitement du paquet n°${index + 1} (${batchOfArticles.length} articles, mode=${endpointToRun}, zone=${zoneToRun})...`);

              const searchRequests$ = batchOfArticles.map(article => {
                  const position = positions.get(article) ?? 0;
                  return this.createArticleSearchObservable(article, position + 1, endpointToRun, zoneToRun).pipe(
                      tap((row: ListAnswerRow) => {
                          this.rows[position] = row;
                          this.completedCount++;
                      })
                  );
              });

              const hasMoreBatches = (index + 1) * effectiveBatchSize < this.totalCount;
              return forkJoin(searchRequests$).pipe(
                  switchMap(res => {
                      if (hasMoreBatches && effectiveDelayMs > 0) {
                          this.isWaitingBetweenBatches = true;
                          console.log(`Paquet n°${index + 1} traité. Pause de ${this.delaySeconds} seconde(s) avant le prochain...`);
                          return timer(effectiveDelayMs).pipe(
                              tap(() => { this.isWaitingBetweenBatches = false; }),
                              map(() => res)
                          );
                      }
                      return of(res);
                  })
              );
          }),

          // 3. Se déclenche quand TOUT est terminé
          finalize(() => {
              this.isWaitingBetweenBatches = false;
              this.isLoading = false;
              this.isSearchComplete = true;
              this.rows = this.rows.filter(r => !!r);
              console.log("Traitement de tous les paquets terminé.", this.rows);
          })
      ).subscribe({
          next: () => {},
          error: (err: any) => {
              this.error = err?.message || 'Une erreur majeure est survenue pendant le traitement des paquets.';
              console.error(err);
          }
      });
    }

    /**
     * Recherche d'un article avec la réponse standardisée du serveur (`format=liste`) :
     * code retenu, ou code SH6 / position 4 « à préciser » (même règle que la liste batch).
     */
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
  toggleMoreFormatDonnees() {
    this.showMore = !this.showMore;
  }
  toggleAfficheDonnees() {
    this.showMoreDonnees = !this.showMoreDonnees;
  }
  toggleMoreFormatResultat() {
    this.showMore2 = !this.showMore2;
  }
  toggleAfficheResultat() {
    this.showMoreResultat = !this.showMoreResultat;
  }
}


