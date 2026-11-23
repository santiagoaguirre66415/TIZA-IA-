// Cliente REST mínimo. El token JWT vive en sessionStorage (se borra al cerrar la pestaña).
const KEY = "tiza_token";

export const session = {
  get() { try { return sessionStorage.getItem(KEY); } catch { return null; } },
  set(t) { try { sessionStorage.setItem(KEY, t); } catch { /* sin almacenamiento */ } },
  clear() { try { sessionStorage.removeItem(KEY); } catch { /* nada */ } },
};

export async function api(path, { method = "GET", body } = {}) {
  const headers = { "Content-Type": "application/json" };
  const token = session.get();
  if (token) headers.Authorization = "Bearer " + token;

  const res = await fetch(path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const data = res.status === 204 ? null : await res.json().catch(() => null);

  if (res.status === 401 && token) {
    session.clear();
    location.href = "/index.html";
    throw new Error("Sesión expirada");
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
export const fmtCop = (n) => new Intl.NumberFormat("es-CO", { style: "currency", currency: "COP", maximumFractionDigits: 0 }).format(n);
