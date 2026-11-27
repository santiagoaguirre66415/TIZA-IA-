// Configuracion de Capacitor. Modo "web remota": la app nativa abre la web publicada (la misma que se usa en el
// navegador). Asi los cambios de interfaz y de logica llegan a todos al instante, sin republicar en las tiendas, y la
// sesion (cookie HttpOnly del mismo origen) funciona igual que en el navegador.
//
// Antes de `npx cap sync` define la direccion del servidor:
//   PowerShell:  $env:TIZA_APP_URL = "https://app.dominio-del-cliente.com"
//   Emulador Android contra tu PC:  $env:TIZA_APP_URL = "http://10.0.2.2:8080"
const url = process.env.TIZA_APP_URL || "https://CAMBIAR-DOMINIO-DEL-CLIENTE.example";
const host = new URL(url).hostname;
const extra = (process.env.TIZA_ALLOW_NAV || "").split(",").map((s) => s.trim()).filter(Boolean);

module.exports = {
  appId: "co.tizaia.app",          // ID unico de la app en las tiendas: NO se puede cambiar despues de publicar
  appName: "Tiza.ia",
  webDir: "www",
  server: {
    url,
    cleartext: url.startsWith("http://"),   // solo para desarrollo local
    // Dominios que la app puede abrir dentro de la pantalla (el resto se abre en el navegador del sistema):
    // el propio servidor, el login de Auth0 y el checkout de Wompi.
    allowNavigation: [host, "*.auth0.com", "checkout.wompi.co", "*.wompi.co", ...extra],
  },
  plugins: {
    SplashScreen: { launchShowDuration: 800, backgroundColor: "#0f3d2e", showSpinner: false },
    StatusBar: { style: "DARK", backgroundColor: "#0f3d2e" },
  },
  android: { allowMixedContent: false },
  ios: { contentInset: "automatic", backgroundColor: "#0f3d2e" },
};