# Tiza.ia – Plataforma web de consultas jurídicas asistidas por IA

> **¿Primera vez aquí?** Empieza por [docs/LEEME_PRIMERO.md](docs/LEEME_PRIMERO.md): qué leer según tu rol, estado del proyecto y lista antes de lanzar.

Evolución del prototipo de consulta única a una plataforma multiusuario: autenticación JWT con roles,
historial persistente y **cifrado**, consultas a Gemini con contexto por caso, planes de suscripción con
pasarela de pagos, y una interfaz con estilo "pizarrón".

**Stack (Stack 1 autorizado):** Java 21 · Spring Boot 3.5 (Maven) · Spring Security · Spring Data JPA ·
H2 (desarrollo) / PostgreSQL (producción) · HTML5 + CSS3 + JS (fetch). Todo con licencia gratuita (RNF-07).

## Ejecutar

Requisitos: JDK 17+ y Maven.

```powershell
$env:GEMINI_API_KEY = "tu-clave-de-Google-AI-Studio"
mvn spring-boot:run
```

Abre http://localhost:8080. En el primer arranque se crea el administrador `admin@tiza.local`; su contraseña
temporal aparece **en la consola** (o defínela con `TIZA_ADMIN_PASSWORD`).

Pruebas automáticas: `mvn test` (9 pruebas: cifrado, autenticación, roles, plan, pago, aislamiento).

### Variables de entorno

Ver `.env.example`. En producción (`SPRING_PROFILES_ACTIVE=prod`) la app **no arranca** sin `TIZA_JWT_SECRET`
y `TIZA_ENC_KEY`.

| Variable | Uso |
|---|---|
| `GEMINI_API_KEY` / `GEMINI_MODEL` | Google AI Studio (sin clave la IA responde 503) |
| `TIZA_ENC_KEY_ID`, `TIZA_ENC_PREVIOUS_KEYS` | Rotación de la clave de cifrado (`docs/ROTACION_CLAVE.md`). Por defecto `1` y vacío |
| `TIZA_OIDC_ISSUER`, `TIZA_OIDC_CLIENT_ID`, `TIZA_OIDC_CLIENT_SECRET` | OAuth 2.0 / OIDC con Auth0 (`docs/AUTENTICACION.md`). Sin ellos no aparece el botón |
| `TIZA_APP_ANDROID_MIN`, `TIZA_APP_IOS_MIN`, `TIZA_APP_ANDROID_URL`, `TIZA_APP_IOS_URL` | Versión mínima exigida a las apps nativas y enlaces a las tiendas (`docs/MOVILES.md`) |
| `TIZA_AI_PROVIDER`, `TIZA_OPENAI_API_KEY`, `TIZA_OPENAI_MODEL`, `TIZA_OPENAI_BASE_URL` | Proveedor de IA alternativo (`docs/IA.md`) |
| `TIZA_GRACE_DAYS`, `TIZA_REMINDER_DAYS` | Días de acceso tras vencer el plan (3) y días de aviso por correo antes de vencer (3) |
| `TIZA_ADMIN_RESET_2FA` | `true` + reinicio = quita la 2FA del administrador (retirar la variable después; `docs/AUTENTICACION.md`) |
| `TIZA_RATE_LIMIT_STORE` | `db` (por defecto, compartido entre réplicas) o `memory` |
| `TIZA_CLAMAV_HOST`, `TIZA_CLAMAV_PORT`, `TIZA_CLAMAV_FAIL_OPEN` | Antivirus ClamAV de adjuntos (`docs/OPERACION.md`) |
| `TIZA_ALERT_WEBHOOK_URL` | Webhook (Discord/Slack/Teams) para avisar de errores 500 |
| `TIZA_VAPID_PUBLIC`, `TIZA_VAPID_PRIVATE`, `TIZA_VAPID_SUBJECT` | Notificaciones Web Push (`scripts/generar-vapid.ps1`) |
| `TIZA_RAG_EMBEDDINGS`, `TIZA_RAG_EMBEDDING_MODEL`, `TIZA_RAG_MIN_SIMILARITY` | Búsqueda por significado en la normativa |
| `TIZA_REQUIRE_ADMIN_2FA` | El panel de administración exige la verificación en dos pasos (por defecto `true` en producción) |
| `TIZA_JWT_SECRET` | Firma de JWT, >= 32 caracteres |
| `TIZA_ENC_KEY` | Clave maestra de cifrado, Base64 de 32 bytes. **Respaldala**: sin ella no se pueden leer los datos |
| `TIZA_WOMPI_PUBLIC_KEY`, `TIZA_WOMPI_INTEGRITY_SECRET`, `TIZA_WOMPI_EVENTS_SECRET` | Llaves de Wompi; vacias = pasarela **simulada** (solo localhost) |
| `TIZA_WOMPI_API_URL` | `https://sandbox.wompi.co/v1` (pruebas) o `https://production.wompi.co/v1` |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, `TIZA_MAIL_FROM` | Correo SMTP (obligatorio en produccion). Sin host, en desarrollo los correos se escriben en el log |
| `TIZA_PUBLIC_URL` | URL publica (redireccion de Wompi y cookie `Secure` si es https) |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Base de datos (por defecto H2 en `./data`; produccion: PostgreSQL) |
| `PORT` | Puerto (Railway lo inyecta) |

### Configurar Wompi

1. En el panel de Wompi (Desarrolladores) copia la llave publica, el secreto de integridad y el secreto de eventos.
2. Registra la URL de eventos: `https://TU-DOMINIO/api/pagos/wompi/webhook`.
3. Prueba primero en sandbox con las tarjetas de prueba de Wompi y luego cambia a llaves y URL de produccion.

El plan se activa solo cuando Wompi lo confirma (evento firmado o consulta directa a su API) y el monto y la moneda coinciden.

## Despliegue y actualizaciones

- `Dockerfile` multi-etapa (usuario sin privilegios, health check en `/actuator/health`). CI en `.github/workflows/ci.yml`.
- El esquema de BD lo gobiernan **migraciones Flyway** (`src/main/resources/db/migration`). Para cambiar la base:
  crea `V3__descripcion.sql`; nunca edites una migracion ya aplicada. Hibernate solo **valida** (`ddl-auto: validate`).
- Una base **PostgreSQL** creada por el prototipo anterior se adopta como V1 y recibe V2 y V3. Una base **H2 local** del
  prototipo no es compatible (H2 creo columnas `ENUM`): muevela de `./data` y la app creara una nueva.
- **Pruebas sobre PostgreSQL real:** `mvn test` repite las suites de integracion (`*PostgresTest`) contra un PostgreSQL 14
  embebido (sin Docker) y `PostgresUpgradeTest` simula una base del prototipo con datos y la actualiza a V3. El embebido
  es PG 14; antes del primer despliegue haz una prueba de humo contra la version que use tu proveedor (Railway ofrece 15-17).
## Hito inicial: validar la API de Gemini con Postman

`POST https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent`
con cabecera `x-goog-api-key: <tu clave>` y cuerpo:

```json
{ "contents": [ { "role": "user", "parts": [ { "text": "¿Qué es el debido proceso escolar?" } ] } ] }
```

La respuesta está en `candidates[0].content.parts[0].text`. Esa misma llamada la hace `GeminiClient`.

**Colección lista para importar:** `docs/postman/Tiza-IA.postman_collection.json` (+ entorno `Tiza-IA.local.postman_environment.json`).
La carpeta 0 es este hito (POST directo a Google, con aserciones); las demás recorren toda la API de Tiza IA y guardan el
token y los ids entre peticiones. Define `gemini_api_key` en el entorno.

## Arquitectura (MVC por capas, RNF-05/06)

```
static/ (HTML+CSS+JS)  ──fetch JSON──►  web/*Controller  ──►  service/*  ──►  repository/*  ──►  BD
                                              │                  │
                                         security/ (JWT)     ai/GeminiClient ──► Google AI Studio
                                                             security/CryptoService (AES-GCM)
                                                             PagoService ──► Wompi (checkout + webhook)
```

Un archivo por responsabilidad: `web/` tiene un controlador por área (`AuthController`, `ConsultaController`,
`AdjuntoController`, `PagoController`, `AdminController`, `ConocimientoController`) y `repository/` una interfaz por entidad.

## Documentación

| Documento | Contenido |
|---|---|
| `docs/TRAZABILIDAD.md` | Matriz requisito por requisito (RF/RNF) con implementación, evidencia y estado |
| `docs/postman/` | Colección y entorno de Postman (hito inicial y recorrido de toda la API) |
| `docs/AUTENTICACION.md` | Cómo está la autenticación hoy, qué falta para OAuth 2.0 y las opciones |
| `docs/ROTACION_CLAVE.md` | Rotar la clave de cifrado sin perder datos |
| `docs/ACCESIBILIDAD.md` | Auditoría WCAG 2.1 AA: hallazgos, correcciones y pruebas pendientes |
| `docs/LEEME_PRIMERO.md` | **Empieza aquí:** qué leer según tu rol, estado del proyecto y lista antes de lanzar |
| `docs/REVISION_SEGURIDAD.md` | Revisión de seguridad de las funciones nuevas: corregido, revisado y riesgos aceptados |
| `docs/VALIDACION_USUARIOS.md` | Guía para probar la aplicación con rectores reales |
| `docs/OPERACION.md` | Réplicas, antivirus (ClamAV), alertas por webhook, notificaciones Web Push y búsqueda por significado |
| `docs/PRUEBAS_E2E.md` | Pruebas de extremo a extremo con Playwright (incluye accesibilidad) y cómo correrlas |
| `docs/IA.md` | Proveedores de IA: Gemini, OpenAI y Ollama (local, sin costo por uso) |
| `docs/MOVILES.md` y `mobile/` | Apps Android/iOS (Capacitor), PWA, requisitos de las tiendas y decisiones pendientes |
| `docs/ENTREGA_CLIENTE.md` | De quién es cada cuenta, manejo de secretos y pasos de entrega |
| `docs/DESPLIEGUE.md` y `scripts/verificar-configuracion.ps1` | Despliegue en Railway y verificador de variables de entorno |
| `docs/normativa/` | Borradores de normativa para la base de conocimiento (requieren revisión de un abogado) |
| `docs/MENSAJE_DOCENTE.md` | Borrador del mensaje para confirmar con el docente la base en Java |
| `docs/WOMPI.md` | Probar Wompi en sandbox y registrar el webhook |
| `docs/DESPLIEGUE.md` | Despliegue en Railway: variables, correo, base de datos, copias de seguridad |
| `DESIGN.md` | Sistema de diseño (colores, tipografía, componentes) |

## Trazabilidad de requerimientos

Resumen; el detalle con pruebas y estado de cada requisito está en `docs/TRAZABILIDAD.md`.

| Req. | Implementación |
|---|---|
| RF-01, RF-02 | `app.html` + `POST /api/consultas` → `ConsultaService` → `GeminiClient` |
| RF-03 | Cada conversación guarda sus mensajes y se reenvían (últimos 20) como contexto |
| RF-04 | `GET /api/conversaciones`, `GET /api/conversaciones/{id}`, `DELETE` |
| RF-05 | `KnowledgeService`: busqueda BM25 sobre la base de conocimiento (sin palabras clave manuales), gestionable desde `/admin.html` (alta, edicion, baja, importar PDF o texto troceado). El Plan Avanzado la usa en consultas y en `POST /api/documentos`; las respuestas se exportan a PDF y Word (`GET /api/mensajes/{id}/exportar`). En produccion la base empieza vacia: el contenido juridico lo carga y revisa el administrador |
| RF-06, RF-07 | `POST /api/auth/register` y `/login` (nombre, institución, correo, contraseña) |
| RF-08 | Roles `USER`/`ADMIN` + plan; `/api/admin/**` solo ADMIN; documentos solo Avanzado |
| RF-09 | Access JWT HS256 de 15 min en memoria + refresh token rotativo en cookie HttpOnly/SameSite=Strict (14 dias, hash en BD, deteccion de reutilizacion) |
| RF-10, RF-11 | `css/tiza.css` (verde bosque, botones verdes con texto blanco, logo) conservando consulta central, envio e historial |
| RF-12 | Plan Basico $20.000 (100 consultas/mes) y Avanzado $100.000 (400/mes) COP. Los planes viven en la tabla `plans` y se editan desde `/admin.html`; el cupo se reserva de forma atomica y se reinicia con cada pago; `/cuenta.html` muestra suscripcion, uso y pagos |
| RF-13 | Wompi: checkout con firma de integridad, webhook con checksum y consulta directa a la API (`WompiClient`, `PagoService`) |
| RF-14, RF-15 | `CryptoService`: AES-256-GCM, clave derivada por usuario, IV aleatorio; se descifra solo para el dueño. Aplica a consultas **y a adjuntos** (PDF, PNG, JPG de hasta 5 MB: nombre y contenido cifrados, tipo decidido por los bytes, descarga solo del dueño) |
| RNF-01 | BCrypt (costo 12) + politica de contraseñas (10+ caracteres, no comunes, limite de 72 bytes) |
| RNF-02 | Nivel intermedio: JWT firmado, de vida corta, con revocacion (`tokenVersion`) |
| RNF-03 | La app no recibe ni guarda datos de tarjeta: solo referencia e id de transaccion de Wompi |
| RNF-04 | Toda consulta se filtra por propietario (`findByIdAndOwnerId`); probado en `ApiFlowTest` |
| RNF-07 | Spring Boot, H2/PostgreSQL, Wompi sandbox: sin costo previo al despliegue |
| RNF-08 | JDK 21 + Spring Boot 3.5 + Maven, compatibles |

## Seguridad implementada

- **Sesiones:** el access token vive solo en memoria del navegador; la sesion larga es una cookie HttpOnly que JavaScript no puede leer. Cambiar la contraseña, cambiar el rol o desactivar una cuenta invalida al instante todos sus tokens (el rol y el estado se leen de la BD en cada peticion).
- **Fuerza bruta:** bloqueo de cuenta 15 min tras 5 fallos, limite de ritmo por IP en login/registro/refresh y por usuario en IA, documentos y pagos.
- **CSRF:** la API autoriza con cabecera Bearer; las rutas con cookie (`refresh`, `logout`) exigen cabecera `X-Tiza-Client` y la cookie es `SameSite=Strict`.
- **Cabeceras:** CSP estricta, HSTS, `X-Frame-Options: DENY`, Referrer-Policy y Permissions-Policy.
- **Pagos:** webhook con checksum en tiempo constante, monto y moneda verificados, acreditacion idempotente con bloqueo de fila, solo el dueño puede confirmar su pago.
- **Bitacora:** accesos, bloqueos, cambios de rol/plan/estado y pagos, visible solo para administradores.
- **Privacidad:** consentimiento (Ley 1581) registrado al crear la cuenta; correos y numeros largos se enmascaran antes de enviarse a la IA.
- **Cifrado:** protege la informacion en reposo frente a quien lea la base de datos. El servidor tiene la clave maestra, por lo que no es cifrado de extremo a extremo (el texto llega en claro al servidor para enviarlo a la IA).

## Pendiente antes de salir al mercado

Hecho en codigo y probado: verificacion de correo, recuperar contraseña, adjuntos cifrados, RAG gestionable y exportacion a Word/PDF.
Lo que sigue depende de tus cuentas y decisiones:

1. **Probar Wompi en sandbox** con tus llaves: `docs/WOMPI.md` y `scripts/wompi-webhook-smoke.ps1`.
2. **Desplegar en Railway** con PostgreSQL, correo SMTP y dominio: `docs/DESPLIEGUE.md`.
3. **Cargar normativa real** en la base de conocimiento (panel de administracion) y revisarla con un abogado.
4. Terminos de uso y politica de privacidad revisados por un abogado (hoy son borradores).
5. Confirmar las condiciones de uso de datos de tu plan de Google AI (el gratuito puede usar los datos).
6. Mas adelante: rotacion de la clave maestra, limitador compartido (Redis), cobro recurrente, antivirus para adjuntos, OCR/analisis de imagenes.

Las respuestas de la IA son orientacion general y no reemplazan a un abogado.
