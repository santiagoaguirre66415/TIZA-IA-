# Apps para Play Store y App Store (y PWA)

## Cómo está resuelto
Una **sola base de código**. La app web (esta misma) es la fuente de verdad y las apps nativas son un envoltorio fino
hecho con **Capacitor** (carpeta `mobile/`) que abre la web publicada del cliente en una pantalla nativa.

| Capa | Dónde vive | Cómo se actualiza |
|---|---|---|
| Interfaz, lógica, IA, pagos, planes | Servidor (Railway) | **Al instante** para todos los usuarios, sin pasar por las tiendas |
| Envoltorio nativo (icono, splash, permisos, versión) | `mobile/android`, `mobile/ios` | Publicando una versión nueva en la tienda |
| PWA (instalable desde el navegador) | `static/manifest.webmanifest`, `static/sw.js` | Al instante |

**Escalable** en el sentido de que una sola base sirve a web, Android, iOS y PWA, y el backend crece detrás (ver sección 6).
**Actualizable** porque lo que cambia casi siempre (la web) no depende de la revisión de las tiendas. Si hay que forzar que
los usuarios actualicen el envoltorio, se sube `TIZA_APP_ANDROID_MIN` / `TIZA_APP_IOS_MIN` y las apps más viejas muestran un
aviso con el enlace a la tienda (`/api/app/version`, `js/pwa.js`).

## 1. Lo que ya está hecho
- PWA: manifest, iconos (any y maskable), service worker "red primero" que **no toca `/api`**, página sin conexión.
- Eliminar cuenta dentro de la app (`/cuenta.html`, `DELETE /api/me`): **exigido por Apple y Google**.
- Proyectos nativos generados: `mobile/android` (compila: `gradlew assembleDebug`) y `mobile/ios` (necesita un Mac o el CI).
- Iconos y pantalla de inicio generados desde el logo (`mobile/assets`).
- Versión mínima exigible a las apps nativas.

## 2. Decisiones que debe tomar el cliente ANTES de publicar
### a) Pagos dentro de las apps (la más importante)
Apple (guía 3.1.1) y Google Play exigen usar **su sistema de compras** (In-App Purchase / Play Billing) para vender
suscripciones o servicios digitales que se usan dentro de la app, y se quedan con **15 %–30 %**. Aquí se paga con **Wompi**
(tarjeta/PSE), que las tiendas **no aceptan** para este caso: una app que cobra un plan con Wompi dentro de la app puede ser
rechazada. Opciones:
1. **Recomendada para empezar:** las apps no venden nada. Se entra con una cuenta que ya tiene plan y **el plan se compra
   en la web**. En la app no se muestran botones de compra ni se enlaza a pagar (Apple lo restringe fuera de EE. UU.).
   Ojo: debe quedar claro en la ficha de la tienda y funcionar la revisión con una cuenta de prueba con plan activo.
2. Integrar **In-App Purchase y Play Billing** (RevenueCat o plugin propio) con validación de recibos en el servidor.
   Es un trabajo aparte, con comisión y precios por tienda.
Mientras no se decida, **no publiques con el botón "Ver planes" visible en las apps** (hoy abre el diálogo de planes y Wompi).

### b) Apple pide más que un sitio web empaquetado (guía 4.2)
Una app que solo muestra una web puede ser rechazada por "funcionalidad mínima". Se mitiga con valor nativo real:
notificaciones push, compartir/exportar, biometría, vistas pensadas para móvil. Conviene agregar al menos una antes de enviar
a revisión, y explicar en las notas de revisión qué ofrece la app frente al sitio.

### c) Auth0 y Google dentro de la app
Google **bloquea** el inicio de sesión dentro de un WebView embebido ("disallowed_useragent"). "Continuar con Auth0" con
usuario y contraseña funciona; el **login social de Google a través de Auth0 no**. Si el cliente lo quiere, el flujo debe abrirse
en el navegador del sistema y volver con un enlace profundo (*deep link*); no está implementado. Alternativa: no activar login
social de Google en Auth0 para las apps.

### d) Identificadores y propiedad
- `appId` = `co.tizaia.app` (en `mobile/capacitor.config.js`). **No se puede cambiar tras publicar**: el cliente debe aprobarlo ahora.
- Las cuentas de desarrollador son **del cliente**: Apple Developer Program (≈99 USD/año) y Google Play Console (≈25 USD, una vez).
- Los iconos salen de un original de 170 px ampliado: **pide al diseñador un icono de 1024×1024** y vuelve a ejecutar `npm run assets`.

## 3. Preparar y probar (Android)
```powershell
cd mobile
$env:TIZA_APP_URL = "https://app.dominio-del-cliente.com"    # emulador contra tu PC: http://10.0.2.2:8080
npx cap sync android
cd android
.\gradlew.bat assembleDebug            # APK de prueba en app\build\outputs\apk\debug
```
Para publicar: crear el *keystore* del cliente, `.\gradlew.bat bundleRelease` y subir el `.aab` a Play Console (el keystore
y su contraseña van en el gestor de contraseñas del cliente: si se pierde no se puede actualizar la app).

## 4. Preparar y probar (iOS)
Requiere un **Mac con Xcode** (o el flujo de CI de `.github/workflows/mobile.yml`).
```bash
cd mobile
export TIZA_APP_URL="https://app.dominio-del-cliente.com"
npx cap sync ios
npx cap open ios        # en Xcode: elegir el equipo del cliente y Product > Archive
```
Subir con Xcode/Transporter a App Store Connect y enviar a revisión por TestFlight.

## 5. Requisitos de las fichas de las tiendas (el cliente los completa)
- **Política de privacidad pública** (`/privacidad.html`) y, en Play, el formulario de *Seguridad de los datos*; en Apple, las *etiquetas de privacidad*.
- Declarar que se tratan **datos de menores de forma indirecta** y el uso de IA de terceros (Google Gemini).
- Capturas, descripción, categoría, clasificación de edad y una **cuenta de prueba con plan activo** para el revisor.
- Eliminación de cuenta: ya existe en la app; Google además pide una **URL web** para solicitarla (`/cuenta.html` sirve si el usuario puede iniciar sesión).

## 6. Escalar el servidor
- Las sesiones y los datos están en PostgreSQL, así que se pueden usar varias réplicas de la app en Railway.
- El límite de intentos usa la base de datos compartida por defecto (`TIZA_RATE_LIMIT_STORE=db`). Si se configura como
  `memory`, solo es apropiado para una instancia; con varias réplicas el límite efectivo se multiplica. Si la base de datos
  falla usando el almacén compartido, las peticiones limitadas se rechazan temporalmente en vez de pasar a contadores locales.
- Aumenta la memoria/CPU del servicio antes de añadir réplicas; la IA externa (Gemini) es el cuello de botella real y tiene cuotas por proyecto.
- Activa copias de seguridad y monitoreo (`DESPLIEGUE.md`).
