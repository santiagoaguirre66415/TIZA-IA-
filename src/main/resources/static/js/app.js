import { api, restoreSession, logout, toast, fmtDate, fmtCop } from "/js/api.js";

const $ = (id) => document.getElementById(id);
let me = null;
let currentId = null;

const ICON = {
  trash: '<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M10 11v6M14 11v6M6 7l1 12a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2l1-12M9 7V4h6v3"/></svg>',
  check: '<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>',
  chat: '<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.4A8 8 0 1 1 21 12z"/></svg>',
};

/* ---------- Formato seguro ---------- */
function escapeHtml(s) {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}
function inline(s) { return s.replace(/\*\*(.+?)\*\*/g, "<strong>$1</strong>").replace(/`([^`]+)`/g, "<code>$1</code>"); }

/** Markdown mínimo (títulos, listas, negrita). Todo el HTML se escapa antes de aplicar formato. */
function md(text) {
  const blocks = escapeHtml(text.trim()).split(/\n{2,}/);
  return blocks.map((block) => {
    const lines = block.split("\n");
    if (lines.every((l) => /^\s*[-*•]\s+/.test(l))) {
      return "<ul>" + lines.map((l) => `<li>${inline(l.replace(/^\s*[-*•]\s+/, ""))}</li>`).join("") + "</ul>";
    }
    if (lines.every((l) => /^\s*\d+[.)]\s+/.test(l))) {
      return "<ol>" + lines.map((l) => `<li>${inline(l.replace(/^\s*\d+[.)]\s+/, ""))}</li>`).join("") + "</ol>";
    }
    if (/^#{1,4}\s+/.test(lines[0])) {
      const head = `<h4>${inline(lines[0].replace(/^#{1,4}\s+/, ""))}</h4>`;
      return head + (lines.length > 1 ? `<p>${inline(lines.slice(1).join("<br>"))}</p>` : "");
    }
    return `<p>${inline(lines.join("<br>"))}</p>`;
  }).join("");
}

/* ---------- Render de mensajes ---------- */
function clearThread() { $("thread").innerHTML = ""; }
function addMessage(kind, text, extra = "") {
  document.getElementById("hero")?.remove();
  const row = document.createElement("div");
  row.className = `row ${kind} ${extra}`.trim();
  if (kind === "model") {
    const av = document.createElement("img");
    av.className = "avatar"; av.src = "/img/icono.png"; av.alt = "";
    row.append(av);
  }
  const bubble = document.createElement("div");
  bubble.className = "bubble";
  if (kind === "user") bubble.textContent = text;
  else if (extra.includes("thinking")) bubble.innerHTML = 'Analizando tu consulta<span class="dots"></span>';
  else if (extra.includes("error")) bubble.textContent = text;
  else bubble.innerHTML = md(text);
  row.append(bubble);
  $("thread").append(row);
  $("messages").scrollTop = $("messages").scrollHeight;
  return row;
}

const SUGGESTIONS = [
  "¿Cuál es el debido proceso para sancionar a un estudiante por una falta grave?",
  "¿Qué debe contener la ruta de atención de la Ley 1620 ante un caso de acoso escolar?",
  "¿Puedo compartir información de un menor con otro padre de familia?",
  "¿Cómo debo responder un derecho de petición enviado a la institución?",
];

function renderHero() {
  const wrap = document.createElement("div");
  wrap.id = "hero";
  wrap.innerHTML = `
    <section class="hero">
      <img src="/img/icono.png" alt="">
      <p class="eyebrow">Asesoría legal educativa</p>
      <h1>Orientación legal para una educación más segura</h1>
      <p>Consulta sobre convivencia escolar, debido proceso, manual de convivencia y protección de menores. Cada caso conserva su propio contexto.</p>
    </section>
    <section class="suggest">
      <h2>Prueba preguntando</h2>
      <div class="chips"></div>
    </section>`;
  const chips = wrap.querySelector(".chips");
  for (const s of SUGGESTIONS) {
    const b = document.createElement("button");
    b.type = "button"; b.className = "chip";
    b.innerHTML = ICON.chat;
    b.append(document.createTextNode(s));
    b.addEventListener("click", () => { $("prompt").value = s; autosize(); $("prompt").focus(); });
    chips.append(b);
  }
  return wrap;
}
function resetChat() {
  currentId = null;
  clearThread();
  $("thread").append(renderHero());
  markCurrent();
}

/* ---------- Usuario y plan ---------- */
function renderUser() {
  const badge = $("plan-badge");
  const left = me.quota - me.used;
  if (me.planActive) {
    badge.textContent = `${me.planLabel} · ${me.used}/${me.quota} consultas · vence ${fmtDate(me.planExpiresAt)}`;
    badge.classList.add("active");
  } else {
    badge.textContent = "Sin plan activo";
    badge.classList.remove("active");
  }
  // Aviso: sin plan, cupo agotado o quedan pocas consultas (10 % o menos).
  let text = "";
  if (!me.planActive) text = "Necesitas un plan activo para realizar consultas.";
  else if (left <= 0) text = "Agotaste las consultas de tu plan en este periodo. Renueva para seguir consultando.";
  else if (left <= Math.ceil(me.quota * 0.1)) text = `Te quedan ${left} ${left === 1 ? "consulta" : "consultas"} en este periodo.`;
  $("banner-text").textContent = text;
  $("banner").hidden = !text;
  $("link-admin").hidden = me.role !== "ADMIN";
}

/* ---------- Historial ---------- */
async function loadHistory() {
  const items = await api("/api/conversaciones");
  const ul = $("history");
  ul.innerHTML = "";
  $("history-empty").hidden = items.length > 0;
  for (const c of items) {
    const li = document.createElement("li");
    const open = document.createElement("button");
    open.className = "open"; open.type = "button"; open.dataset.id = c.id;
    open.textContent = c.title; open.title = c.title;
    open.addEventListener("click", () => openConversation(c.id));
    const del = document.createElement("button");
    del.className = "del"; del.type = "button";
    del.setAttribute("aria-label", "Eliminar conversación");
    del.innerHTML = ICON.trash;
    del.addEventListener("click", async () => {
      if (!confirm("¿Eliminar esta conversación? No se puede deshacer.")) return;
      await api(`/api/conversaciones/${c.id}`, { method: "DELETE" });
      if (currentId === c.id) resetChat();
      loadHistory();
    });
    li.append(open, del);
    ul.append(li);
  }
  markCurrent();
}
function markCurrent() {
  document.querySelectorAll("#history .open").forEach((b) => b.classList.toggle("current", Number(b.dataset.id) === currentId));
}
async function openConversation(id) {
  try {
    const conv = await api(`/api/conversaciones/${id}`);
    currentId = conv.id;
    clearThread();
    conv.messages.forEach((m) => addMessage(m.author === "USER" ? "user" : "model", m.text));
    markCurrent();
  } catch (e) { toast(e.message); }
}

/* ---------- Consultas ---------- */
function autosize() {
  const t = $("prompt");
  t.style.height = "auto";
  t.style.height = Math.min(t.scrollHeight, 200) + "px";
}
$("prompt").addEventListener("input", autosize);
$("prompt").addEventListener("keydown", (e) => {
  if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); $("composer").requestSubmit(); }
});
$("composer").addEventListener("submit", async (e) => {
  e.preventDefault();
  const text = $("prompt").value.trim();
  if (!text) return;
  $("prompt").value = "";
  autosize();
  $("send").disabled = true;
  addMessage("user", text);
  const pending = addMessage("model", "", "thinking");
  try {
    const res = await api("/api/consultas", { method: "POST", body: { conversationId: currentId, prompt: text } });
    pending.remove();
    addMessage("model", res.answer);
    currentId = res.conversationId;
    me.used += 1;
    renderUser();
    loadHistory();
  } catch (err) {
    pending.remove();
    addMessage("model", err.message, "error");
    if (err.status === 402) { api("/api/me").then((u) => { me = u; renderUser(); }).catch(() => {}); openPlans(); }
  } finally {
    $("send").disabled = false;
    $("prompt").focus();
  }
});
$("btn-new").addEventListener("click", resetChat);

/* ---------- Planes y pagos ---------- */
async function openPlans() {
  const plans = await api("/api/planes");
  const box = $("plans");
  box.innerHTML = "";
  for (const p of plans) {
    const features = p.rag
      ? [`${p.quota} consultas o documentos al mes`, "Base de conocimiento jurídica anonimizada (RAG)", "Generación de resoluciones y documentos"]
      : [`${p.quota} consultas al mes`, "Historial cifrado de tus casos", "Contexto propio por cada caso"];
    const card = document.createElement("article");
    card.className = "plan" + (p.rag ? " featured" : "");
    card.innerHTML =
      (p.rag ? '<span class="tag">Incluye RAG</span>' : '<span class="tag soft">Esencial</span>') +
      `<h3>${escapeHtml(p.label)}</h3>` +
      `<p class="price">${fmtCop(p.priceCop)}<small> / mes</small></p>` +
      `<ul>${features.map((f) => `<li>${ICON.check}<span>${f}</span></li>`).join("")}</ul>`;
    const btn = document.createElement("button");
    btn.className = "btn"; btn.type = "button";
    btn.textContent = me.planActive && me.plan === p.plan ? "Renovar" : "Contratar";
    btn.addEventListener("click", async () => {
      btn.disabled = true;
      try {
        const res = await api("/api/pagos/checkout", { method: "POST", body: { plan: p.plan } });
        location.href = res.checkoutUrl;
      } catch (e) { toast(e.message); btn.disabled = false; }
    });
    card.append(btn);
    box.append(card);
  }
  $("plans-dialog").showModal();
}
$("btn-plans").addEventListener("click", openPlans);
$("banner-plans").addEventListener("click", openPlans);

/* ---------- Documentos (Plan Avanzado) ---------- */
function openDoc() { $("account-menu").open = false; $("doc-msg").textContent = ""; $("doc-dialog").showModal(); }
$("btn-doc").addEventListener("click", openDoc);
$("btn-doc-m").addEventListener("click", openDoc);
// El menú de cuenta se cierra al elegir una opción o al hacer clic fuera.
$("account-menu").addEventListener("click", (e) => { if (e.target.closest(".menu-list .btn")) $("account-menu").open = false; });
document.addEventListener("click", (e) => { if (!e.target.closest("#account-menu")) $("account-menu").open = false; });
$("doc-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const msg = $("doc-msg");
  msg.className = "msg";
  msg.textContent = "Generando documento… puede tardar unos segundos.";
  $("doc-submit").disabled = true;
  try {
    const res = await api("/api/documentos", { method: "POST", body: { tipo: $("doc-tipo").value, hechos: $("doc-hechos").value } });
    $("doc-dialog").close();
    $("doc-hechos").value = "";
    me.used += 1;
    renderUser();
    await loadHistory();
    openConversation(res.conversationId);
  } catch (err) {
    msg.className = "msg error";
    msg.textContent = err.message;
  } finally {
    $("doc-submit").disabled = false;
  }
});

document.querySelectorAll("dialog [data-close]").forEach((b) => b.addEventListener("click", () => b.closest("dialog").close()));
$("btn-logout").addEventListener("click", logout);

/* ---------- Historial como panel en móvil ---------- */
function toggleSidebar(open) {
  $("sidebar").classList.toggle("open", open);
  $("btn-history").setAttribute("aria-expanded", String(open));
}
$("btn-history").addEventListener("click", () => toggleSidebar(!$("sidebar").classList.contains("open")));
document.addEventListener("keydown", (e) => { if (e.key === "Escape") toggleSidebar(false); });
$("sidebar").addEventListener("click", (e) => { if (e.target.closest("button.open, #btn-new")) toggleSidebar(false); });
$("messages").addEventListener("click", () => toggleSidebar(false));

/* ---------- Cambio de contraseña ---------- */
$("btn-account").addEventListener("click", () => { $("pwd-msg").textContent = ""; $("pwd-form").reset(); $("pwd-dialog").showModal(); });
$("pwd-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const msg = $("pwd-msg");
  msg.className = "msg";
  msg.textContent = "";
  try {
    await api("/api/auth/password", { method: "POST",
      body: { currentPassword: $("pwd-current").value, newPassword: $("pwd-new").value } });
    $("pwd-dialog").close();
    toast("Contraseña actualizada. Se cerraron tus otras sesiones.");
  } catch (err) {
    msg.className = "msg error";
    msg.textContent = err.message;
  }
});

/* ---------- Retorno de la pasarela ---------- */
/** Wompi vuelve con ?id=<transacción>. Se verifica en el servidor (nunca se confía en la URL) y, si sigue pendiente, se reintenta. */
async function confirmPayment(id) {
  for (let attempt = 0; attempt < 6; attempt++) {
    try {
      const res = await api("/api/pagos/confirmar", { method: "POST", body: { transactionId: id } });
      me = res.user;
      if (res.status === "PAID") { toast("¡Pago confirmado! Tu plan está activo."); return; }
      if (res.status === "DECLINED") { toast("El pago no fue aprobado. Puedes intentarlo de nuevo."); return; }
    } catch (e) {
      if (e.status === 404) { toast(e.message); return; }
    }
    if (attempt === 0) toast("Estamos confirmando tu pago con el banco…");
    await new Promise((r) => setTimeout(r, 4000));
  }
  toast("Tu pago sigue en proceso. Se activará automáticamente cuando el banco lo confirme.");
}

/* ---------- Inicio ---------- */
async function init() {
  me = await restoreSession();
  if (!me) { location.href = "/acceso.html"; return; }

  const params = new URLSearchParams(location.search);
  const txId = params.get("id");
  const pago = params.get("pago");
  if (txId) await confirmPayment(txId);
  else if (pago === "cancelado") toast("Pago cancelado.");
  if (txId || pago) history.replaceState(null, "", "/app.html");

  renderUser();
  resetChat();
  await loadHistory();
}
init().catch((e) => toast(e.message));
