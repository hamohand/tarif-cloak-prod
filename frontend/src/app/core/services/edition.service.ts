import { Injectable, signal } from '@angular/core';
import { environment } from '../../../environments/environment';

export interface EditionRuntimeConfig {
  edition?: string;
  authMode?: string;
  aiProvider?: string;
}

@Injectable({ providedIn: 'root' })
export class EditionService {
  readonly edition = signal<string>(environment.appEdition || 'saas-dz-ue');
  readonly authMode = signal<string>(environment.authMode || 'keycloak');
  readonly aiProvider = signal<string>(environment.aiProvider || 'openai');

  private loaded = false;

  /**
   * Charge la configuration runtime `/edition.json` générée au démarrage du conteneur frontend.
   * Reste silencieux en développement local ou en mode SaaS si le fichier est absent.
   */
  async load(): Promise<void> {
    if (this.loaded) {
      return;
    }
    this.loaded = true;
    if (typeof window === 'undefined' || typeof fetch !== 'function') {
      return;
    }
    try {
      const response = await fetch('/edition.json', { cache: 'no-store' });
      if (!response.ok) {
        return;
      }
      const data = (await response.json()) as EditionRuntimeConfig;
      if (data?.edition && typeof data.edition === 'string') {
        this.edition.set(data.edition.trim().toLowerCase());
      }
      if (data?.authMode && typeof data.authMode === 'string') {
        this.authMode.set(data.authMode.trim().toLowerCase());
      }
      if (data?.aiProvider && typeof data.aiProvider === 'string') {
        this.aiProvider.set(data.aiProvider.trim().toLowerCase());
      }
    } catch {
      // Fallback silencieux sur environment.*
    }
  }

  isLocalMode(): boolean {
    return this.edition() === 'local';
  }

  isLocalAuth(): boolean {
    return this.authMode() === 'local';
  }

  aiProviderLabel(): string {
    switch (this.aiProvider()) {
      case 'ollama':
        return 'Ollama';
      case 'anthropic':
        return 'Anthropic';
      case 'openai':
        return 'OpenAI';
      default:
        return this.aiProvider() || 'Ollama';
    }
  }
}
