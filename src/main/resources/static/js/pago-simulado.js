import { api, session } from "/js/api.js";

const params = new URLSearchParams(location.search);
const sessionId = params.get("session");
const msg = document.getElementById("msg");

if (!session.get() || !sessionId) location.href = "/index.html";
document.getElementById("detalle").textContent = "Plan: " + (params.get("plan") || "—");

document.getElementById("pagar").addEventListener("click", async (e) => {
  e.target.disabled = true;
  try {
    await api("/api/pagos/confirmar", { method: "POST", body: { sessionId } });
    location.href = "/app.html?pago=simulado-ok";
  } catch (err) {
    msg.className = "msg error";
    msg.textContent = err.message;
    e.target.disabled = false;
  }
});
document.getElementById("cancelar").addEventListener("click", () => (location.href = "/app.html?pago=cancelado"));
