# Pruebas de extremo a extremo (navegador real)

Están en `e2e/` y usan **Playwright** (gratuito) con Chromium. Arrancan la aplicación empaquetada con una base en memoria y una **IA falsa** (`e2e/fake-gemini.js`), así que no necesitan claves ni cuentas.

## Qué comprueban (31 pruebas)
- **Flujos:** la landing lleva a crear cuenta; un registro nuevo ve los primeros pasos; contraseña visible y fortaleza; error de login sin revelar si el correo existe; consulta con streaming con respuesta estructurada, valoración, **regenerar**, renombrar y búsqueda en el historial; el botón **Detener**; descargar mis datos; eliminar la cuenta.
- **Accesibilidad (axe-core, WCAG 2.1 A y AA):** 7 páginas sin problemas graves. Ya encontró y se corrigieron dos fallos reales (contraste de los pasos pendientes y el nombre accesible de "Cerrar sesión").
- **Reflujo a 320 y 640 px** (equivale a zoom 400 % y 200 % en 1280 px): ninguna página se desborda.
- **Preferencias del sistema:** alto contraste (`forced-colors`) y movimiento reducido.

## Ejecutarlas
```powershell
mvn -DskipTests package           # genera target/tiza-ia-*.jar
cd e2e
npm ci
npx playwright install chromium   # solo la primera vez (~120 MB)
npx playwright test               # o: npm run test:headed para verlas
npm run report                    # reporte HTML si algo falló
```
Si una ejecución anterior dejó un servidor vivo, libera los puertos 8092 y 9099.

## En CI
`.github/workflows/e2e.yml` las corre en cada push y pull request y guarda el reporte si algo falla.

## Notas de diseño
- El token de renovación de Tiza.ia **rota en cada uso** y reutilizar uno viejo cierra la sesión (detección de robo). Por eso cada archivo de pruebas comparte **un solo navegador** con su sesión (`tests/helpers.js`) en lugar de recargarla del disco en cada prueba.
- Límite de registro: 5 por IP cada 10 minutos. La preparación crea 3 usuarios y una prueba registra otro.