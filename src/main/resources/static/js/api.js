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
  location.href = "/index.html";
}

export async function api(path, { method = "GET", body, retry = true } = {}) {
  const headers = { "Content-Type": "application/json" };
  if (accessToken) headers.Authorization = "Bearer " + accessToken;

  const res = await fetch(path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const data = res.status === 204 ? null : await res.json().catch(() => null);

  // Access token vencido: se renueva en silencio y se repite la petición una vez.
  if (res.status === 401 && accessToken && retry && !path.startsWith("/api/auth/")) {
    if (await restoreSession()) return api(path, { method, body, retry: false });
    location.href = "/index.html";
    throw new Error("Tu sesión expiró. Ingresa de nuevo.");
  }
  if (!res.ok) {
    const err = new Error((data && data.error) || "Error " + res.status);
    err.status = res.status;
    throw err;
  }
  return data;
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
