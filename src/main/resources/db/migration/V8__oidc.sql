-- Inicio de sesion con OAuth 2.0 / OpenID Connect (Auth0 u otro proveedor): emisor|sub identifica la cuenta externa.
ALTER TABLE users ADD COLUMN oidc_subject VARCHAR(400);
CREATE UNIQUE INDEX uq_users_oidc_subject ON users (oidc_subject);
