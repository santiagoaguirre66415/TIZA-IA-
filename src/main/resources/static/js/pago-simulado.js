import { restoreSession } from "/js/api.js";

const params = new URLSearchParams(location.search);
const id = params.get("id");
const msg = document.getElementById("msg");

document.getElementById("detalle").textContent = "Plan: " + (params.get("plan") || "—");

// Imita el retorno de Wompi: vuelve a la app con ?id=<transacción>; la app la verifica en el servidor.
restoreSession().then((u) => { if (!u || !id) location.href = "/acceso.html"; });
document.getElementById("pagar").addEventListener("click", () => { location.href = "/app.html?id=" + encodeURIComponent(id); });
document.getElementById("cancelar").addEventListener("click", () => { msg.textContent = ""; location.href = "/app.html?pago=cancelado"; });
