import { api, apiUpload, restoreSession, toast, fmtDate, fmtDateTime } from "/js/api.js";

const tbody = document.getElementById("users");
const auditBody = document.getElementById("audit");

function cell(content) {
  const td = document.createElement("td");
  if (content instanceof Node) td.append(content);
  else td.textContent = content;
  return td;
}

function row(u, myId) {
  const tr = document.createElement("tr");
  if (!u.enabled) tr.className = "off";

  const roleSel = document.createElement("select");
  roleSel.setAttribute("aria-label", "Rol de " + u.name);
  for (const r of ["USER", "ADMIN"]) roleSel.add(new Option(r, r, false, r === u.role));
  roleSel.disabled = u.id === myId;
  roleSel.addEventListener("change", async () => {
    try { await api(`/api/admin/usuarios/${u.id}/rol`, { method: "PUT", body: { role: roleSel.value } }); toast("Rol actualizado"); }
    catch (e) { toast(e.message); roleSel.value = u.role; }
  });

  const planSel = document.createElement("select");
  planSel.setAttribute("aria-label", "Plan para " + u.name);
  for (const p of ["NINGUNO", "BASICO", "AVANZADO"]) planSel.add(new Option(p, p, false, p === u.plan));
  const days = document.createElement("input");
  days.type = "number"; days.min = 1; days.max = 3650; days.value = 30;
  days.setAttribute("aria-label", "Días de vigencia");
  const apply = document.createElement("button");
  apply.className = "btn small"; apply.type = "button"; apply.textContent = "Aplicar";
  apply.addEventListener("click", async () => {
    try {
      await api(`/api/admin/usuarios/${u.id}/plan`, { method: "PUT", body: { plan: planSel.value, days: Number(days.value) } });
      toast("Plan actualizado");
      load();
    } catch (e) { toast(e.message); }
  });
  const assign = document.createElement("div");
  assign.style.cssText = "display:flex;gap:.3rem;align-items:center";
  assign.append(planSel, days, apply);

  const toggle = document.createElement("button");
  toggle.className = "btn small outline"; toggle.type = "button";
  toggle.textContent = u.enabled ? "Desactivar" : "Activar";
  toggle.disabled = u.id === myId;
  toggle.addEventListener("click", async () => {
    if (u.enabled && !confirm(`¿Desactivar la cuenta de ${u.name}? Perderá el acceso de inmediato.`)) return;
    try {
      await api(`/api/admin/usuarios/${u.id}/estado`, { method: "PUT", body: { enabled: !u.enabled } });
      toast(u.enabled ? "Cuenta desactivada" : "Cuenta activada");
      load();
    } catch (e) { toast(e.message); }
  });

  tr.append(cell(u.name), cell(u.institution), cell(u.email), cell(roleSel),
    cell(u.planActive ? u.plan : "—"), cell(fmtDate(u.planExpiresAt)), cell(assign), cell(toggle));
  return tr;
}

const plansBody = document.getElementById("plans");
const kbBody = document.getElementById("kb");
const kbMsg = document.getElementById("kb-msg");

function kbRow(k) {
  const tr = document.createElement("tr");
  const active = document.createElement("input");
  active.type = "checkbox"; active.checked = k.active; active.style.width = "auto";
  active.setAttribute("aria-label", `Activo: ${k.title}`);
  active.addEventListener("change", async () => {
    try {
      const full = await api(`/api/admin/conocimiento/${k.id}`);
      await api(`/api/admin/conocimiento/${k.id}`, { method: "PUT", body: { ...full, active: active.checked } });
      toast(active.checked ? "Fragmento activado" : "Fragmento desactivado");
    } catch (e) { toast(e.message); active.checked = !active.checked; }
  });
  const del = document.createElement("button");
  del.className = "btn small outline"; del.type = "button"; del.textContent = "Eliminar";
  del.addEventListener("click", async () => {
    if (!confirm(`¿Eliminar "${k.title}" de la base de conocimiento?`)) return;
    try { await api(`/api/admin/conocimiento/${k.id}`, { method: "DELETE" }); load(); } catch (e) { toast(e.message); }
  });
  tr.append(cell(k.title), cell(k.source || "—"), cell(String(k.length)), cell(active), cell(del));
  return tr;
}

document.getElementById("kb-import").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = e.target.querySelector("button");
  btn.disabled = true;
  kbMsg.className = "msg"; kbMsg.textContent = "Importando…";
  const form = new FormData();
  form.append("file", document.getElementById("kb-file").files[0]);
  form.append("title", document.getElementById("kb-title").value);
  form.append("source", document.getElementById("kb-source").value);
  try {
    const res = await apiUpload("/api/admin/conocimiento/importar", form);
    kbMsg.className = "msg ok"; kbMsg.textContent = `Listo: se crearon ${res.created} fragmento(s).`;
    e.target.reset();
    load();
  } catch (err) { kbMsg.className = "msg error"; kbMsg.textContent = err.message; }
  btn.disabled = false;
});

document.getElementById("kb-add").addEventListener("submit", async (e) => {
  e.preventDefault();
  kbMsg.className = "msg"; kbMsg.textContent = "";
  try {
    await api("/api/admin/conocimiento", { method: "POST", body: {
      title: document.getElementById("kb-add-title").value, source: document.getElementById("kb-add-source").value,
      content: document.getElementById("kb-add-content").value, keywords: "", active: true } });
    kbMsg.className = "msg ok"; kbMsg.textContent = "Fragmento agregado.";
    e.target.reset();
    load();
  } catch (err) { kbMsg.className = "msg error"; kbMsg.textContent = err.message; }
});

function planRow(p) {
  const tr = document.createElement("tr");
  const field = (type, value, label, attrs = {}) => {
    const i = document.createElement("input");
    i.type = type; i.setAttribute("aria-label", `${label} (${p.code})`);
    if (type === "checkbox") i.checked = value; else i.value = value;
    Object.assign(i, attrs);
    return i;
  };
  const label = field("text", p.label, "Nombre", { maxLength: 60 });
  const price = field("number", p.priceCop, "Precio", { min: 1000, step: 1000 });
  const quota = field("number", p.quota, "Cupo mensual", { min: 1 });
  const rag = field("checkbox", p.rag, "Incluye documentos");
  const active = field("checkbox", p.active, "A la venta");
  for (const i of [price, quota]) i.style.width = "8rem";
  for (const i of [rag, active]) i.style.width = "auto";

  const save = document.createElement("button");
  save.className = "btn small"; save.type = "button"; save.textContent = "Guardar";
  save.addEventListener("click", async () => {
    try {
      await api(`/api/admin/planes/${p.code}`, { method: "PUT", body: {
        label: label.value, priceCop: Number(price.value), quota: Number(quota.value), rag: rag.checked, active: active.checked } });
      toast("Plan actualizado");
    } catch (e) { toast(e.message); }
  });
  tr.append(cell(p.code), cell(label), cell(price), cell(quota), cell(rag), cell(active), cell(save));
  return tr;
}

/* ---------- Cifrado de datos (rotación de clave) ---------- */
let cryptoTimer = null;
async function loadCrypto() {
  const s = await api("/api/admin/cifrado");
  document.getElementById("crypto-current").textContent = `k${s.currentKeyId}`;
  document.getElementById("crypto-known").textContent = s.knownKeyIds.map((k) => `k${k}`).join(", ");
  const total = Object.values(s.pending).reduce((a, b) => a + b, 0);
  document.getElementById("crypto-pending").textContent = total === 0 ? "Nada: todo está con la clave actual"
    : Object.entries(s.pending).filter(([, n]) => n > 0).map(([t, n]) => `${t}: ${n}`).join(" · ");
  document.getElementById("crypto-state").textContent = s.running ? "En curso…"
    : s.finishedAt ? `Terminó ${fmtDateTime(s.finishedAt)}${s.failed ? ` · ${s.failed} dato(s) ilegibles (revisa los registros del servidor)` : ""}` : "Sin ejecutar";
  document.getElementById("btn-rotate").disabled = s.running;
  clearTimeout(cryptoTimer);
  if (s.running) cryptoTimer = setTimeout(() => loadCrypto().catch(() => {}), 2000);
}
document.getElementById("btn-rotate").addEventListener("click", async () => {
  if (!confirm("Se volverán a cifrar los datos antiguos con la clave actual. Es seguro y se puede repetir. ¿Continuar?")) return;
  try { await api("/api/admin/cifrado/rotar", { method: "POST" }); toast("Migración iniciada"); loadCrypto(); } catch (e) { toast(e.message); }
});
async function loadUsage() {
  const u = await api("/api/admin/uso");
  const set = (id, t) => { document.getElementById(id).textContent = t; };
  set("u-queries", String(u.queriesLast30Days));
  set("u-active", String(u.activeUsersLast30Days));
  set("u-total", String(u.usersTotal));
  const plans = Object.entries(u.activePlans);
  set("u-plans", plans.length ? plans.map(([n, c]) => `${n}: ${c}`).join(" · ") : "Ninguno");
  const rated = u.helpful + u.notHelpful;
  set("u-fb", rated ? `${u.helpful} me sirvió · ${u.notHelpful} no me sirvió (${Math.round((u.helpful / rated) * 100)} % positivas)` : "Sin valoraciones todavía");
  const body = document.getElementById("u-days");
  body.innerHTML = "";
  const max = Math.max(1, ...u.daily.map((d) => d.count));
  for (const d of u.daily) {
    const tr = document.createElement("tr");
    const bar = document.createElement("div");
    bar.className = "usage-bar"; bar.style.width = Math.round((d.count / max) * 100) + "%";
    const td = document.createElement("td"); td.append(bar);
    tr.append(cell(d.date), cell(String(d.count)), td);
    body.append(tr);
  }
}
/* ---------- Usuarios: búsqueda y "mostrar más" ---------- */
const PAGE = 25;
let usersAll = [], adminId = null, shown = PAGE;
function renderUsers() {
  const q = document.getElementById("user-filter").value.trim().toLowerCase();
  const list = q ? usersAll.filter((u) => [u.name, u.institution, u.email].some((v) => (v || "").toLowerCase().includes(q))) : usersAll;
  tbody.innerHTML = "";
  list.slice(0, shown).forEach((u) => tbody.append(row(u, adminId)));
  document.getElementById("user-count").textContent = list.length === 0 ? "Ningún usuario coincide." : `Mostrando ${Math.min(shown, list.length)} de ${list.length}`;
  document.getElementById("users-more").hidden = list.length <= shown;
}
document.getElementById("user-filter").addEventListener("input", () => { shown = PAGE; renderUsers(); });
document.getElementById("users-more").addEventListener("click", () => { shown += PAGE; renderUsers(); });
let idxTimer = null;
async function loadIndex() {
  const st = await api("/api/admin/conocimiento/indexado");
  document.getElementById("idx-tools").hidden = !st.enabled;
  if (!st.enabled) return;
  document.getElementById("idx-status").textContent = st.running ? "Indexando…"
    : `Búsqueda por significado (${st.model}): ${st.indexed} de ${st.total} fragmentos indexados.`;
  document.getElementById("btn-index").disabled = st.running;
  clearTimeout(idxTimer);
  if (st.running) idxTimer = setTimeout(() => loadIndex().catch(() => {}), 2000);
}
document.getElementById("btn-index").addEventListener("click", async () => {
  try { await api("/api/admin/conocimiento/indexar", { method: "POST" }); toast("Indexación iniciada"); setTimeout(() => loadIndex().catch(() => {}), 500); } catch (e) { toast(e.message); }
});
async function load() {
  const me = await api("/api/me");
  const [users, events, plans, kb] = await Promise.all([api("/api/admin/usuarios"), api("/api/admin/auditoria"),
    api("/api/admin/planes"), api("/api/admin/conocimiento")]);
  loadCrypto().catch(() => {});
  loadUsage().catch(() => {});
  loadIndex().catch(() => {});
  kbBody.innerHTML = "";
  kb.forEach((k) => kbBody.append(kbRow(k)));
  plansBody.innerHTML = "";
  plans.forEach((p) => plansBody.append(planRow(p)));
  usersAll = users;
  adminId = me.id;
  shown = PAGE;
  renderUsers();
  auditBody.innerHTML = "";
  for (const e of events) {
    const tr = document.createElement("tr");
    tr.append(cell(fmtDateTime(e.createdAt)), cell(e.action), cell(e.actorId ?? "—"), cell(e.detail ?? ""), cell(e.ip ?? ""));
    auditBody.append(tr);
  }
}

restoreSession().then((u) => {
  if (!u) { location.href = "/acceso.html"; return; }
  return load();
}).catch((e) => {
  if (e.status === 403 && /dos pasos/i.test(e.message)) {
    // El panel exige la verificación en dos pasos: se explica y se lleva al usuario a activarla (no se le expulsa).
    const box = document.createElement("div");
    box.className = "banner";
    box.setAttribute("role", "alert");
    const span = document.createElement("span");
    span.textContent = "Para usar la administración debes activar la verificación en dos pasos.";
    const link = document.createElement("a");
    link.className = "btn small"; link.href = "/cuenta.html#seguridad"; link.textContent = "Activarla ahora";
    box.append(span, link);
    document.querySelector("main.page").prepend(box);
    document.querySelectorAll("main.page > :not(.banner)").forEach((el) => (el.hidden = true));
    return;
  }
  toast(e.message);
  setTimeout(() => (location.href = "/app.html"), 1500);
});
