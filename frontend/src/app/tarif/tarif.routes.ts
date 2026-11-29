import { inject } from '@angular/core';
import { CanActivateFn, Routes } from '@angular/router';
import { SearchComponent } from './search/search.component';
import { SearchListLotsComponent } from './search-list-lots/search-list-lots.component';
import { BatchSearchComponent } from './batch-search/batch-search.component';
import { DecodeComponent } from './decode/decode.component';
import { DecodeP10Component } from './decode-p10/decode-p10.component';
import { CompareSearchComponent } from './compare-search/compare-search.component';
import { DecodeListComponent } from './decode-list/decode-list.component';
import { SearchStateService, TariffSearchEndpoint, TariffZone } from './services/search-state.service';
import { authGuard } from '../core/guards/auth.guard';
import { collaboratorGuard } from '../core/guards/collaborator.guard';
import { planRequiredGuard } from '../core/guards/plan-required.guard';

/**
 * Applique le contexte porté par la route (zone, type de recherche, comparateur)
 * au SearchStateService avant l'activation du composant.
 * Les composants existants continuent ainsi de lire la zone / l'endpoint dans l'état partagé.
 */
export const searchContextGuard: CanActivateFn = (route) => {
  const state = inject(SearchStateService);
  const zone = route.data['zone'] as TariffZone | undefined;
  const endpoint = route.data['endpoint'] as TariffSearchEndpoint | undefined;
  if (zone) {
    state.setZone(zone);
  }
  if (endpoint) {
    state.listSearchEndpoint = endpoint;
    state.batchSearchEndpoint = endpoint;
  }
  state.compareMode = route.data['compare'] === true;
  return true;
};

const PLAN_GUARDS = [authGuard, collaboratorGuard, planRequiredGuard, searchContextGuard];

const zoneRef = (): 'dz' | 'ue' => (inject(SearchStateService).zone === 'EU' ? 'ue' : 'dz');

export const TARIF_ROUTES: Routes = [
  { path: '', redirectTo: 'code/dz/produit', pathMatch: 'full' },

  // ── Catégorie 1 : Recherche de code tarifaire (par désignation, avec IA) ──
  {
    path: 'code',
    children: [
      { path: '', redirectTo: 'dz/produit', pathMatch: 'full' },
      { path: 'hs6/produit', component: SearchComponent, canActivate: [searchContextGuard], data: { mode: 'position6', ref: 'hs6' } },
      { path: 'dz/produit', component: SearchComponent, canActivate: [searchContextGuard], data: { mode: 'position10', zone: 'DZ', ref: 'dz' } },
      { path: 'ue/produit', component: SearchComponent, canActivate: [searchContextGuard], data: { mode: 'position10', zone: 'EU', ref: 'ue' } },
      { path: 'comparateur/produit', component: CompareSearchComponent, canActivate: [searchContextGuard], data: { ref: 'comparateur' } },

      { path: 'hs6/liste', component: SearchListLotsComponent, canActivate: PLAN_GUARDS, data: { endpoint: 'positions6', ref: 'hs6' } },
      { path: 'dz/liste', component: SearchListLotsComponent, canActivate: PLAN_GUARDS, data: { endpoint: 'positions10', zone: 'DZ', ref: 'dz' } },
      { path: 'ue/liste', component: SearchListLotsComponent, canActivate: PLAN_GUARDS, data: { endpoint: 'positions10', zone: 'EU', ref: 'ue' } },

      { path: 'hs6/batch', component: BatchSearchComponent, canActivate: PLAN_GUARDS, data: { endpoint: 'positions6', ref: 'hs6' } },
      { path: 'dz/batch', component: BatchSearchComponent, canActivate: PLAN_GUARDS, data: { endpoint: 'positions10', zone: 'DZ', ref: 'dz' } },
      { path: 'ue/batch', component: BatchSearchComponent, canActivate: PLAN_GUARDS, data: { endpoint: 'positions10', zone: 'EU', ref: 'ue' } },

      // Comparateur en modes Liste / Batch : livré au lot 2
      { path: 'comparateur/:mode', redirectTo: 'comparateur/produit' },
      { path: ':ref', redirectTo: ':ref/produit' },
      { path: '**', redirectTo: 'dz/produit' }
    ]
  },

  // ── Catégorie 2 : Recherche de désignation - décodage (gratuit, sans IA) ──
  {
    path: 'decodage',
    children: [
      { path: '', redirectTo: 'dz/code', pathMatch: 'full' },
      { path: 'hs6/code', component: DecodeComponent, canActivate: [searchContextGuard], data: { ref: 'hs6' } },
      { path: 'dz/code', component: DecodeP10Component, canActivate: [searchContextGuard], data: { zone: 'DZ', ref: 'dz' } },
      { path: 'ue/code', component: DecodeP10Component, canActivate: [searchContextGuard], data: { zone: 'EU', ref: 'ue' } },
      { path: 'comparateur/code', component: DecodeP10Component, canActivate: [searchContextGuard], data: { compare: true, ref: 'comparateur' } },

      { path: 'hs6/liste', component: DecodeListComponent, canActivate: [authGuard, searchContextGuard], data: { ref: 'hs6' } },
      { path: 'dz/liste', component: DecodeListComponent, canActivate: [authGuard, searchContextGuard], data: { zone: 'DZ', ref: 'dz' } },
      { path: 'ue/liste', component: DecodeListComponent, canActivate: [authGuard, searchContextGuard], data: { zone: 'EU', ref: 'ue' } },
      { path: 'comparateur/liste', component: DecodeListComponent, canActivate: [authGuard, searchContextGuard], data: { ref: 'comparateur' } },

      { path: ':ref', redirectTo: ':ref/code' },
      { path: '**', redirectTo: 'dz/code' }
    ]
  },

  // ── Anciennes routes : redirections pour conserver les liens existants ──
  { path: 'search-position10', redirectTo: () => `/recherche/code/${zoneRef()}/produit` },
  { path: 'search', redirectTo: '/recherche/code/hs6/produit' },
  {
    path: 'searchListLots',
    redirectTo: () => (inject(SearchStateService).listSearchEndpoint === 'positions6'
      ? '/recherche/code/hs6/liste'
      : `/recherche/code/${zoneRef()}/liste`)
  },
  {
    path: 'batch-search',
    redirectTo: () => (inject(SearchStateService).batchSearchEndpoint === 'positions6'
      ? '/recherche/code/hs6/batch'
      : `/recherche/code/${zoneRef()}/batch`)
  },
  { path: 'decode', redirectTo: '/recherche/decodage/hs6/code' },
  {
    path: 'decode-p10',
    redirectTo: ({ queryParams }) => {
      const mode = queryParams['mode'];
      const compare = mode === 'compare' || (mode !== 'decode' && inject(SearchStateService).compareMode);
      return compare ? '/recherche/decodage/comparateur/code' : `/recherche/decodage/${zoneRef()}/code`;
    }
  },
  { path: '**', redirectTo: 'code/dz/produit' }
];
