# Tiza.ia – Sistema de diseño

**Dirección:** "aula moderna". El pizarrón verde es la *estructura* (cabecera, panel de acceso, bienvenida) y el
papel marfil es donde se *lee* (conversación, formularios). Un texto jurídico largo se lee mejor sobre claro;
el verde da identidad y jerarquía. Sin degradados morados, sin vidrio esmerilado, sin emojis como iconos.

Fuentes de la marca: lámina conceptual de Tiza.ia (paleta y tipografías) y logotipo (verde y destellos dorados).

## Color (token → valor → rol)
| Token | Valor | Rol |
|---|---|---|
| `--bosque` | `#0f3d2e` | Pizarrón: cabecera, panel de acceso, tarjeta de bienvenida, mensaje del usuario |
| `--bosque-900` | `#0a2b20` | Sombras y fondos más profundos |
| `--verde` | `#117a5e` | Acción primaria: botones (texto blanco, contraste 5.2:1) |
| `--verde-700` | `#0d6149` | Hover de botones |
| `--salvia` | `#5e8067` | Detalles secundarios, iconos |
| `--marfil` | `#f4eedc` | Fondo de página y texto sobre pizarrón |
| `--papel` | `#fbf8ee` | Superficies: respuestas, composer, diálogos |
| `--linea` | `#e0d8bd` | Bordes y separadores |
| `--carbon` | `#2e2e2e` | Texto principal |
| `--carbon-suave` | `#5b5b52` | Texto secundario (6:1 sobre marfil) |
| `--dorado` | `#f2a93b` | Único acento: foco, etiquetas, destellos. Nunca como fondo de texto |
| `--error` / `--error-bg` | `#b3261e` / `#fdecea` | Errores |

## Tipografía
- Títulos: **Poppins** 600 / 700. Cuerpo: **DM Sans** 400 / 500 / 700 (las de la lámina de marca).
- Escala: 12 · 14 · 16 · 18 · 22 · 32 · 44 px. Cuerpo 16 px; texto de respuestas 17 px / 1.7; líneas ≤ 70 caracteres.

## Espacio, forma y profundidad
- Escala de 4 px (4, 8, 12, 16, 24, 32, 48). Contenido de lectura: 820 px de ancho máximo.
- Radios: 8 (controles) · 12 (tarjetas) · 20 (paneles grandes). Una sola sombra suave tintada de verde.

## Componentes
- **Botón primario:** verde + blanco, radio 10, hover más oscuro, foco con anillo dorado. **Secundario:** contorno.
- **Mensaje usuario:** pizarrón + marfil, alineado a la derecha. **Respuesta:** papel con borde y avatar del logo.
- **Composer:** tarjeta papel con campo que crece y botón "Enviar"; la repisa de tiza es el borde inferior de la cabecera.
- **Acceso:** pantalla dividida (pizarrón con mensaje de marca + formulario sobre marfil).
- **Iconos:** SVG de trazo (1.75 px), un solo estilo.
