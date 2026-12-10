# Desplegar Tiza IA en Railway (paso a paso)

Todo lo que se puede preparar desde el código ya está: `Dockerfile`, `railway.json` (health check), migraciones
automáticas y arranque seguro en producción. Lo que sigue necesita las **cuentas del cliente** (GitHub, Railway, correo, Wompi,
Google AI), por eso las crea el cliente y da acceso al desarrollador (ver `ENTREGA_CLIENTE.md`). Los comandos son para PowerShell.

## 1. Subir el código a GitHub
El repositorio no tiene remoto todavía. Crea un repositorio **privado** en GitHub y:

```powershell
git remote add origin https://github.com/TU-USUARIO/tiza-ia.git
git push -u origin main
```

El CI (`.github/workflows/ci.yml`) correrá las pruebas en H2 y en PostgreSQL en cada cambio.

## 2. Proyecto en Railway
1. *New Project* → *Deploy from GitHub repo* → elige `tiza-ia`. Railway detecta el `Dockerfile`.
2. En el mismo proyecto: *New* → *Database* → *PostgreSQL*.
3. En el servicio de la app → *Variables* (abajo, la lista completa).
4. *Settings → Networking → Generate Domain* (o tu dominio propio; el HTTPS es automático).

## 3. Variables de entorno

Genera los secretos **una sola vez** y guárdalos en un gestor de contraseñas:

```powershell
# TIZA_JWT_SECRET (48 bytes)
[Convert]::ToBase64String((1..48 | ForEach-Object { Get-Random -Maximum 256 }))
# TIZA_ENC_KEY (32 bytes exactos). ¡RESPÁLDALA! Sin ella no se puede leer ninguna consulta guardada.
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
```

| Variable | Valor |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `TIZA_PUBLIC_URL` | `https://tu-dominio` (sin barra final) |
| `DB_URL` | `jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}` |
| `DB_USER` / `DB_PASSWORD` | `${{Postgres.PGUSER}}` / `${{Postgres.PGPASSWORD}}` |
| `TIZA_JWT_SECRET`, `TIZA_ENC_KEY` | los generados arriba |
| `TIZA_ADMIN_EMAIL`, `TIZA_ADMIN_PASSWORD` | tu administrador (contraseña fuerte; en prod no se genera sola) |
| `GEMINI_API_KEY`, `GEMINI_MODEL` | Google AI Studio |
| `TIZA_WOMPI_*`, `TIZA_WOMPI_API_URL` | ver `WOMPI.md` (empieza con sandbox) |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | tu proveedor de correo (abajo) |
| `TIZA_OIDC_ISSUER`, `TIZA_OIDC_CLIENT_ID`, `TIZA_OIDC_CLIENT_SECRET` | (opcional) "Continuar con Auth0"; ver `AUTENTICACION.md`. En Auth0 registra `https://tu-dominio/api/auth/oidc/callback` |
| `TIZA_MAIL_FROM` | `Tiza IA <no-reply@tu-dominio>` (dominio verificado en el proveedor) |

`${{Postgres.PGHOST}}` es la sintaxis de Railway para referenciar variables de otro servicio; ajusta `Postgres` al nombre de tu base.
Si falta cualquier secreto, el correo o la contraseña de administrador, **la app no arranca** (a propósito).

### Correo
- **Brevo** (plan gratuito): `SPRING_MAIL_HOST=smtp-relay.brevo.com`, `SPRING_MAIL_PORT=587`; usuario y clave SMTP desde su panel.
- **Resend**: `SPRING_MAIL_HOST=smtp.resend.com`, `SPRING_MAIL_PORT=465`, `SPRING_MAIL_USERNAME=resend`, clave = tu API key, y
  `SPRING_MAIL_PROPERTIES_MAIL_SMTP_SSL_ENABLE=true` con `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=false`.
- Verifica tu dominio (SPF/DKIM) en el proveedor; si no, los correos caen en spam. Confirma los datos actuales en su documentación.

## 4. Primer arranque
Mira los *Deploy Logs*: debe aparecer Flyway aplicando V1 a V8 y luego `Started TizaIaApplication`. El health check
(`/actuator/health`) lo configura `railway.json`.

Comprobaciones al terminar:
1. `https://tu-dominio/actuator/health` → `{"status":"UP"}`.
2. La landing carga y `/acceso.html` permite crear una cuenta; llega el correo de verificación.
3. Entra como administrador. **En producción el panel exige la verificación en dos pasos:** la primera vez verás un aviso; ve a `/cuenta.html`, activa la verificación (app autenticadora), guarda los códigos de recuperación y vuelve al panel.
4. En *Base de conocimiento* **carga normativa real** (en producción empieza vacía a propósito). Hay guía y borradores en `docs/normativa/`.
5. Prueba un pago en sandbox (ver `WOMPI.md`).

Antes de desplegar puedes validar tu configuración con `scripts/verificar-configuracion.ps1` (ver su ayuda al inicio del archivo).

## 5. PostgreSQL: versión y copias de seguridad
- Las pruebas automáticas usan PostgreSQL 14 embebido. Railway ofrece versiones más nuevas: en el primer arranque
  revisa que Flyway termine sin errores (es tu prueba de humo contra la versión real).
- **Copias de seguridad:** activa las de tu plan de base de datos o programa un `pg_dump` periódico fuera de Railway.
  Guarda `TIZA_ENC_KEY` **aparte** (gestor de contraseñas): la copia de la base sin esa clave no sirve, y la clave sin la base tampoco.
- Antes de desplegar una versión con una migración nueva, haz una copia: las migraciones solo avanzan, no se deshacen.

## 6. Antes de abrir al público
- [ ] Términos y política de privacidad revisados por un abogado (hoy son borradores con campos entre corchetes).
- [ ] Confirmar las condiciones de uso de datos de tu plan de Google AI (el plan gratuito puede usar los datos para mejorar sus productos).
- [ ] Wompi en producción con sus llaves y URL de eventos propias.
- [ ] Probar recuperar contraseña y la verificación de correo con tu proveedor real.
- [ ] Guardar `TIZA_ENC_KEY` y, si rotas, `TIZA_ENC_PREVIOUS_KEYS` en un gestor de contraseñas (`ROTACION_CLAVE.md`).
- [ ] Activar la verificación en dos pasos del administrador y guardar sus códigos de recuperación.
- [ ] Confirmar que `TIZA_ADMIN_RESET_2FA` no está activa en producción.
- [ ] Monitoreo básico (por ejemplo UptimeRobot sobre `/actuator/health`).
