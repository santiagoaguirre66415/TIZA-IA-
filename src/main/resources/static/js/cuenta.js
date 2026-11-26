import { api, restoreSession, toast, fmtDate, fmtDateTime, fmtCop } from "/js/api.js";

const $ = (id) => document.getElementById(id);
const STATUS = { PAID: "Pagado", PENDING: "Pendiente", DECLINED: "Rechazado" };

function cell(text) { const td = document.createElement("td"); td.textContent = text; return td; }

function renderSubscription(sub) {
  const u = sub.user;
  $("plan-title").textContent = u.planActive ? u.planLabel : "Sin plan activo";
  $("plan-meta").textContent = u.planActive
    ? `Vence el ${fmtDate(u.planExpiresAt)}. No se renueva solo.`
    : "Elige un plan para empezar a consultar.";
  $("btn-renew").textContent = u.planActive ? "Renovar o cambiar de plan" : "Elegir un plan";

  $("usage").hidden = !u.planActive;
  if (u.planActive) {
    const pct = Math.min(100, Math.round((u.used / u.quota) * 100));
    $("usage-text").textContent = `${u.used} de ${u.quota} consultas usadas en este periodo`;
    $("bar").setAttribute("aria-valuemax", String(u.quota));
    $("bar").setAttribute("aria-valuenow", String(u.used));
    $("bar-fill").style.width = pct + "%";
    $("bar").classList.toggle("warn", pct >= 90);
  }

  const body = $("payments");
  body.innerHTML = "";
  $("payments-empty").hidden = sub.payments.length > 0;
  for (const p of sub.payments) {
    const tr = document.createElement("tr");
    tr.append(cell(fmtDateTime(p.paidAt || p.createdAt)), cell(p.planLabel), cell(fmtCop(p.amountCop)),
      cell(STATUS[p.status] || p.status), cell(p.reference));
    body.append(tr);
  }
}

async function openPlans(current) {
  const plans = await api("/api/planes");
  const box = $("plans");
  box.innerHTML = "";
  for (const p of plans) {
    const card = document.createElement("article");
    card.className = "plan" + (p.rag ? " featured" : "");
    const title = document.createElement("h3"); title.textContent = p.label;
    const price = document.createElement("p"); price.className = "price";
    price.textContent = fmtCop(p.priceCop);
    const small = document.createElement("small"); small.textContent = " / mes"; price.append(small);
    const quota = document.createElement("p"); quota.className = "hint";
    quota.textContent = `${p.quota} consultas al mes${p.rag ? " · incluye generación de documentos" : ""}`;
    const btn = document.createElement("button");
    btn.className = "btn"; btn.type = "button";
    btn.textContent = current.planActive && current.plan === p.plan ? "Renovar" : "Contratar";
    btn.addEventListener("click", async () => {
      btn.disabled = true;
      try {
        const res = await api("/api/pagos/checkout", { method: "POST", body: { plan: p.plan } });
        location.href = res.checkoutUrl;
      } catch (e) { toast(e.message); btn.disabled = false; }
    });
    card.append(title, price, quota, btn);
    box.append(card);
  }
  $("plans-dialog").showModal();
}

document.querySelectorAll("dialog [data-close]").forEach((b) => b.addEventListener("click", () => b.closest("dialog").close()));

(async () => {
  const user = await restoreSession();
  if (!user) { location.href = "/acceso.html"; return; }
  const sub = await api("/api/suscripcion");
  renderSubscription(sub);
  $("btn-renew").addEventListener("click", () => openPlans(sub.user).catch((e) => toast(e.message)));
})().catch((e) => toast(e.message));
