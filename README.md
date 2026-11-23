# Tiza.ia – Plataforma web de consultas jurídicas asistidas por IA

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

| Variable | Uso |
|---|---|
| `GEMINI_API_KEY` | Clave de Google AI Studio (sin ella la IA responde 503) |
| `GEMINI_MODEL` | Modelo, por defecto `gemini-2.5-flash` |
| `TIZA_JWT_SECRET` | Secreto de firma JWT, ≥ 32 caracteres |
| `TIZA_ENC_KEY` | Clave maestra de cifrado, Base64 de 32 bytes |
| `STRIPE_SECRET_KEY` | `sk_test_...` para usar Stripe Checkout; vacío = pasarela **simulada** |
| `TIZA_PUBLIC_URL` | URL pública (para los retornos de Stripe) |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Base de datos (por defecto H2 en `./data`) |
| `PORT` | Puerto (Railway lo inyecta) |

Si `TIZA_JWT_SECRET` / `TIZA_ENC_KEY` faltan, en desarrollo se generan una vez y se guardan en `./data`
(ignorado por git). **En producción deben definirse y respaldarse**: sin la clave maestra los datos
cifrados no se pueden leer.

Generar una clave de cifrado: `[Convert]::ToBase64String((1..32 | % { Get-Random -Max 256 }))` es suficiente
para pruebas; para producción usa `openssl rand -base64 32`.

## Hito inicial: validar la API de Gemini con Postman

`POST https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent`
con cabecera `x-goog-api-key: <tu clave>` y cuerpo:

```json
{ "contents": [ { "role": "user", "parts": [ { "text": "¿Qué es el debido proceso escolar?" } ] } ] }
```

La respuesta está en `candidates[0].content.parts[0].text`. Esa misma llamada la hace `GeminiClient`.

## Arquitectura (MVC por capas, RNF-05/06)

```
static/ (HTML+CSS+JS)  ──fetch JSON──►  web/Controllers  ──►  service/*  ──►  repository/*  ──►  BD
                                              │                  │
                                         security/ (JWT)     ai/GeminiClient ──► Google AI Studio
                                                             security/CryptoService (AES-GCM)
                                                             PagoService ──► Stripe Checkout
```

## Trazabilidad de requerimientos

| Req. | Implementación |
|---|---|
| RF-01, RF-02 | `app.html` + `POST /api/consultas` → `ConsultaService` → `GeminiClient` |
| RF-03 | Cada conversación guarda sus mensajes y se reenvían (últimos 20) como contexto |
| RF-04 | `GET /api/conversaciones`, `GET /api/conversaciones/{id}`, `DELETE` |
| RF-05 | `POST /api/documentos` (solo Plan Avanzado) con RAG por palabras clave sobre `KnowledgeEntry` |
| RF-06, RF-07 | `POST /api/auth/register` y `/login` (nombre, institución, correo, contraseña) |
| RF-08 | Roles `USER`/`ADMIN` + plan; `/api/admin/**` solo ADMIN; documentos solo Avanzado |
| RF-09 | JWT HS256 en cabecera `Authorization: Bearer`, expira en 120 min, API sin estado |
| RF-10, RF-11 | `css/tiza.css` (verde bosque, botones verdes con texto blanco, logo) conservando consulta central, envío e historial |
| RF-12 | Plan Básico $20.000 y Avanzado $100.000 COP/mes (`Plan`) |
| RF-13 | Stripe Checkout (`STRIPE_SECRET_KEY`); el pago se verifica consultando a Stripe (estado, moneda y monto) |
| RF-14, RF-15 | `CryptoService`: AES-256-GCM, clave derivada por usuario, IV aleatorio; se descifra solo para el dueño |
| RNF-01 | BCrypt (costo 12); nunca texto plano |
| RNF-02 | Nivel intermedio: JWT firmado |
| RNF-03 | La app no recibe ni guarda datos de tarjeta: solo el id de sesión de la pasarela |
| RNF-04 | Toda consulta se filtra por propietario (`findByIdAndOwnerId`); probado en `ApiFlowTest` |
| RNF-07 | Spring Boot, H2/PostgreSQL, Stripe en modo test: sin costo previo al despliegue |
| RNF-08 | JDK 21 + Spring Boot 3.5 + Maven, compatibles |

## Seguridad: decisiones y límites conocidos

- **Pasarela simulada:** sin `STRIPE_SECRET_KEY` el pago se "aprueba" sin cobrar. Solo funciona si
  `TIZA_PUBLIC_URL` es `localhost`; en cualquier otra URL se rechaza.
- **Privacidad hacia el LLM:** correos y números largos se enmascaran antes de enviar el texto a Gemini. No
  detecta nombres propios; la guía de uso pide describir los casos sin datos personales.
- **Cifrado:** protege la información en reposo frente a quien lea la base de datos. El servidor tiene la
  clave maestra, por lo que no es cifrado de extremo a extremo (el texto llega en claro al servidor para
  poder enviarlo a la IA).
- **Pendiente para producción:** limitar intentos de inicio de sesión, verificación de correo, recuperar
  contraseña, webhook de Stripe (hoy se confirma al volver al sitio), rotación de claves y revisión de la
  base de conocimiento por un abogado. El contenido semilla es orientativo.
- Las respuestas de la IA son orientación general y no reemplazan a un abogado.
