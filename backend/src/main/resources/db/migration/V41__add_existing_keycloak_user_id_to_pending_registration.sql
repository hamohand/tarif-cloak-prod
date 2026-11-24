-- Invitation d'un compte Keycloak existant (role DESACTIVE) : le compte est reactive
-- et rattache a l'organisation lors de la confirmation, sans creation de compte.
ALTER TABLE pending_registration ADD COLUMN IF NOT EXISTS existing_keycloak_user_id VARCHAR(255);
