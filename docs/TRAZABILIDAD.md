# Matriz de trazabilidad – Tiza.ia

Relaciona cada requisito del documento del proyecto con su implementación y con la evidencia que lo comprueba.
**Estado:** ✅ cumple · 🟡 cumple en parte (se explica) · ⬜ no se hizo (se explica).

- **Pruebas automáticas:** 261 en total (más 31 pruebas de extremo a extremo en navegador, `docs/PRUEBAS_E2E.md`) (`mvn test`). Las suites de integración se ejecutan dos veces: contra H2 y contra
  un PostgreSQL 14 real embebido (clases `*PostgresTest`). `PostgresUpgradeTest` comprueba la actualización desde una base del prototipo.
- **Pruebas manuales / Postman:** `docs/postman/` (colección con aserciones) y recorridos en el navegador.

## 1. Estrategia (brownfield, stack)
| Punto del documento | Estado | Detalle |
|---|---|---|
| Evolución de un sistema existente con servicios REST desacoplados | ✅ | Frontend estático (HTML/JS con `fetch`) separado del backend REST; el prototipo se adoptó con migraciones Flyway (`db/migration`). |
| Stack autorizado | ✅ | **Stack 1 (Java, recomendado):** Java 21, Spring Boot 3.5 (Maven), HTML5/CSS3/JS, H2 en desarrollo y PostgreSQL en producción. |
| El documento menciona código existente en Python | 🟡 | Este repositorio parte de la base Java. Hay que confirmar con el docente que partir de Java es aceptable. |

## 2. Prioridades (MoSCoW)
| Prioridad | Contenido | Estado |
|---|---|---|
| Must (1) | API de IA + usuarios (login, autenticación, autorización) | ✅ |
| Should (2) | Reingeniería de interfaz con la guía de estilo | ✅ |
| Could (3) | Pasarela de pagos y cifrado de consultas | ✅ (pagos verificados con simulaciones; falta probar Wompi en sandbox con llaves reales) |

## 3. Requerimientos funcionales
| Req. | Estado | Implementación | Evidencia |
|---|---|---|---|
| **RF-01** Vista con prompt y botón de envío | ✅ | `static/app.html`, `js/app.js` (composer) | Recorrido en navegador |
| **RF-02** POST a API REST de IA y mostrar la respuesta | 🟡 | `ai/AiClient` con tres proveedores (`GeminiClient`, y `OpenAiCompatibleClient` para OpenAI y Ollama; `docs/IA.md`), `ConsultaController.ask`; respuesta renderizada con Markdown seguro en `app.js` | `ApiFlowTest` y `OllamaProviderTest` (con IA simulada) y un servidor de IA local en el navegador. **La llamada real a Gemini requiere tu clave:** se valida con la carpeta 0 de Postman. |
| **RF-03** Contexto individual por consulta | ✅ | `ConsultaService.answer` reenvía hasta 20 mensajes del caso | `PlanQuotaTest.laConversacionReenviaElContextoDelCasoYOtraConversacionNo` |
| **RF-04** Guardar, listar y ver historial | ✅ | `ConsultaController` (`/api/conversaciones`) | `ApiFlowTest.flujoCompleto…` |
| **RF-05** Documentos con RAG (Plan Avanzado) | 🟡 | `DocumentoService`, `KnowledgeService` (BM25), importación y administración en `/admin.html`, exportación a PDF/Word | `KnowledgeExportTest`, `ApiFlowTest` (Básico recibe 403). **El contenido jurídico lo carga y revisa el administrador:** en producción la base empieza vacía. La búsqueda es léxica (BM25), no por embeddings. |
| **RF-06** Registro con nombre, institución, credenciales y datos de pago | 🟡 | `AuthController.register`, `AuthService`; consentimiento Ley 1581 | `AuthSecurityTest.registroExigeAceptarTerminos…` · Los datos de pago **no se capturan en el registro por diseño (RNF-03)**: los ingresa el usuario en el checkout de Wompi. |
| **RF-07** Autenticación con credenciales | ✅ | `AuthService.login` (mensaje uniforme, bloqueo tras 5 fallos) | `ApiFlowTest.registroYLogin…`, `AuthSecurityTest.cincoIntentosFallidos…` |
| **RF-08** Matriz de permisos y roles (RBAC) | ✅ | Roles `USER`/`ADMIN` (`SecurityConfig`), permisos por plan (RAG, cupo); el rol se lee de la BD en cada petición | `ApiFlowTest.usuarioNormalNoAccedeAlPanelAdmin`, `AuthSecurityTest.cambioDeRolSurteEfectoInmediato…`, `PlanQuotaTest.suscripcionSoloMuestraPagosPropios…`, `KnowledgeExportTest.importarRechazaBinarios…` |
| **RF-09** Sesión íntegra y tokens | ✅ | `JwtService` (access de 15 min), `RefreshTokenService` (rotativo, cookie HttpOnly) | `AuthSecurityTest` (refresh, logout, token manipulado, cambio de contraseña) |
| **RF-10** Identidad visual de pizarrón, botones verdes y logo | ✅ | `css/tiza.css`, `css/landing.css`, `DESIGN.md`, logo en `img/` | Recorrido en navegador (escritorio y móvil) |
| **RF-11** Conservar la distribución (consulta central, envío, historial) | ✅ | `app.html` (panel de historial, consulta central, botón de envío) | Recorrido en navegador |
| **RF-12** Planes Básico ($20.000) y Avanzado ($100.000) | ✅ | Tabla `plans` (V3), editable en `/admin.html`; cupo mensual (100 y 400) | `PlanQuotaTest` |
| **RF-13** Pasarela de terceros que confirma por API | 🟡 | `payment/WompiClient`, `PagoService`, webhook firmado | `WompiPaymentTest` (firma, monto, idempotencia, dueño del pago) y `scripts/wompi-webhook-smoke.ps1` contra la app. **Falta probar con Wompi sandbox real** (`docs/WOMPI.md`). |
| **RF-14** Cifrado antes de persistir (consultas, soportes, imágenes) | ✅ | `security/CryptoService` (AES-256-GCM, clave por usuario, con rotación de clave: `ReencryptionService`, `docs/ROTACION_CLAVE.md`), `AttachmentService` | `CryptoServiceTest`, `KeyRotationTest`, `AttachmentTest.pdfAdjuntoViaja…SeGuardaCifrado` (comprueba que la BD no contiene nombre ni contenido en claro) |
| **RF-15** Descifrado bajo demanda solo para el dueño | ✅ | `ConsultaService.detail`, `AttachmentService.download` | `ApiFlowTest` (aislamiento), `AttachmentTest.soloElDuenoPuedeVer…` |

## 4. Requerimientos no funcionales
| Req. | Estado | Implementación | Evidencia |
|---|---|---|---|
| **RNF-01** Sin contraseñas en texto plano | ✅ | BCrypt (costo 12) + política (10+ caracteres, no comunes, límite de 72 bytes) | `AuthSecurityTest.registroExigeAceptarTerminosYContrasenaFuerte` |
| **RNF-02** Estándar de autenticación | 🟡 | **Nivel intermedio:** JWT firmado de vida corta, refresh rotativo en cookie HttpOnly, sesiones por dispositivo con cierre inmediato y verificación en dos pasos (TOTP) obligatoria para administradores en producción. Además **OAuth 2.0 / OpenID Connect con Auth0** (código de autorización + PKCE, `OidcService`): ver `docs/AUTENTICACION.md`. | `AuthSecurityTest`, `SessionsTest`, `TwoFactorTest`, `TotpTest` (vectores del RFC 6238), `OidcTest` |
| **RNF-03** Sin datos de tarjeta/bancarios | ✅ | `Payment` guarda solo referencia e id de transacción; el pago ocurre en Wompi | `WompiPaymentTest` |
| **RNF-04** Aislamiento entre usuarios y datos de menores | ✅ | Toda consulta filtra por propietario; adjuntos y pagos igual; ocultamiento de correos/números antes de enviar a la IA (`ai/Anonymizer`) | `ApiFlowTest`, `AttachmentTest`, `PlanQuotaTest` |
| **RNF-05** API REST en JSON | ✅ | `web/*Controller` | Colección de Postman (36 peticiones verificadas contra la app) |
| **RNF-06** MVC y sin código espagueti | ✅ | Capas `model` / `repository` (un archivo por interfaz) / `service` / `web` (un controlador por área); DTO agrupados en `service/Dto.java`; sin microservicios innecesarios | Estructura del código |
| **RNF-07** Costo cero en herramientas | 🟡 | Librerías gratuitas: Spring Boot, Flyway Community, jjwt, PDFBox (Apache 2.0), OpenPDF, Jakarta Mail, H2/PostgreSQL. **Hay una ruta de costo cero para la IA:** Ollama en servidor propio (`docs/IA.md`). **Matices:** el plan gratuito de Google AI tiene límites y condiciones de datos; Wompi cobra comisión por transacción; el alojamiento en Railway no es gratuito de forma indefinida. | `pom.xml` |
| **RNF-08** Compatibilidad JDK/framework/IDE | ✅ | JDK 21 + Spring Boot 3.5.0 + Maven, probados juntos (`mvn test`). El documento menciona Boot 4.x como ejemplo; no se usó. | `mvn test` |

## 5. Validación práctica inicial (sección 6 del documento)
| Hito | Estado | Dónde |
|---|---|---|
| Postman: POST a la API de Google AI Studio | ✅ (listo para ejecutar con tu clave) | `docs/postman/` carpeta "0. Hito inicial" |
| Vista HTML/JS mínima que consume el servicio con `fetch` | ✅ | `static/app.html` + `js/api.js` + `js/app.js` |
| Luego, seguridad y persistencia | ✅ | Capas de `security`, `service`, `repository` y migraciones |

## 6. Funciones adicionales (fuera del documento, por ser producto de mercado)
Regenerar respuestas, limitador de intentos compartido entre réplicas, antivirus de adjuntos (ClamAV + EICAR), alertas de errores por webhook, notificaciones Web Push y compartir nativo, búsqueda semántica opcional (embeddings) y pruebas E2E con accesibilidad (`docs/OPERACION.md`, `docs/PRUEBAS_E2E.md`), mejoras de interfaz (botón Detener, recorrido de primeros pasos, respuestas estructuradas con fuentes y nota legal, estado de la normativa, renombrar casos, contraseña visible con indicador de fortaleza, escala de tamaño fluida, navegación y búsqueda en el admin), fuentes visibles y valoración de cada respuesta, periodo de gracia y aviso de vencimiento por correo, panel de uso para el administrador, descarga de mis datos (Ley 1581), comprobante de pago, búsqueda en el historial y alertas de acceso nuevo (`ImprovementsTest`), apps móviles Android/iOS con Capacitor y PWA (`docs/MOVILES.md`), eliminación de cuenta (`AccountDeletionTest`), versión mínima de la app nativa (`AppVersionTest`), respuestas en tiempo real (streaming SSE, `StreamingTest`), tablas en las respuestas y en la exportación (`ExporterTablesTest`), auditoría de accesibilidad (`docs/ACCESIBILIDAD.md`), Dependabot, rotación de la clave de cifrado y verificación en dos pasos.

Landing pública, cupos y "Mi suscripción", verificación de correo y recuperar contraseña, adjuntos, exportación a PDF/Word,
bitácora de seguridad, despliegue (`Dockerfile`, `railway.json`, CI) y guías (`docs/`).

## 7. Pendientes conocidos
- Probar Wompi con llaves de sandbox y desplegar con PostgreSQL y correo reales.
- Cargar normativa real en la base de conocimiento y revisar términos y privacidad con un abogado.
- Probar OAuth/Auth0 contra un tenant real (hoy solo con un proveedor simulado) y análisis de virus en adjuntos.
- Probar con lector de pantalla (NVDA/VoiceOver), zoom 200 %/400 % y modo de alto contraste (`docs/ACCESIBILIDAD.md`).
- Probar la IA real de Gemini: hasta ahora solo se probó con un servidor de IA simulado.
