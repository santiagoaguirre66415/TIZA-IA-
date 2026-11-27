import { api, restoreSession, fmtDateTime, fmtCop } from "/js/api.js";

const $ = (id) => document.getElementById(id);

(async () => {
  const user = await restoreSession();
  if (!user) { location.href = "/acceso.html"; return; }
  const ref = new URLSearchParams(location.hash.slice(1)).get("ref");
  const sub = await api("/api/suscripcion");
  const p = sub.payments.find((x) => x.reference === ref && x.status === "PAID");
  if (!p) { $("state").textContent = "No encontramos un pago aprobado con esa referencia."; return; }
  $("state").hidden = true;
  $("rc-name").textContent = sub.user.name;
  $("rc-inst").textContent = sub.user.institution;
  $("rc-email").textContent = sub.user.email;
  $("rc-plan").textContent = p.planLabel;
  $("rc-amount").textContent = fmtCop(p.amountCop);
  $("rc-date").textContent = fmtDateTime(p.paidAt || p.createdAt);
  $("rc-ref").textContent = p.reference;
  $("receipt").hidden = false;
  $("rc-print").addEventListener("click", () => window.print());
})().catch((e) => { $("state").textContent = e.message; });