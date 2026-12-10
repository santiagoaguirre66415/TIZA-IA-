# Autenticación: cómo está hoy y qué pasa con OAuth

## Resumen en una frase
Tiza IA combina **autenticación propia** (contraseña + sesiones seguras + verificación en dos pasos) con **OAuth 2.0 /
OpenID Connect** ("Continuar con Auth0", o cualquier proveedor OIDC) mediante el flujo de código de autorización con PKCE.

## Lo que ya funciona
| Capacidad | Cómo |
|---|---|
| Registro y login | Correo + contraseña. BCrypt (costo 12), política de contraseñas, mensaje de error uniforme, bloqueo de 15 min tras 5 fallos |
| Verificar correo | Enlace de un solo uso (24 h); sin verificar no se puede contratar |
| Recuperar contraseña | Enlace de un solo uso (1 h); cierra todas las sesiones y no se salta la verificación en dos pasos |
| Sesión | Token de acceso de 15 min (solo en memoria del navegador) + refresh token rotativo en cookie HttpOnly, SameSite=Strict, con detección de robo |
| Sesiones por dispositivo | Lista "Chrome en Windows", "Safari en iOS"; se cierran una a una y surten efecto **al instante** |
| Verificación en dos pasos | TOTP estándar (RFC 6238): Google Authenticator, Microsoft Authenticator, Authy, 1Password. QR, 8 códigos de recuperación de un solo uso, un código no se reutiliza |
| Administradores | En producción **el panel exige la verificación en dos pasos** (`TIZA_REQUIRE_ADMIN_2FA`, activada por defecto con el perfil `prod`) |
| Roles y permisos | USER y ADMIN, leídos de la base de datos en cada petición: un cambio de rol, una desactivación o un cambio de contraseña valen de inmediato |
| Bitácora | Accesos, bloqueos, 2FA, sesiones cerradas, cambios de rol y de plan |
| Límites | Intentos por IP y por cuenta; códigos de 2FA también cuentan para el bloqueo |

## OAuth 2.0 / OpenID Connect (Auth0)
Implementado en `security/OidcService` y `web/OidcController`. Funciona con **Auth0** y con cualquier proveedor que publique
`/.well-known/openid-configuration` (Google, Microsoft, Keycloak...): solo cambia la configuración.

**Flujo (código de autorización + PKCE):**
1. El botón "Continuar con Auth0" abre `/api/auth/oidc/start`. El servidor genera `state`, `nonce` y un verificador PKCE
   (S256), los guarda en una cookie HttpOnly de 10 minutos y redirige al proveedor.
2. El proveedor autentica al usuario (con su contraseña, login social, MFA de Auth0...) y vuelve a `/api/auth/oidc/callback`.
3. El servidor comprueba el `state`, canjea el código (con el verificador y el secreto del cliente) y valida el `id_token`:
   firma con las claves públicas del proveedor (JWKS), emisor, vigencia, audiencia y `nonce`.
4. Solo se confía en el correo si el proveedor lo marca como **verificado**. Se busca la cuenta por `emisor|sub`; si no
   existe se vincula a la cuenta con ese correo, o se crea una nueva (rol USER, sin plan).
5. Se abre **la misma sesión propia** de siempre (access de 15 min en memoria + refresh rotativo en cookie HttpOnly), así que
   sesiones por dispositivo, cierre inmediato, roles y cupos funcionan igual. Si la cuenta tiene 2FA propia, se sigue exigiendo.

**Configuración (variables de entorno):**
| Variable | Valor |
|---|---|
| `TIZA_OIDC_ISSUER` | Auth0: `https://TU-TENANT.us.auth0.com/` |
| `TIZA_OIDC_CLIENT_ID` | Client ID de la aplicación |
| `TIZA_OIDC_CLIENT_SECRET` | Client Secret de la aplicación |
| `TIZA_OIDC_LABEL` | Texto del botón (por defecto `Auth0`) |

**En Auth0** (cuenta gratuita): *Applications → Create Application → Regular Web Application*. En *Settings* añade en
**Allowed Callback URLs** `https://TU-DOMINIO/api/auth/oidc/callback` (en local, `http://localhost:8080/api/auth/oidc/callback`).
Puedes comprobar el tenant antes de arrancar con `scripts/verificar-configuracion.ps1 -EnvFile .env -ComprobarAuth0` (lee el descubrimiento público; no usa secretos). Sin emisor y Client ID el botón no aparece y todo sigue funcionando con el login propio.

**Pruebas:** `OidcTest` levanta un proveedor simulado (descubrimiento, JWKS, canje y `id_token` firmado con RSA) y comprueba
alta, vinculación, correo sin verificar, `state` y `nonce` ajenos, PKCE y firma falsa. **Falta probarlo contra un tenant
real de Auth0**: requiere tus credenciales.

## Recuperar a un administrador sin 2FA
Si un administrador pierde su teléfono y sus códigos, quien controla el servidor define `TIZA_ADMIN_RESET_2FA=true` y reinicia: se quita la 2FA de la cuenta del administrador y queda registrado como `ADMIN_2FA_RESET_BY_OPERATOR`. Esta variable se evalúa en cada arranque: retírala inmediatamente después del reinicio, confirma que el panel vuelve a exigir 2FA y actívala de nuevo en `/cuenta.html`. Mientras el panel no tenga 2FA, las operaciones administrativas deben considerarse bloqueadas.

Las cuentas creadas solo con OIDC deben activar 2FA antes de solicitar la eliminación. La edad del token o de la sesión no se considera una reautenticación suficiente.

## Alertas de acceso
Cuando alguien inicia sesión desde un dispositivo y una IP que la cuenta no tenía abiertos, se envía un correo con el dispositivo, la IP y la hora, y el enlace para cambiar la contraseña y cerrar sesiones.

## Limitaciones conocidas
- Un administrador que pierda a la vez su teléfono y sus códigos de recuperación debe recuperarse por la base de datos
  (poner `two_factor_enabled = false` a ese usuario). Documéntalo en tu procedimiento interno.
- La app no envía alertas por correo de inicios de sesión nuevos (se podrían añadir).
