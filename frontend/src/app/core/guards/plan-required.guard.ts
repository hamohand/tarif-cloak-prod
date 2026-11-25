import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { OrganizationAccountService } from '../services/organization-account.service';
import { AuthService } from '../services/auth.service';
import { EditionService } from '../services/edition.service';
import { environment } from '../../../environments/environment';
import { catchError, combineLatest, map, of, switchMap, take } from 'rxjs';

/**
 * Guard qui bloque la navigation si l'organisation ne peut plus faire de requêtes.
 * - Edition locale ou BETA_MODE=true → redirige vers /access-expired
 * - BETA_MODE=false (SaaS) → redirige vers /choose-plan
 *
 * Ne s'applique qu'aux comptes ORGANIZATION et COLLABORATOR.
 * Exclure ce guard sur : /choose-plan, /access-expired, /auth/**, /admin/**
 */
export const planRequiredGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const editionService = inject(EditionService);
  const orgAccountService = inject(OrganizationAccountService);
  const router = inject(Router);

  if (!authService.isTokenValid()) {
    return of(true); // authGuard gère la redirection vers login
  }

  // Compte sans organisation (rôle DESACTIVE) : page dédiée
  if (authService.hasRole('DESACTIVE') && !authService.hasRole('ADMIN')) {
    return of(router.createUrlTree(['/compte-desactive']));
  }

  return combineLatest([
    authService.isOrganizationAccount().pipe(take(1)),
    authService.isCollaboratorAccount().pipe(take(1))
  ]).pipe(
    switchMap(([isOrg, isCollab]) => {
      if (!isOrg && !isCollab) return of(true);

      return orgAccountService.getOrganizationStatus().pipe(
        map(status => {
          if (status.canMakeRequests) return true;

          const redirectTo = (editionService.isLocalMode() || environment.betaMode)
            ? '/access-expired'
            : '/choose-plan';
          router.navigate([redirectTo]);
          return false;
        }),
        catchError(() => of(true)) // En cas d'erreur réseau, laisser passer
      );
    })
  );
};
