import { api, session, toast, fmtDate, fmtCop } from "/js/api.js";

const $ = (id) => document.getElementById(id);
let me = null;
let currentId = null;

/* ---------- Utilidades de render ---------- */
function escapeHtml(s) {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}
// Formato mínimo y seguro: se escapa TODO el HTML antes de aplicar negrita y saltos de línea.
function fmt(text) {
  return escapeHtml(text).replace(/\*\*(.+?)\*\*/g, "<strong>$1</strong>").replace(/\n/g, "<br>");
}
function addBubble(kind, text, extra = "") {
  $("welcome")?.remove();
  const div = document.createElement("div");
  div.className = `bubble ${kind} ${extra}`.trim();
  if (kind === "user") div.textContent = text;
  else div.innerHTML = fmt(text);
  $("messages").append(div);
  $("messages").scrollTop = $("messages").scrollHeight;
  return div;
}
function resetChat() {
  currentId = null;
  $("messages").innerHTML = "";
  const w = document.createElement("div");
  w.className = "welcome";
  w.id = "welcome";
  w.innerHTML = `<img src="/img/icono.png" alt=""><h1>Nueva consulta</h1><p>Escribe tu pregunta. Cada consulta conserva su propio contexto.</p>`;
  $("messages").append(w);
  markCurrent();
}

/* ---------- Usuario y plan ---------- */
function renderUser() {
  const badge = $("plan-badge");
  if (me.planActive) {
    badge.textContent = `${me.planLabel} · vence ${fmtDate(me.planExpiresAt)}`;
    badge.className = "badge active";
  } else {
    badge.textContent = "Sin plan activo";
    badge.className = "badge";
  }
  $("banner").hidden = me.planActive;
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
    open.className = "open";
    open.type = "button";
    open.dataset.id = c.id;
    open.textContent = c.title;
    open.title = c.title;
    open.addEventListener("click", () => openConversation(c.id));
    const del = document.createElement("button");
    del.className = "del";
    del.type = "button";
    del.setAttribute("aria-label", "Eliminar conversación");
    del.textContent = "×";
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
    $("messages").innerHTML = "";
    conv.messages.forEach((m) => addBubble(m.author === "USER" ? "user" : "model", m.text));
    markCurrent();
  } catch (e) {
    toast(e.message);
  }
}

/* ---------- Consultas ---------- */
$("composer").addEventListener("submit", async (e) => {
  e.preventDefault();
  const text = $("prompt").value.trim();
  if (!text) return;
  $("prompt").value = "";
  $("send").disabled = true;
  addBubble("user", text);
  const pending = addBubble("model", "Analizando tu consulta…", "thinking");
  try {
    const res = await api("/api/consultas", { method: "POST", body: { conversationId: currentId, prompt: text } });
    pending.remove();
    addBubble("model", res.answer);
    currentId = res.conversationId;
    loadHistory();
  } catch (err) {
    pending.remove();
    addBubble("model", err.message, "error");
    if (err.status === 402) openPlans();
  } finally {
    $("send").disabled = false;
    $("prompt").focus();
  }
});
$("prompt").addEventListener("keydown", (e) => {
  if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); $("composer").requestSubmit(); }
});
$("btn-new").addEventListener("click", resetChat);

/* ---------- Planes y pagos ---------- */
async function openPlans() {
  const plans = await api("/api/planes");
  const box = $("plans");
  box.innerHTML = "";
  for (const p of plans) {
    const card = document.createElement("article");
    card.className = "plan";
    const features = p.rag
      ? ["Consultas con IA jurídica", "Base de conocimiento anonimizada (RAG)", "Generación de resoluciones y documentos"]
      : ["Consultas con agentes de IA estándar", "Historial cifrado de tus casos"];
    card.innerHTML = `<h3>${escapeHtml(p.label)}</h3><p class="price">${fmtCop(p.priceCop)}<small> / mes</small></p><ul>${features.map((f) => `<li>${f}</li>`).join("")}</ul>`;
    const btn = document.createElement("button");
    btn.className = "btn";
    btn.type = "button";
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
$("btn-doc").addEventListener("click", () => {
  $("doc-msg").textContent = "";
  $("doc-dialog").showModal();
});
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
$("btn-logout").addEventListener("click", () => { session.clear(); location.href = "/index.html"; });

/* ---------- Inicio ---------- */
async function init() {
  if (!session.get()) { location.href = "/index.html"; return; }
  me = await api("/api/me");

  // Retorno desde la pasarela de pagos: se confirma contra el servidor, no contra la URL.
  const params = new URLSearchParams(location.search);
  if (params.get("pago") === "ok" && params.get("session_id")) {
    try {
      me = await api("/api/pagos/confirmar", { method: "POST", body: { sessionId: params.get("session_id") } });
      toast("¡Pago confirmado! Tu plan está activo.");
    } catch (e) { toast(e.message); }
  } else if (params.get("pago") === "simulado-ok") {
    toast("¡Pago simulado confirmado! Tu plan está activo.");
  } else if (params.get("pago") === "cancelado") {
    toast("Pago cancelado.");
  }
  if (params.has("pago")) history.replaceState(null, "", "/app.html");

  renderUser();
  await loadHistory();
}
init().catch((e) => toast(e.message));
