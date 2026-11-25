import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { OAuthService } from 'angular-oauth2-oidc';
import { authConfig } from '../config/auth.config';
import { BehaviorSubject, Observable, interval, Subscription, tap } from 'rxjs';
import { AccountContextService } from './account-context.service';
import { EditionService } from './edition.service';
import { Router } from '@angular/router';
import { environment } from '../../../environments/environment';

export interface LocalUserSummary {
  id: string;
  username: string;
  email: string;
  firstName?: string;
  lastName?: string;
  roles: string[];
  mustChangePassword: boolean;
  enabled: boolean;
}

export interface LocalLoginResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  mustChangePassword: boolean;
  user: LocalUserSummary;
}

@Injectable({
  providedIn: 'root'
})
export class AuthService {
  private readonly LOCAL_TOKEN_KEY = 'tci_local_token';
  private editionService = inject(EditionService);
  private http = inject(HttpClient);
  private isAuthenticatedSubject = new BehaviorSubject<boolean>(false);
  private configured = false;
  private tokenCheckInterval?: Subscription;
  private visibilityListenerAttached = false;

  constructor(
    private oauthService: OAuthService,
    private router: Router,
    private accountContextService: AccountContextService
  ) {
    setTimeout(() => {
      this.configure();
    }, 0);
  }

  private configure() {
    if (this.configured) {
      return;
    }
    
    this.configured = true;

    if (this.editionService.isLocalAuth()) {
      const localToken = this.getLocalToken();
      if (localToken && this.isTokenValid()) {
        this.isAuthenticatedSubject.next(true);
        this.startTokenCheck();
        this.updateAccountContext(localToken);
      } else {
        this.clearLocalToken();
        this.isAuthenticatedSubject.next(false);
        this.accountContextService.clear();
      }
      return;
    }
    
    // Forcer requireHttps à false dans la configuration pour éviter les erreurs HTTPS
    const config = {
      ...authConfig,
      requireHttps: false,
      strictDiscoveryDocumentValidation: false,
      skipIssuerCheck: true,
      skipSubjectCheck: true
    };
    
    this.oauthService.configure(config);
    
    // Vérifier si on revient d'un callback OAuth (code dans l'URL)
    const urlParams = new URLSearchParams(window.location.search);
    const hashParams = new URLSearchParams(window.location.hash.substring(1));
    const hasCode = urlParams.has('code') || hashParams.has('code');
    const hasState = urlParams.has('state') || hashParams.has('state');
    const hasError = urlParams.has('error') || hashParams.has('error');
    
    if (hasError) {
      const error = urlParams.get('error') || hashParams.get('error');
      const errorDescription = urlParams.get('error_description') || hashParams.get('error_description');
      
      // Gérer les erreurs spécifiques de manière appropriée
      if (error === 'invalid_user_credentials') {
        // Identifiants invalides - c'est une erreur utilisateur normale, pas une erreur système
        console.warn('Identifiants invalides lors de la connexion');
      } else if (error === 'session_expired') {
        // Session expirée - c'est normal, pas une erreur critique
        console.debug('Session expirée détectée lors du callback OAuth');
      } else {
        // Autres erreurs OAuth
        console.error('Erreur OAuth:', error, errorDescription);
      }
      
      // Nettoyer l'URL des paramètres d'erreur
      window.history.replaceState({}, document.title, window.location.pathname);
      this.isAuthenticatedSubject.next(false);
      return;
    }
    
    // Vérifier d'abord s'il y a des tokens en cache qui pourraient être invalides
    // Cela évite de garder des sessions expirées en mémoire
    this.validateExistingTokens();
    
    // Utiliser loadDiscoveryDocumentAndTryLogin qui gère automatiquement le callback
    // Cette méthode charge le document ET traite le callback si présent
    this.oauthService.loadDiscoveryDocumentAndTryLogin()
      .then(() => {
        const isAuthenticated = this.oauthService.hasValidAccessToken();
        const initialToken = this.oauthService.getAccessToken();

        // Vérifier à nouveau la validité après le chargement du document
        // pour détecter les sessions Keycloak expirées
        if (initialToken && !this.isTokenValid()) {
          console.warn('Token présent mais invalide détecté au démarrage. Nettoyage automatique.');
          this.cleanupTokens();
          this.isAuthenticatedSubject.next(false);
          return;
        }

        if (isAuthenticated && initialToken) {
          // Nettoyer l'URL des paramètres OAuth
          if (hasCode || hasState) {
            window.history.replaceState({}, document.title, window.location.pathname);
          }
          
          // Activer le rafraîchissement silencieux (refresh_token flow) pour éviter les déconnexions
          this.oauthService.setupAutomaticSilentRefresh();
          
          // Démarrer la vérification périodique de l'expiration du token
          this.startTokenCheck();
          this.updateAccountContext(initialToken);
        }
        
        this.isAuthenticatedSubject.next(isAuthenticated);
        if (isAuthenticated) {
          this.updateAccountContext(initialToken);
        }
      })
      .catch((error) => {
        // Si c'est une erreur NG0200 (injecteur non prêt), réessayer après un court délai
        if (error.message && error.message.includes('NG0200')) {
          setTimeout(() => {
            this.configured = false;
            this.configure();
          }, 100);
          return;
        }
        
        // Si le chargement du document de découverte échoue, vérifier le type d'erreur
        if (error?.message) {
          // Si c'est une erreur HTTPS, essayer de contourner en reconfigurant
          if (error.message.includes('HTTPS') || error.message.includes('TLS') || error.message.includes('requireHttps')) {
            console.warn('Erreur HTTPS détectée. La configuration requireHttps: false devrait résoudre ce problème.');
            console.warn('Vérifiez que l\'URL de l\'issuer Keycloak est correcte:', authConfig.issuer);
            // Ne pas nettoyer les tokens, juste marquer comme non authentifié
            this.isAuthenticatedSubject.next(false);
          } else if (error.message.includes('discovery') || error.message.includes('Failed to load')) {
            console.error('Erreur critique : Impossible de charger le document de découverte Keycloak:', error);
            this.cleanupTokens();
            this.isAuthenticatedSubject.next(false);
          } else {
            // Si c'est juste la tentative de connexion automatique qui échoue, ce n'est pas grave
            // (pas de log nécessaire, c'est normal si pas de session active)
            this.isAuthenticatedSubject.next(false);
          }
        } else {
          // Si pas de message d'erreur, c'est peut-être juste une absence de session
          this.isAuthenticatedSubject.next(false);
        }
      });

    // Rafraîchir le statut d'authentification
    this.oauthService.events.subscribe((event: any) => {
      // Si une erreur de token est détectée, nettoyer automatiquement
      if (event.type === 'token_error' || event.type === 'token_refresh_error') {
        console.warn('Erreur de token détectée, nettoyage automatique');
        this.stopTokenCheck();
        this.cleanupTokens();
        this.isAuthenticatedSubject.next(false);
        this.accountContextService.clear();
        // Utiliser setTimeout pour éviter d'interrompre la navigation en cours
        setTimeout(() => {
          this.router.navigate(['/']);
        }, 0);
        return;
      } 
      // Mettre à jour le statut d'authentification pour les événements importants
      else if (event.type === 'token_received' || event.type === 'token_refreshed') {
        // Afficher le token quand il est reçu
        const eventToken = this.oauthService.getAccessToken();
        if (eventToken) {
          console.log('=== TOKEN REÇU ===');
          console.log('Token complet:', eventToken);
          console.log('Token (premiers 50 caractères):', eventToken.substring(0, 50) + '...');
          
          // Décoder et afficher les informations du token
          try {
            const payload = JSON.parse(atob(eventToken.split('.')[1]));
            console.log('Informations du token:', payload);
            console.log('Rôles:', payload.realm_access?.roles || payload.resource_access?.['frontend-client']?.roles || 'Aucun rôle trouvé');
            console.log('Utilisateur:', payload.preferred_username || payload.email || payload.sub);
            console.log('Expiration:', new Date(payload.exp * 1000).toLocaleString());
          } catch (e) {
            console.warn('Impossible de décoder le token:', e);
          }
          console.log('==================');
        }
        this.startTokenCheck();
        this.isAuthenticatedSubject.next(this.oauthService.hasValidAccessToken());
        const refreshedToken = this.oauthService.getAccessToken();
        if (refreshedToken) {
          this.updateAccountContext(refreshedToken);
        }
      }
      else if (event.type === 'discovery_document_loaded' || 
               event.type === 'session_changed' || event.type === 'session_unchanged') {
        const isValid = this.oauthService.hasValidAccessToken();
        this.isAuthenticatedSubject.next(isValid);
        if (isValid) {
          this.oauthService.setupAutomaticSilentRefresh();
          this.startTokenCheck();
          const sessionToken = this.oauthService.getAccessToken();
          if (sessionToken) {
            this.updateAccountContext(sessionToken);
          }
        } else {
          this.accountContextService.clear();
          this.stopTokenCheck();
        }
      }
      else if (event.type === 'logout') {
        this.stopTokenCheck();
        this.isAuthenticatedSubject.next(false);
        this.accountContextService.clear();
      }
      // Mettre à jour le statut d'authentification pour tous les autres événements
      else {
        const isValid = this.oauthService.hasValidAccessToken();
        this.isAuthenticatedSubject.next(isValid);
        if (isValid) {
          const currentToken = this.oauthService.getAccessToken();
          if (currentToken) {
            this.updateAccountContext(currentToken);
          }
        } else {
          this.accountContextService.clear();
          this.stopTokenCheck();
        }
      }
    });
  }

  /**
   * Valide les tokens existants dans le stockage local
   * Nettoie automatiquement les tokens invalides ou expirés
   */
  private validateExistingTokens(): void {
    try {
      const token = this.oauthService.getAccessToken();
      if (token) {
        // Vérifier si le token est valide avant de continuer
        if (!this.isTokenValid()) {
          console.debug('Token invalide détecté au démarrage. Nettoyage automatique.');
          this.cleanupTokens();
          this.isAuthenticatedSubject.next(false);
        }
      }
    } catch (error) {
      // En cas d'erreur, nettoyer les tokens pour être sûr
      console.debug('Erreur lors de la validation des tokens. Nettoyage préventif.', error);
      this.cleanupTokens();
      this.isAuthenticatedSubject.next(false);
    }
  }

  /**
   * Démarre la vérification périodique de l'expiration du token
   */
  private startTokenCheck(): void {
    // Arrêter la vérification précédente si elle existe
    this.stopTokenCheck();
    
    // Vérifier l'expiration du token toutes les 30 secondes
    this.tokenCheckInterval = interval(30000).subscribe(() => {
      this.checkTokenExpiration();
    });
    
    // Vérifier immédiatement
    this.checkTokenExpiration();
    
    if (!this.visibilityListenerAttached) {
      this.visibilityListenerAttached = true;
      // Écouter les événements de visibilité de la page pour vérifier la session
      // quand l'utilisateur revient sur l'application après une période d'inactivité
      document.addEventListener('visibilitychange', () => {
        if (!document.hidden) {
          // L'utilisateur revient sur la page, vérifier la session
          setTimeout(() => {
            this.checkTokenExpiration();
          }, 1000);
        }
      });
      
      // Écouter aussi l'événement focus de la fenêtre
      window.addEventListener('focus', () => {
        setTimeout(() => {
          this.checkTokenExpiration();
        }, 1000);
      });
    }
  }

  /**
   * Arrête la vérification périodique de l'expiration du token
   */
  private stopTokenCheck(): void {
    if (this.tokenCheckInterval) {
      this.tokenCheckInterval.unsubscribe();
      this.tokenCheckInterval = undefined;
    }
  }

  /**
   * Vérifie si le token est expiré et déconnecte l'utilisateur si nécessaire
   * Cette méthode ne doit pas être appelée pendant la navigation (dans isAuthenticated())
   * car elle peut déclencher une redirection qui interrompt la navigation en cours.
   */
  private checkTokenExpiration(): void {
    const token = this.getAccessToken();
    const expiredRedirect = this.editionService.isLocalAuth() ? '/auth/login' : '/';
    
    // Si pas de token, l'utilisateur n'est pas authentifié
    if (!token) {
      const currentValue = this.isAuthenticatedSubject.value;
      if (currentValue) {
        // Seulement mettre à jour le statut si nécessaire, sans redirection
        this.stopTokenCheck();
        this.isAuthenticatedSubject.next(false);
      }
      return;
    }
    
    // Vérifier l'expiration du token en décodant le payload
    try {
      const payload = this.decodeJwtPayload(token);
      if (!payload || !payload.exp) {
        throw new Error('Payload JWT invalide');
      }
      const expirationTime = payload.exp * 1000; // Convertir en millisecondes
      const currentTime = Date.now();
      
      // Si le token est expiré (avec une marge de 5 secondes pour éviter les problèmes de timing)
      if (currentTime >= (expirationTime - 5000)) {
        console.warn('Token expiré ou sur le point d\'expirer. Déconnexion automatique.');
        this.stopTokenCheck();
        this.cleanupTokens();
        this.isAuthenticatedSubject.next(false);
        this.accountContextService.setContext({ accountType: null, organizationEmail: null });
        // Utiliser setTimeout pour éviter d'interrompre la navigation en cours
        setTimeout(() => {
          this.router.navigate([expiredRedirect]);
        }, 0);
        return;
      }
      
      if (this.editionService.isLocalAuth()) {
        if (!this.isAuthenticatedSubject.value) {
          this.isAuthenticatedSubject.next(true);
        }
        return;
      }

      // Si le token est valide selon l'expiration, vérifier aussi avec OAuthService
      if (currentTime < expirationTime) {
        const isValid = this.oauthService.hasValidAccessToken();
        if (!isValid) {
          // Le token n'est pas valide selon OAuthService mais n'est pas expiré selon l'exp
          // Cela peut arriver si la session Keycloak a expiré côté serveur
          console.warn('Token présent mais session Keycloak invalide. Déconnexion automatique.');
          this.stopTokenCheck();
          this.cleanupTokens();
          this.isAuthenticatedSubject.next(false);
          this.accountContextService.setContext({ accountType: null, organizationEmail: null });
          // Utiliser setTimeout pour éviter d'interrompre la navigation en cours
          setTimeout(() => {
            this.router.navigate([expiredRedirect]);
          }, 0);
        } else {
          // Token valide, s'assurer que le statut est correct
          const currentValue = this.isAuthenticatedSubject.value;
          if (!currentValue) {
            this.isAuthenticatedSubject.next(true);
          }
        }
      } else {
        // Token expiré selon l'exp, nettoyer même si OAuthService ne l'a pas encore détecté
        console.warn('Token expiré détecté. Déconnexion automatique.');
        this.stopTokenCheck();
        this.cleanupTokens();
        this.isAuthenticatedSubject.next(false);
        this.accountContextService.setContext({ accountType: null, organizationEmail: null });
        setTimeout(() => {
          this.router.navigate([expiredRedirect]);
        }, 0);
      }
    } catch (e) {
      // Si on ne peut pas décoder le token, il est invalide
      console.warn('Token invalide détecté (impossible de décoder). Déconnexion automatique.');
      this.stopTokenCheck();
      this.cleanupTokens();
      this.isAuthenticatedSubject.next(false);
      this.accountContextService.setContext({ accountType: null, organizationEmail: null });
      // Utiliser setTimeout pour éviter d'interrompre la navigation en cours
      setTimeout(() => {
        this.router.navigate([expiredRedirect]);
      }, 0);
    }
  }

  private cleanupTokens() {
    // Arrêter la vérification périodique
    this.stopTokenCheck();
    this.clearLocalToken();
    
    // Nettoyer les tokens localement de manière exhaustive
    // Nettoyer localStorage
    const oauthKeys = Object.keys(localStorage).filter(key => 
      key.startsWith('oauth') || 
      key.startsWith('angular-oauth2-oidc') ||
      key.includes('keycloak') ||
      key.includes('access_token') ||
      key.includes('id_token') ||
      key.includes('refresh_token')
    );
    oauthKeys.forEach(key => {
      try {
        localStorage.removeItem(key);
      } catch (e) {
        console.debug('Erreur lors du nettoyage de localStorage:', e);
      }
    });
    
    // Nettoyer sessionStorage
    const oauthSessionKeys = Object.keys(sessionStorage).filter(key => 
      key.startsWith('oauth') || 
      key.startsWith('angular-oauth2-oidc') ||
      key.includes('keycloak') ||
      key.includes('access_token') ||
      key.includes('id_token') ||
      key.includes('refresh_token')
    );
    oauthSessionKeys.forEach(key => {
      try {
        sessionStorage.removeItem(key);
      } catch (e) {
        console.debug('Erreur lors du nettoyage de sessionStorage:', e);
      }
    });
    
    // Vérifier si le token est encore valide avant de tenter le logout Keycloak
    // Cela évite les erreurs "session_expired" dans les logs Keycloak
    try {
      const idToken = this.oauthService.getIdToken();
      const accessToken = this.oauthService.getAccessToken();
      
      // Ne tenter le logout Keycloak que si on a un token valide ET que la session n'est pas expirée
      if (idToken && accessToken && this.oauthService.hasValidAccessToken() && this.isTokenValid()) {
        // Tenter le logout Keycloak avec un timeout pour éviter de bloquer
        const logoutPromise = Promise.resolve(this.oauthService.logOut(false));
        Promise.race([
          logoutPromise,
          new Promise((_, reject) => setTimeout(() => reject(new Error('Timeout')), 2000))
        ]).catch((error) => {
          // Ignorer les erreurs de timeout ou autres erreurs de logout
          console.debug('Logout Keycloak ignoré (timeout ou session expirée):', error);
        });
      } else {
        // Pas de token valide, session probablement déjà expirée
        // Ne pas appeler Keycloak pour éviter les erreurs dans les logs
        console.debug('Session déjà expirée, nettoyage local uniquement');
      }
    } catch (error) {
      // Ignorer les erreurs de logout (session probablement expirée)
      console.debug('Erreur lors du logout Keycloak (ignorée):', error);
    }
    
  }

  public login(): void {
    if (this.editionService.isLocalAuth()) {
      this.router.navigate(['/auth/login']);
      return;
    }
    try {
      this.oauthService.initLoginFlow();
    } catch (error) {
      console.error('Erreur lors de l\'initiation du flux de connexion:', error);
      throw error;
    }
  }

  public loginLocal(identifier: string, password: string): Observable<LocalLoginResponse> {
    return this.http.post<LocalLoginResponse>(`${environment.apiUrl}/auth/local/login`, {
      identifier: identifier.trim(),
      password
    }).pipe(
      tap((res) => {
        if (res?.accessToken) {
          this.applyLocalSession(res.accessToken);
        }
      })
    );
  }

  public changeLocalPassword(currentPassword: string, newPassword: string): Observable<LocalLoginResponse> {
    return this.http.post<LocalLoginResponse>(`${environment.apiUrl}/user/local/change-password`, {
      currentPassword,
      newPassword
    }).pipe(
      tap((res) => {
        if (res?.accessToken) {
          this.applyLocalSession(res.accessToken);
        }
      })
    );
  }

  public logout(): void {
    if (this.editionService.isLocalAuth()) {
      this.stopTokenCheck();
      this.clearLocalToken();
      this.isAuthenticatedSubject.next(false);
      this.accountContextService.clear();
      this.router.navigate(['/auth/login']);
      return;
    }

    this.stopTokenCheck();
    
    // Nettoyer l'état local immédiatement
    this.isAuthenticatedSubject.next(false);
    this.accountContextService.clear();
    
    // Nettoyer les clés OAuth du localStorage et sessionStorage
    const oauthKeys = Object.keys(localStorage).filter(key => 
      key.startsWith('oauth') || key.startsWith('angular-oauth2-oidc')
    );
    oauthKeys.forEach(key => localStorage.removeItem(key));
    
    const oauthSessionKeys = Object.keys(sessionStorage).filter(key => 
      key.startsWith('oauth') || key.startsWith('angular-oauth2-oidc')
    );
    oauthSessionKeys.forEach(key => sessionStorage.removeItem(key));
    
    // Essayer de déconnecter de Keycloak si un token est disponible et valide
    // Utiliser un iframe pour faire le logout en arrière-plan sans redirection
    // Cela évite les erreurs de validation Keycloak avec post_logout_redirect_uri
    try {
      const idToken = this.oauthService.getIdToken();
      const accessToken = this.oauthService.getAccessToken();
      
      // Ne tenter le logout Keycloak que si on a un token valide
      // Cela évite les erreurs "session_expired" dans les logs Keycloak
      if (idToken && accessToken && this.oauthService.hasValidAccessToken()) {
        // Construire l'URL de logout avec id_token_hint uniquement (sans post_logout_redirect_uri)
        const issuer = authConfig.issuer;
        const idTokenHint = encodeURIComponent(idToken);
        const logoutUrl = `${issuer}/protocol/openid-connect/logout?id_token_hint=${idTokenHint}`;
        
        // Utiliser un iframe invisible pour faire le logout en arrière-plan
        // Cela évite les problèmes de validation Keycloak
        const iframe = document.createElement('iframe');
        iframe.style.display = 'none';
        iframe.style.width = '0';
        iframe.style.height = '0';
        iframe.src = logoutUrl;
        document.body.appendChild(iframe);
        
        // Supprimer l'iframe après un court délai
        setTimeout(() => {
          try {
            document.body.removeChild(iframe);
          } catch (e) {
            // Ignorer si l'iframe a déjà été supprimé
          }
        }, 1000);
      } else {
        // Pas de token valide, session probablement déjà expirée
        // Ne pas appeler Keycloak pour éviter les erreurs dans les logs
        console.debug('Session déjà expirée, logout Keycloak ignoré');
      }
    } catch (error) {
      // Ignorer les erreurs de logout Keycloak (session peut être déjà expirée)
      console.debug('Logout Keycloak ignoré (session probablement expirée):', error);
    }
    
    // Rediriger vers la page d'accueil si on n'a pas été redirigé par Keycloak
    this.router.navigate(['/']);
  }

  public getAccessToken(): string | null {
    if (this.editionService.isLocalAuth()) {
      return this.getLocalToken();
    }
    return this.oauthService.getAccessToken() || null;
  }

  public mustChangePassword(): boolean {
    if (!this.editionService.isLocalAuth()) {
      return false;
    }
    const token = this.getLocalToken();
    if (!token) {
      return false;
    }
    const payload = this.decodeJwtPayload(token);
    return payload?.pwd_change_required === true;
  }

  public isAuthenticated(): Observable<boolean> {
    // Ne pas appeler checkTokenExpiration() ici car cela peut causer des effets de bord
    // (redirection) qui interrompent la navigation. La vérification périodique s'en charge.
    // On vérifie juste si le token est valide sans déclencher de redirection
    const token = this.getAccessToken();
    if (token && this.isTokenValid()) {
      // Si le token est valide, s'assurer que le statut est à jour
      const currentValue = this.isAuthenticatedSubject.value;
      if (!currentValue) {
        // Si le statut n'est pas à jour mais que le token est valide, le mettre à jour
        this.isAuthenticatedSubject.next(true);
      }
    }
    return this.isAuthenticatedSubject.asObservable();
  }

  /**
   * Vérifie si le token est valide en vérifiant son expiration
   */
  public isTokenValid(): boolean {
    if (this.editionService.isLocalAuth()) {
      const localToken = this.getLocalToken();
      if (!localToken) {
        return false;
      }
      const payload = this.decodeJwtPayload(localToken);
      if (!payload || !payload.exp) {
        return false;
      }
      return Date.now() < payload.exp * 1000;
    }

    if (!this.oauthService.hasValidAccessToken()) {
      return false;
    }
    
    const token = this.oauthService.getAccessToken();
    if (!token) {
      return false;
    }
    
    const payload = this.decodeJwtPayload(token);
    if (!payload || !payload.exp) {
      return false;
    }
    return Date.now() < payload.exp * 1000;
  }

  public getUserInfo(): any {
    if (this.editionService.isLocalAuth()) {
      const token = this.getLocalToken();
      return token ? this.decodeJwtPayload(token) : null;
    }
    return this.oauthService.getIdentityClaims();
  }

  public isOrganizationAccount(): Observable<boolean> {
    return this.accountContextService.isOrganizationAccount$;
  }

  public isCollaboratorAccount(): Observable<boolean> {
    return this.accountContextService.isCollaboratorAccount$;
  }

  public getOrganizationEmail(): Observable<string | null> {
    return this.accountContextService.organizationEmail$;
  }

  /**
   * Vérifie si l'utilisateur a un rôle spécifique
   * @param role Le nom du rôle à vérifier (ex: 'ADMIN', 'USER')
   */
  public hasRole(role: string): boolean {
    const token = this.getAccessToken();
    if (!token) {
      return false;
    }

    const payload = this.decodeJwtPayload(token);
    if (!payload) {
      return false;
    }
    const realmRoles = payload.realm_access?.roles || [];
    const clientRoles = payload.resource_access?.['frontend-client']?.roles || [];
    const allClientRoles = Object.values(payload.resource_access || {}).flatMap((client: any) => client.roles || []);

    return realmRoles.includes(role) || clientRoles.includes(role) || allClientRoles.includes(role);
  }

  private applyLocalSession(token: string): void {
    this.storeLocalToken(token);
    this.isAuthenticatedSubject.next(true);
    this.startTokenCheck();
    this.updateAccountContext(token);
  }

  private getLocalToken(): string | null {
    try {
      return localStorage.getItem(this.LOCAL_TOKEN_KEY);
    } catch {
      return null;
    }
  }

  private storeLocalToken(token: string): void {
    try {
      localStorage.setItem(this.LOCAL_TOKEN_KEY, token);
    } catch (e) {
      console.error('Impossible de stocker le jeton local:', e);
    }
  }

  private clearLocalToken(): void {
    try {
      localStorage.removeItem(this.LOCAL_TOKEN_KEY);
    } catch {
      // ignore
    }
  }

  private decodeJwtPayload(token: string): any | null {
    try {
      const parts = token.split('.');
      if (parts.length < 2) {
        return null;
      }
      const base64Url = parts[1];
      const base64 = base64Url.replace(/-/g, '+').replace(/_/g, '/');
      const padded = base64.padEnd(base64.length + ((4 - (base64.length % 4)) % 4), '=');
      const binary = atob(padded);
      const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0));
      const json = new TextDecoder().decode(bytes);
      return JSON.parse(json);
    } catch {
      return null;
    }
  }

  private updateAccountContext(tokenOverride?: string): void {
    const tokenToUse = tokenOverride ?? this.getAccessToken();
    if (tokenToUse) {
      this.updateAccountContextWithToken(tokenToUse);
    } else {
      this.accountContextService.clear();
    }
  }

  private updateAccountContextWithToken(token: string): void {
    try {
      const payload = this.decodeJwtPayload(token);
      if (!payload) {
        this.accountContextService.clear();
        return;
      }

      const realmRoles: string[] = payload.realm_access?.roles || [];
      const clientRoles: string[] = payload.resource_access?.['frontend-client']?.roles || [];
      const combinedRoles = [...realmRoles, ...clientRoles];

      let accountType: 'ORGANIZATION' | 'COLLABORATOR' | null = null;
      if (combinedRoles.includes('ORGANIZATION')) {
        accountType = 'ORGANIZATION';
      } else if (combinedRoles.includes('COLLABORATOR')) {
        accountType = 'COLLABORATOR';
      }

      let organizationEmail: string | null = null;
      const attributes = payload.attributes || {};
      if (payload.organization_email) {
        organizationEmail = payload.organization_email;
      } else if (attributes.organization_email && Array.isArray(attributes.organization_email)) {
        organizationEmail = attributes.organization_email[0];
      }

      this.accountContextService.setContext({
        accountType,
        organizationEmail: organizationEmail ?? null
      });
    } catch (error) {
      console.warn('Impossible de décoder le token pour récupérer les informations du compte:', error);
      this.accountContextService.clear();
    }
  }
}
