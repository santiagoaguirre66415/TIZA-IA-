// Cliente REST. El access token (15 min) vive SOLO en memoria: no hay nada que robar de localStorage/sessionStorage.
// La sesión larga es una cookie HttpOnly (refresh token) que el JavaScript no puede leer; se renueva sola.
let accessToken = null;
let refreshing = null;
const HINT = "tiza_hint"; // solo indica "hubo sesión"; no es un secreto

export const session = {
  hasHint() { try { return localStorage.getItem(HINT) === "1"; } catch { return false; } },
  set(token) { accessToken = token; try { localStorage.setItem(HINT, "1"); } catch { /* sin almacenamiento */ } },
  clearLocal() { accessToken = null; try { localStorage.removeItem(HINT); } catch { /* nada */ } },
};

/** Pide un access token nuevo con la cookie de refresh. Devuelve el usuario o null si no hay sesión. */
export function restoreSession() {
  refreshing ??= fetch("/api/auth/refresh", { method: "POST", headers: { "X-Tiza-Client": "web" } })
    .then(async (res) => {
      if (!res.ok) { session.clearLocal(); return null; }
      const data = await res.json();
      session.set(data.token);
      return data.user;
    })
    .catch(() => null)
    .finally(() => { refreshing = null; });
  return refreshing;
}

export async function logout() {
  try { await fetch("/api/auth/logout", { method: "POST", headers: { "X-Tiza-Client": "web" } }); } catch { /* sin red */ }
  session.clearLocal();
  location.href = "/";
}

/** fetch con el token; si venció, lo renueva en silencio y repite la petición una vez. */
async function authed(path, init = {}, retry = true) {
  const headers = { ...(init.headers || {}) };
  if (accessToken) headers.Authorization = "Bearer " + accessToken;
  const res = await fetch(path, { ...init, headers });
  if (res.status === 401 && accessToken && retry && !path.startsWith("/api/auth/")) {
    if (await restoreSession()) return authed(path, init, false);
    location.href = "/acceso.html";
    throw new Error("Tu sesión expiró. Ingresa de nuevo.");
  }
  return res;
}

async function parse(res) {
  const data = res.status === 204 ? null : await res.json().catch(() => null);
  if (!res.ok) {
    const err = new Error((data && data.error) || "Error " + res.status);
    err.status = res.status;
    throw err;
  }
  return data;
}

export async function api(path, { method = "GET", body } = {}) {
  const res = await authed(path, {
    method,
    headers: { "Content-Type": "application/json" },
    body: body ? JSON.stringify(body) : undefined,
  });
  return parse(res);
}

/**
 * POST que devuelve Server-Sent Events (la respuesta de la IA por trozos). Se usa fetch y no EventSource porque este solo
 * admite GET y no puede enviar el token. Llama a onEvent(nombre, datos) por cada evento; si el servidor responde con un
 * error HTTP normal (402, 404...) lanza un Error con .status antes de empezar.
 */
export async function apiStream(path, body, onEvent, signal) {
  const res = await authed(path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body), signal });
  if (!res.ok) {
    const data = await res.json().catch(() => null);
    const err = new Error((data && data.error) || "Error " + res.status);
    err.status = res.status;
    throw err;
  }
  const reader = res.body.getReader();
  const decoder = new TextDecoder("utf-8");
  let buffer = "";
  const flush = (frame) => {
    let name = "message", data = "";
    for (const line of frame.split("\n")) {
      if (line.startsWith("event: ")) name = line.slice(7);
      else if (line.startsWith("data: ")) data += line.slice(6);
    }
    if (data) onEvent(name, JSON.parse(data));
  };
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    let i;
    while ((i = buffer.indexOf("\n\n")) >= 0) { flush(buffer.slice(0, i)); buffer = buffer.slice(i + 2); }
  }
  if (buffer.trim()) flush(buffer);
}
/** Subida multipart (el navegador pone el Content-Type con su boundary). */
export async function apiUpload(path, formData) {
  return parse(await authed(path, { method: "POST", body: formData }));
}

/** Descarga un archivo protegido (necesita el token, por eso no es un simple enlace). */
export async function downloadFile(path, fallbackName = "archivo") {
  const res = await authed(path);
  if (!res.ok) {
    const data = await res.json().catch(() => null);
    throw new Error((data && data.error) || "No se pudo descargar el archivo");
  }
  const cd = res.headers.get("Content-Disposition") || "";
  const star = /filename\*=UTF-8''([^;]+)/i.exec(cd);
  const plain = /filename="?([^";]+)"?/i.exec(cd);
  const name = star ? decodeURIComponent(star[1]) : plain ? plain[1] : fallbackName;
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement("a");
  a.href = url; a.download = name;
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}

export function toast(text) {
  const el = document.createElement("div");
  el.className = "toast";
  el.setAttribute("role", "status");
  el.textContent = text;
  document.body.append(el);
  setTimeout(() => el.remove(), 4000);
}

export const fmtDate = (iso) => (iso ? new Date(iso).toLocaleDateString("es-CO") : "—");
export const fmtDateTime = (iso) => (iso ? new Date(iso).toLocaleString("es-CO") : "—");
export const fmtCop = (n) => new Intl.NumberFormat("es-CO", { style: "currency", currency: "COP", maximumFractionDigits: 0 }).format(n);
export const fmtSize = (b) => (b < 1024 * 1024 ? Math.max(1, Math.round(b / 1024)) + " KB" : (b / 1024 / 1024).toFixed(1) + " MB");
