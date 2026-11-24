# Rôles Keycloak de TCI

Keycloak : `https://auth.tarif.enclume-numerique.com`, realm **`hscode-realm`**.

## 1. Les rôles applicatifs (realm roles)

| Rôle | Attribué par | Signification |
| --- | --- | --- |
| `USER` | Backend (inscription, invitation) | Rôle de base de tout compte |
| `COLLABORATOR` | Backend (inscription, invitation) | Membre d'une organisation. **Un collaborateur appartient à une seule organisation** |
| `ORGANIZATION` | Backend (inscription publique) | Créateur et **administrateur de son organisation** (collaborateurs, plan, factures, paiements, devis). Son email est l'email unique de l'organisation |
| `ADMIN` | **Manuellement**, dans la console Keycloak | Administrateur du **site entier** (`/admin/*`) |
| `DESACTIVE` | Backend | Compte qui n'a **plus d'organisation**. Il peut se connecter mais ne voit que la page « Compte désactivé » |

Combinaisons attendues :

- Collaborateur : `USER` + `COLLABORATOR`
- Propriétaire d'organisation : `USER` + `COLLABORATOR` + `ORGANIZATION`
- Administrateur : `ADMIN` + `USER` + `COLLABORATOR`
- Compte orphelin : `USER` + `DESACTIVE`

Les constantes Java correspondantes sont dans `backend/src/main/java/com/muhend/backend/config/Roles.java`.

## 2. Cycle de vie et rôle DESACTIVE

Un compte reçoit `DESACTIVE` (et perd `ORGANIZATION` / `COLLABORATOR`) quand il n'a plus d'organisation :

- l'ADMIN **supprime l'organisation** : le propriétaire et tous les collaborateurs ;
- l'organisation **supprime un collaborateur** ;
- l'ADMIN **retire un utilisateur** d'une organisation et celui-ci n'a plus aucune organisation.

Le compte Keycloak **reste activé** et n'est jamais supprimé. Un compte portant `ADMIN` n'est jamais marqué `DESACTIVE`.

Un compte `DESACTIVE` est réactivé (`DESACTIVE` retiré, rôles rendus) :

- **par invitation** d'une organisation : l'email contient un lien, le compte est rattaché à la confirmation et garde son mot de passe ;
- **par inscription publique** avec le même email : le compte devient propriétaire de la nouvelle organisation, avec le mot de passe saisi à l'inscription.

Inviter ou inscrire un email dont le compte est **actif dans une autre organisation** est refusé.

Une organisation **désactivée** par l'ADMIN (et non supprimée) garde ses membres : seules les recherches sont bloquées, jusqu'à sa réactivation.

## 3. Création des rôles

- `DESACTIVE` est **créé automatiquement** au démarrage du backend (`KeycloakRoleInitializer`) s'il n'existe pas. Cela nécessite le rôle client `realm-management` → `manage-realm` sur le service account `backend-client`. Sans ce droit, le backend logue une erreur et le rôle doit être créé à la main.
- Pour créer un rôle manuellement : **Realm roles** → **Create role**.
- `keycloak/realm-export.json` contient les 5 rôles pour un import neuf.

Droits du service account `backend-client` (**Clients** → `backend-client` → **Service account roles** → client `realm-management`) :

- `manage-users`, `view-users`, `query-users` : création des comptes, attribution et retrait des rôles ;
- `manage-realm` (facultatif) : création automatique du rôle `DESACTIVE`.

## 4. Donner le rôle ADMIN à un utilisateur

1. **Users** → sélectionner l'utilisateur → onglet **Role mapping**
2. **Assign role** → **Filter by realm roles**
3. Cocher `ADMIN` (et `USER` + `COLLABORATOR` s'ils manquent) → **Assign**
4. L'utilisateur doit se déconnecter puis se reconnecter pour obtenir un nouveau token.

## 5. Rôles dans le token

Les realm roles doivent être présents dans le token (`realm_access.roles`). Le scope client par défaut `roles` de Keycloak le fait. En cas de doute : **Clients** → `frontend-client` → **Client scopes** → vérifier que `roles` est assigné.

Côté backend, Spring Security convertit les rôles en `ROLE_<NOM>` : `@PreAuthorize("hasRole('ADMIN')")`, `@PreAuthorize("hasRole('ORGANIZATION')")`.

Côté frontend :

- `adminGuard` protège toutes les routes `/admin/*` ;
- `organizationGuard` protège l'espace organisation ;
- `collaboratorGuard` et `planRequiredGuard` protègent les recherches ;
- un compte `DESACTIVE` est redirigé vers `/compte-desactive`.

## 6. Accès par rôle (backend)

| Endpoints | Accès |
| --- | --- |
| `/admin/**` | `ADMIN` |
| `/organization/account/collaborators/**`, `/organization/account/usage-logs` | `ORGANIZATION` |
| `/invoices/my-invoices/**`, `/payments/**` (checkout, my-payments), `/subscriptions/my-subscriptions/**` | `ORGANIZATION` |
| `/quote-requests` (POST, `/my-organization`, `/organization/{id}`) | `ORGANIZATION` |
| `PUT /user/organization/pricing-plan` | `ORGANIZATION` |
| `/organization/account/status`, `/organization/account/me`, `/user/**`, alertes, recherches | tout compte connecté rattaché à une organisation |
