/* Service worker de Tiza.ia. Objetivo: que la app se instale y abra aunque no haya red, SIN servir nunca contenido viejo
   cuando hay conexión. Estrategia: red primero y, si falla, la copia guardada. La API (/api/*) NO se toca: ni se guarda
   ni se intercepta, así las consultas, la sesión y los pagos siempre van al servidor. Para forzar una actualización de
   la copia guardada, sube VERSION. */
const VERSION = "tiza-v4";
const SHELL = ["/offline.html", "/css/tiza.css", "/img/icono.png", "/img/pwa-192.png"];

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(VERSION).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (e) => {
  e.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== VERSION).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()));
});

self.addEventListener("fetch", (e) => {
  const req = e.request;
  const url = new URL(req.url);
  if (req.method !== "GET" || url.origin !== location.origin) return;
  if (url.pathname.startsWith("/api/") || url.pathname.startsWith("/actuator/") || url.pathname === "/sw.js") return;

  e.respondWith(
    fetch(req).then((res) => {
      if (res.ok && res.type === "basic") { const copy = res.clone(); caches.open(VERSION).then((c) => c.put(req, copy)); }
      return res;
    }).catch(async () => {
      const cached = await caches.match(req);
      if (cached) return cached;
      if (req.mode === "navigate") return caches.match("/offline.html");
      return Response.error();
    }));
});
/* Notificaciones Web Push (aviso de vencimiento del plan, etc.). El servidor las firma con VAPID y las cifra. */
self.addEventListener("push", (e) => {
  let d = {};
  try { d = e.data ? e.data.json() : {}; } catch { d = {}; }
  e.waitUntil(self.registration.showNotification(d.title || "Tiza IA", {
    body: d.body || "",
    icon: "/img/pwa-192.png",
    badge: "/img/pwa-192.png",
    data: { url: typeof d.url === "string" && /^\/(?!\/)/.test(d.url) ? d.url : "/app.html" }, // solo rutas del propio sitio ("//otro" no)
  }));
});

self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  const url = e.notification.data?.url || "/app.html";
  e.waitUntil(self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((list) => {
    for (const c of list) if (new URL(c.url).pathname === url && "focus" in c) return c.focus();
    return self.clients.openWindow(url);
  }));
});
