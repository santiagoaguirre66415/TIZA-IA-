import { api, restoreSession, logout, toast, fmtDate, fmtDateTime, fmtCop } from "/js/api.js";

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


/* ---------- Seguridad: verificación en dos pasos ---------- */
let tfaOn = false;
let recoveryCodes = [];

function renderTwoFactor(enabled) {
  tfaOn = enabled;
  const pill = $("tfa-pill");
  pill.textContent = enabled ? "Activada" : "Desactivada";
  pill.classList.toggle("on", enabled);
  const btn = $("btn-tfa");
  btn.hidden = false;
  btn.textContent = enabled ? "Desactivar" : "Activar";
  btn.classList.toggle("outline", enabled);
}

$("btn-tfa").addEventListener("click", async () => {
  if (tfaOn) { $("tfa-off-form").reset(); $("tfa-off-msg").textContent = ""; $("tfa-off-dialog").showModal(); return; }
  try {
    const setup = await api("/api/auth/2fa/setup", { method: "POST" });
    $("tfa-qr").src = setup.qr;
    $("tfa-secret").textContent = setup.secret.replace(/(.{4})/g, "$1 ").trim();
    $("tfa-step-1").hidden = false;
    $("tfa-step-2").hidden = true;
    $("tfa-enable-form").reset();
    $("tfa-enable-msg").textContent = "";
    $("tfa-dialog").showModal();
    $("tfa-enable-code").focus();
  } catch (e) { toast(e.message); }
});

$("tfa-enable-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const msg = $("tfa-enable-msg");
  msg.className = "msg"; msg.textContent = "";
  try {
    const res = await api("/api/auth/2fa/enable", { method: "POST", body: { code: $("tfa-enable-code").value } });
    recoveryCodes = res.codes;
    const ul = $("tfa-codes");
    ul.innerHTML = "";
    for (const c of recoveryCodes) { const li = document.createElement("li"); li.textContent = c; ul.append(li); }
    $("tfa-step-1").hidden = true;
    $("tfa-step-2").hidden = false;
    $("tfa-dialog-title").textContent = "Guarda tus códigos de recuperación";
    renderTwoFactor(true);
  } catch (err) { msg.className = "msg error"; msg.textContent = err.message; }
});

$("tfa-copy").addEventListener("click", async () => {
  try { await navigator.clipboard.writeText(recoveryCodes.join("\n")); toast("Códigos copiados"); } catch { toast("No se pudo copiar. Selecciónalos y cópialos a mano."); }
});
$("tfa-download").addEventListener("click", () => {
  const blob = new Blob(["Códigos de recuperación de Tiza IA\nCada código sirve una sola vez.\n\n" + recoveryCodes.join("\n") + "\n"], { type: "text/plain" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob); a.download = "codigos-recuperacion-tiza-ia.txt";
  document.body.append(a); a.click(); a.remove();
});
// Esc no debe cerrar el diálogo mientras se muestran los códigos: son la única vez que se ven
$("tfa-dialog").addEventListener("cancel", (e) => { if (!$("tfa-step-2").hidden) { e.preventDefault(); toast("Guarda tus códigos y pulsa «Ya los guardé»."); } });
$("tfa-done").addEventListener("click", () => { recoveryCodes = []; $("tfa-codes").innerHTML = ""; $("tfa-dialog").close(); toast("Verificación en dos pasos activada"); });

$("tfa-off-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const msg = $("tfa-off-msg");
  msg.className = "msg"; msg.textContent = "";
  try {
    await api("/api/auth/2fa/disable", { method: "POST", body: { password: $("tfa-off-password").value, code: $("tfa-off-code").value } });
    $("tfa-off-dialog").close();
    renderTwoFactor(false);
    toast("Verificación en dos pasos desactivada");
  } catch (err) { msg.className = "msg error"; msg.textContent = err.message; }
});

/* ---------- Seguridad: sesiones activas ---------- */
async function loadSessions() {
  const list = await api("/api/auth/sessions");
  const ul = $("sessions");
  ul.innerHTML = "";
  $("btn-close-others").hidden = list.length < 2;
  for (const s of list) {
    const li = document.createElement("li");
    const info = document.createElement("div");
    const name = document.createElement("strong");
    name.textContent = s.device;
    info.append(name);
    if (s.current) { const pill = document.createElement("span"); pill.className = "status-pill on"; pill.textContent = "Esta sesión"; info.append(" ", pill); }
    const meta = document.createElement("div");
    meta.className = "meta";
    meta.textContent = `${s.ip || "IP desconocida"} · abierta el ${fmtDateTime(s.startedAt)} · última actividad ${fmtDateTime(s.lastSeenAt)}`;
    info.append(meta);
    const btn = document.createElement("button");
    btn.type = "button"; btn.className = "btn small outline";
    btn.textContent = s.current ? "Cerrar sesión" : "Cerrar";
    btn.setAttribute("aria-label", `${s.current ? "Cerrar esta sesión" : "Cerrar la sesión de"} ${s.device}`);
    btn.addEventListener("click", async () => {
      if (s.current) return logout();
      try { await api(`/api/auth/sessions/${encodeURIComponent(s.id)}`, { method: "DELETE" }); toast("Sesión cerrada"); loadSessions(); }
      catch (e) { toast(e.message); }
    });
    li.append(info, btn);
    ul.append(li);
  }
}
$("btn-close-others").addEventListener("click", async () => {
  if (!confirm("¿Cerrar la sesión en todos los demás dispositivos?")) return;
  try { const r = await api("/api/auth/sessions", { method: "DELETE" }); toast(`Se cerraron ${r.closed} sesión(es)`); loadSessions(); }
  catch (e) { toast(e.message); }
});
document.querySelectorAll("dialog [data-close]").forEach((b) => b.addEventListener("click", () => b.closest("dialog").close()));

(async () => {
  const user = await restoreSession();
  if (!user) { location.href = "/acceso.html"; return; }
  const sub = await api("/api/suscripcion");
  renderSubscription(sub);
  renderTwoFactor(sub.user.twoFactorEnabled);
  await loadSessions();
  $("btn-renew").addEventListener("click", () => openPlans(sub.user).catch((e) => toast(e.message)));
})().catch((e) => toast(e.message));
