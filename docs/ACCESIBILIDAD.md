# Auditoría de accesibilidad – Tiza IA

**Estándar:** WCAG 2.1 AA · **Páginas:** inicio, acceso, aplicación (con conversación), suscripción, administración, 404.
**Método:** escáner de contraste propio sobre el DOM real (5 páginas), revisión de estructura (etiquetas, nombres, puntos de
referencia, encabezados, regiones `live`), revisión de teclado en el código y en el navegador. **No sustituye** una prueba con
lector de pantalla real (ver "Pendiente").

## Resumen
Se encontraron **11 problemas** (0 críticos, 6 mayores, 5 menores); **los 11 están corregidos**. Quedan pruebas manuales (abajo).

## Hallazgos y correcciones
### Perceptible
| # | Problema | Criterio | Gravedad | Corrección |
|---|---|---|---|---|
| 1 | El indicador de foco era dorado: sobre fondos claros daba ~2:1 (mínimo 3:1) | 1.4.11 / 2.4.7 | 🟡 Mayor | Foco verde pizarrón sobre fondos claros y dorado solo sobre fondos oscuros |
| 2 | Quién habla (usuario o Tiza IA) se distinguía solo por color y posición | 1.3.1 / 1.4.1 | 🟡 Mayor | Prefijo "Tú:" / "Tiza IA:" para lectores de pantalla en cada mensaje |
| 3 | La aplicación no tenía `<h1>` con una conversación abierta | 1.3.1 | 🟢 Menor | `<h1>` oculto visualmente "Consultas jurídicas" |
| 4 | El texto de ayuda de los campos (placeholder) quedaba en gris por defecto (~4:1) | 1.4.3 | 🟢 Menor | Color con 5:1 |
| 5 | Las tablas no tenían nombre ni alcance de cabeceras | 1.3.1 | 🟢 Menor | `<caption>` y `scope="col"`; tablas de las respuestas con `<th scope>` y región con foco |

### Operable
| # | Problema | Criterio | Gravedad | Corrección |
|---|---|---|---|---|
| 6 | En móvil el panel del historial cerrado seguía recibiendo foco del teclado (contenido invisible) | 2.4.3 / 2.1.1 | 🟡 Mayor | Oculto del teclado y de los lectores mientras está cerrado |
| 7 | Las pestañas "Ingresar / Crear cuenta" no seguían el patrón (sin flechas, sin paneles asociados) | 2.1.1 / 4.1.2 | 🟡 Mayor | `role="tabpanel"`, flechas ←/→/Inicio/Fin y tabulación solo en la pestaña activa |
| 8 | Sin enlace "Saltar al contenido" en la aplicación | 2.4.1 | 🟡 Mayor | Enlace "Saltar a la consulta" |
| 9 | Escape no cerraba el menú "Cuenta" ni devolvía el foco | 2.1.1 | 🟢 Menor | Escape cierra y devuelve el foco al botón |
| 10 | Controles pequeños (botones de 25–30 px) | 2.5.5 (referencia) | 🟡 Mayor | Mínimo 32 px con puntero fino y 44 px en pantallas táctiles |

### Robusto
| # | Problema | Criterio | Gravedad | Corrección |
|---|---|---|---|---|
| 11 | La región de la conversación se anunciaba entera al cambiar de caso y no indicaba el estado "generando" | 4.1.2 / 4.1.3 | 🟡 Mayor | `role="log"` con `aria-relevant="additions"`, `aria-busy` mientras llega la respuesta en streaming, `aria-current` en la conversación activa |

## Contraste de color (medido)
Resultado del escáner sobre el texto visible de las páginas revisadas: **0 incumplimientos** (mínimo 4,5:1 normal / 3:1 grande).
Pares principales de la marca:

| Elemento | Primer plano | Fondo | Razón | ¿Pasa? |
|---|---|---|---|---|
| Texto principal | `#2e2e2e` | `#f4eedc` | ≈ 11:1 | ✅ |
| Texto secundario | `#5b5b52` | `#f4eedc` | ≈ 6:1 | ✅ |
| Botón primario | `#ffffff` | `#117a5e` | 5,2:1 | ✅ |
| Texto sobre pizarrón | `#f4eedc` | `#0f3d2e` | ≈ 11:1 | ✅ |
| Foco (claro) | `#0f3d2e` | `#f4eedc` | ≈ 11:1 | ✅ |
| Foco (oscuro) | `#f2a93b` | `#0f3d2e` | ≈ 6:1 | ✅ |

*Límite del escáner:* los fondos con degradado se aproximan por su color base (la lámina de la landing y el pizarrón).

## Teclado
| Elemento | Tab | Enter / Espacio | Escape | Flechas |
|---|---|---|---|---|
| Enlace "Saltar a la consulta" | Primero | Salta al campo de consulta | — | — |
| Pestañas de acceso | Solo la activa | Activa | — | ←/→/Inicio/Fin cambian de pestaña |
| Menú "Cuenta" | Sí | Abre/cierra | Cierra y devuelve el foco | — |
| Diálogos (planes, contraseña, 2FA) | Foco atrapado dentro (nativo) | — | Cierra (salvo al mostrar los códigos de recuperación) | — |
| Panel del historial (móvil) | Solo cuando está abierto | Abre/cierra | Cierra | — |

## Lector de pantalla (esperado, por revisión del marcado)
| Elemento | Se anuncia como | Observación |
|---|---|---|
| Mensajes | "Tú: …" / "Tiza IA: …" dentro de una región "Conversación" | Durante la respuesta en streaming se espera al final (`aria-busy`) |
| Tabla de una respuesta | Región "Tabla" con cabeceras de columna | Se puede recorrer con el teclado |
| Estado del plan y avisos | Región con rol `alert` o `status` | Los errores de formularios usan `role="alert"` |

## Pendiente (requiere una persona)
1. **Probar con NVDA (Windows) y VoiceOver (iPhone/Mac)** el recorrido: registro → consulta → exportar → suscripción.
2. **Zoom al 200 % y 400 %** y texto agrandado en el sistema (el diseño es responsivo, pero no se probó en cada pantalla).
3. **Modo de alto contraste de Windows.**
4. Revisar los **contrastes sobre degradados** con una herramienta de muestreo de píxeles.

## Cobertura automática (se ejecuta en cada cambio)
Las pruebas E2E (`docs/PRUEBAS_E2E.md`) revisan con **axe-core** (WCAG 2.1 A y AA) la landing, el acceso, términos, privacidad, recuperar contraseña, la consulta y la cuenta; el **reflujo a 320 y 640 px**; el modo de **alto contraste** (`forced-colors`) y el **movimiento reducido**. Los estilos de alto contraste están al final de `tiza.css`.

## Pruebas manuales que siguen pendientes (no se pueden automatizar)
Una revisión automática detecta ~30–40 % de los problemas. Falta que una persona haga lo siguiente y anote los hallazgos:
1. **NVDA + Firefox/Chrome (Windows)** o **VoiceOver + Safari (Mac/iPhone)**:
   - Registrarse, ingresar y recuperar la contraseña solo con el teclado y el lector (¿se anuncian los errores y las pestañas?).
   - Hacer una consulta: ¿se anuncia "Analizando…", la respuesta completa al terminar (sin leer cada trozo), el botón Detener y los botones de valoración (`aria-pressed`)?
   - Abrir y cerrar los diálogos (planes, eliminar cuenta, 2FA): el foco entra, se queda dentro y vuelve al cerrar.
   - Recorrer las tablas (pagos, usuarios) y los menús.
2. **Zoom real al 200 % y 400 %** en un navegador de escritorio y en un teléfono: el contenido se reorganiza y no se pierde nada.
3. **Modo de alto contraste real de Windows** y modo oscuro del sistema.
4. **Texto grande del sistema** (Android/iOS) en la app nativa.
Cada hallazgo se registra con la página, el lector usado y qué se esperaba oír.