import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { OAuthService } from 'angular-oauth2-oidc';
import { catchError, switchMap } from 'rxjs/operators';
import { throwError, from } from 'rxjs';
import { AuthService } from '../services/auth.service';
import { EditionService } from '../services/edition.service';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const oauthService = inject(OAuthService);
  const authService = inject(AuthService);
  const editionService = inject(EditionService);
  const isLocalAuth = editionService.isLocalAuth();
  const isLocalLoginReq = req.url.includes('/auth/local/login');
  const token = authService.getAccessToken();

  if (token && !req.url.includes('/realms/') && !isLocalLoginReq) {
    if (!authService.isTokenValid()) {
      if (isLocalAuth) {
        authService.logout();
        return throwError(() => new Error('Session locale expirée'));
      }

      console.warn('Token invalide détecté, tentative de rafraîchissement...');

      return from(oauthService.silentRefresh()).pipe(
        switchMap(() => {
          const newToken = oauthService.getAccessToken();
          if (!newToken || !oauthService.hasValidAccessToken()) {
            console.warn('Impossible de rafraîchir le token. Déconnexion automatique.');
            authService.logout();
            return throwError(() => new Error('Token expiré et impossible de rafraîchir'));
          }

          const cloned = req.clone({
            setHeaders: {
              Authorization: `Bearer ${newToken}`
            }
          });
          return next(cloned);
        }),
        catchError((error: any) => {
          console.warn('Erreur lors du rafraîchissement du token. Déconnexion automatique.', error);
          authService.logout();
          return throwError(() => error);
        })
      );
    }

    const cloned = req.clone({
      setHeaders: {
        Authorization: `Bearer ${token}`
      }
    });
    return next(cloned).pipe(
      catchError((error: HttpErrorResponse) => {
        if (error.status === 401 && !isLocalLoginReq) {
          console.warn('Token expiré ou invalide (401). Déconnexion automatique.');
          authService.logout();
        }
        return throwError(() => error);
      })
    );
  }

  return next(req).pipe(
    catchError((error: HttpErrorResponse) => {
      if (error.status === 401 && token && !isLocalLoginReq) {
        console.warn('Token expiré ou invalide (401). Déconnexion automatique.');
        authService.logout();
      }
      return throwError(() => error);
    })
  );
};
