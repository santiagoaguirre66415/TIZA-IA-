import { fmtCop } from "/js/api.js";

// Los precios se leen de la API para que haya una sola fuente de verdad (el enum Plan del servidor).
// Si falla, quedan los valores escritos en el HTML.
fetch("/api/planes")
  .then((r) => (r.ok ? r.json() : []))
  .then((plans) => {
    for (const p of plans) {
      const el = document.querySelector(`[data-price="${p.plan}"]`);
      if (el) el.textContent = fmtCop(p.priceCop);
      const q = document.querySelector(`[data-quota="${p.plan}"]`);
      if (q) q.textContent = p.quota;
    }
  })
  .catch(() => { /* se mantienen los precios del HTML */ });
