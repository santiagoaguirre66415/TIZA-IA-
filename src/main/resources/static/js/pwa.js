// Registra el service worker (instalable y con página sin conexión). Si el navegador no lo soporta, no pasa nada.
if ("serviceWorker" in navigator && (location.protocol === "https:" || location.hostname === "localhost")) {
  window.addEventListener("load", () => { navigator.serviceWorker.register("/sw.js").catch(() => {}); });
}

// App nativa (Capacitor): si el servidor exige una versión mínima mayor que la instalada, se pide actualizar desde la tienda.
const cap = window.Capacitor;
if (cap && typeof cap.isNativePlatform === "function" && cap.isNativePlatform()) checkNativeVersion();

function older(a, b) { // ¿a < b? ("1.2.0" < "1.10.0")
  const x = String(a).split(".").map(Number), y = String(b).split(".").map(Number);
  for (let i = 0; i < Math.max(x.length, y.length); i++) { const d = (x[i] || 0) - (y[i] || 0); if (d !== 0) return d < 0; }
  return false;
}

async function checkNativeVersion() {
  try {
    const info = await cap.Plugins.App.getInfo();
    const cfg = await (await fetch("/api/app/version")).json();
    const need = cfg[cap.getPlatform()];
    if (!need || !need.min || !older(info.version, need.min)) return;
    const box = document.createElement("div");
    box.className = "update-wall";
    box.setAttribute("role", "alertdialog");
    box.setAttribute("aria-label", "Actualización necesaria");
    const h = document.createElement("h2"); h.textContent = "Actualiza Tiza.ia";
    const p = document.createElement("p"); p.textContent = "Hay una versión nueva de la app. Actualízala para seguir usándola.";
    box.append(h, p);
    if (need.url) { const a = document.createElement("a"); a.className = "btn"; a.href = need.url; a.textContent = "Actualizar"; box.append(a); }
    document.body.append(box);
  } catch { /* sin puente nativo: se ignora */ }
}