import { api, apiStream, apiUpload, downloadFile, restoreSession, logout, toast, fmtDate, fmtCop, fmtSize } from "/js/api.js";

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

/** Markdown mínimo (títulos, listas, tablas, negrita). Todo el HTML se escapa antes de aplicar formato. */
const TABLE_SEP = /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/;
const isTableStart = (lines, i) => /^\s*\|/.test(lines[i]) && i + 1 < lines.length && TABLE_SEP.test(lines[i + 1]);
const rowCells = (line) => { let s = line.trim(); if (s.startsWith("|")) s = s.slice(1); if (s.endsWith("|")) s = s.slice(0, -1); return s.split("|").map((c) => c.trim()); };

function renderTable(lines, start) {
  const head = rowCells(lines[start]);
  const align = rowCells(lines[start + 1]).map((c) => (c.startsWith(":") && c.endsWith(":") ? "al-c" : c.endsWith(":") ? "al-r" : ""));
  const cls = (i) => (align[i] ? ` class="${align[i]}"` : "");
  let i = start + 2;
  const body = [];
  while (i < lines.length && /^\s*\|/.test(lines[i])) {
    const cells = rowCells(lines[i]);
    body.push("<tr>" + head.map((_, c) => `<td${cls(c)}>${inline(cells[c] ?? "")}</td>`).join("") + "</tr>");
    i++;
  }
  const html = `<div class="table-scroll" role="region" aria-label="Tabla" tabindex="0"><table><thead><tr>`
    + head.map((h, c) => `<th scope="col"${cls(c)}>${inline(h)}</th>`).join("") + `</tr></thead><tbody>${body.join("")}</tbody></table></div>`;
  return { html, next: i };
}

function md(text) {
  const lines = escapeHtml(text.trim()).split("\n");
  const out = [];
  const special = (l) => /^#{1,4}\s+/.test(l) || /^\s*[-*•]\s+/.test(l) || /^\s*\d+[.)]\s+/.test(l) || /^\s*\|/.test(l);
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (!line.trim()) { i++; continue; }
    if (isTableStart(lines, i)) { const t = renderTable(lines, i); out.push(t.html); i = t.next; continue; }
    if (/^#{1,4}\s+/.test(line)) { out.push(`<h4>${inline(line.replace(/^#{1,4}\s+/, ""))}</h4>`); i++; continue; }
    if (/^\s*[-*•]\s+/.test(line)) {
      const items = [];
      while (i < lines.length && /^\s*[-*•]\s+/.test(lines[i])) items.push(`<li>${inline(lines[i++].replace(/^\s*[-*•]\s+/, ""))}</li>`);
      out.push("<ul>" + items.join("") + "</ul>"); continue;
    }
    if (/^\s*\d+[.)]\s+/.test(line)) {
      const items = [];
      while (i < lines.length && /^\s*\d+[.)]\s+/.test(lines[i])) items.push(`<li>${inline(lines[i++].replace(/^\s*\d+[.)]\s+/, ""))}</li>`);
      out.push("<ol>" + items.join("") + "</ol>"); continue;
    }
    const para = [];
    while (i < lines.length && lines[i].trim() && !(para.length && special(lines[i]))) para.push(lines[i++]);
    out.push(`<p>${inline(para.join("\n").split("\n").join("<br>"))}</p>`);
  }
  return out.join("");
}
/* ---------- Render de mensajes ---------- */
function clearThread() { $("thread").innerHTML = ""; }
/** Archivos adjuntos de un mensaje del usuario (se descargan con el token, por eso son botones). */
function attachmentList(files) {
  const box = document.createElement("div");
  box.className = "attach-list";
  for (const f of files) {
    const b = document.createElement("button");
    b.type = "button"; b.className = "file-chip sent";
    b.textContent = `${f.name} · ${fmtSize(f.size)}`;
    b.title = "Descargar";
    b.addEventListener("click", () => downloadFile(`/api/adjuntos/${f.id}`, f.name).catch((e) => toast(e.message)));
    box.append(b);
  }
  return box;
}

/** Copiar y descargar (PDF / Word) una respuesta de la IA. */
function messageActions(id, text) {
  const box = document.createElement("div");
  box.className = "msg-actions";
  const mk = (label, fn) => {
    const b = document.createElement("button");
    b.type = "button"; b.className = "btn small outline"; b.textContent = label;
    b.addEventListener("click", async () => { b.disabled = true; try { await fn(); } catch (e) { toast(e.message); } b.disabled = false; });
    box.append(b);
  };
  mk("Copiar", async () => { await navigator.clipboard.writeText(text); toast("Copiado al portapapeles"); });
  mk("Descargar PDF", () => downloadFile(`/api/mensajes/${id}/exportar?formato=pdf`, "tiza-ia.pdf"));
  mk("Descargar Word", () => downloadFile(`/api/mensajes/${id}/exportar?formato=docx`, "tiza-ia.docx"));
  return box;
}

function addMessage(kind, text, extra = "", meta = {}) {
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
  // Quién habla no puede depender solo del color y la posición: el lector de pantalla lo anuncia.
  const who = document.createElement("span");
  who.className = "sr-only";
  who.textContent = kind === "user" ? "Tú: " : "Tiza IA: ";
  bubble.prepend(who);
  if (kind === "user" && meta.attachments?.length) bubble.append(attachmentList(meta.attachments));
  if (kind === "model" && meta.id && !extra) bubble.append(messageActions(meta.id, text));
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
      <h2>Orientación legal para una educación más segura</h2>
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
  $("verify-banner").hidden = me.emailVerified;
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
  document.querySelectorAll("#history .open").forEach((b) => {
    const current = Number(b.dataset.id) === currentId;
    b.classList.toggle("current", current);
    if (current) b.setAttribute("aria-current", "true"); else b.removeAttribute("aria-current");
  });
}
async function openConversation(id) {
  try {
    const conv = await api(`/api/conversaciones/${id}`);
    currentId = conv.id;
    clearThread();
    conv.messages.forEach((m) => addMessage(m.author === "USER" ? "user" : "model", m.text, "", { id: m.id, attachments: m.attachments }));
    markCurrent();
  } catch (e) { toast(e.message); }
}

/* ---------- Consultas ---------- */
function autosize() {
  const t = $("prompt");
  t.style.height = "auto";
  t.style.height = Math.min(t.scrollHeight, 200) + "px";
  t.style.overflowY = t.scrollHeight > 200 ? "auto" : "hidden"; // sin barras hasta que el texto realmente las necesite
}
$("prompt").addEventListener("input", autosize);
$("prompt").addEventListener("keydown", (e) => {
  if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); $("composer").requestSubmit(); }
});
/* ---------- Adjuntos (PDF, PNG, JPG; máx. 5 MB, 3 por consulta) ---------- */
const attached = []; // subidos y todavía sin enviar: { id, name, mime, size }
const MAX_FILES = 3, MAX_BYTES = 5_000_000;

function renderChips() {
  const ul = $("chips");
  ul.innerHTML = "";
  ul.hidden = attached.length === 0;
  for (const f of attached) {
    const li = document.createElement("li");
    li.className = "file-chip";
    const name = document.createElement("span");
    name.textContent = `${f.name} · ${fmtSize(f.size)}`;
    const rm = document.createElement("button");
    rm.type = "button"; rm.textContent = "×"; rm.setAttribute("aria-label", `Quitar ${f.name}`);
    rm.addEventListener("click", async () => {
      try { await api(`/api/adjuntos/${f.id}`, { method: "DELETE" }); } catch { /* ya no existe */ }
      attached.splice(attached.indexOf(f), 1);
      renderChips();
    });
    li.append(name, rm);
    ul.append(li);
  }
}

$("btn-attach").addEventListener("click", () => $("file").click());
$("file").addEventListener("change", async () => {
  const file = $("file").files[0];
  $("file").value = "";
  if (!file) return;
  if (attached.length >= MAX_FILES) return toast(`Puedes adjuntar hasta ${MAX_FILES} archivos por consulta.`);
  if (file.size > MAX_BYTES) return toast("El archivo supera el máximo de 5 MB.");
  if (!me.planActive) return toast("Necesitas un plan activo para adjuntar archivos.");
  const form = new FormData();
  form.append("file", file);
  $("btn-attach").disabled = true;
  try {
    attached.push(await apiUpload("/api/adjuntos", form));
    renderChips();
  } catch (e) { toast(e.message); }
  $("btn-attach").disabled = false;
});

$("composer").addEventListener("submit", async (e) => {
  e.preventDefault();
  const text = $("prompt").value.trim();
  if (!text) return;
  $("prompt").value = "";
  autosize();
  $("send").disabled = true;
  const files = attached.slice();
  addMessage("user", text, "", { attachments: files });
  const pending = addMessage("model", "", "thinking");
  let row = null, bubble = null, acc = "", scheduled = false;
  // La respuesta se pinta a medida que llega; un solo repintado por fotograma aunque lleguen muchos trozos
  const paint = () => { scheduled = false; bubble.innerHTML = md(acc); $("messages").scrollTop = $("messages").scrollHeight; };
  $("messages").setAttribute("aria-busy", "true"); // el lector de pantalla espera a que termine en vez de leer cada trozo
  try {
    await apiStream("/api/consultas/stream", { conversationId: currentId, prompt: text, attachmentIds: files.map((f) => f.id) }, (name, data) => {
      if (name === "chunk") {
        if (!row) {
          pending.remove();
          row = addMessage("model", "", "streaming");
          bubble = row.querySelector(".bubble");
        }
        acc += data.t;
        if (!scheduled) { scheduled = true; requestAnimationFrame(paint); }
      } else if (name === "done") {
        pending.remove();
        row?.remove();
        addMessage("model", data.answer, "", { id: data.messageId }); // versión final, con sus botones de copiar y descargar
        attached.length = 0;
        renderChips();
        currentId = data.conversationId;
        me.used += 1;
        renderUser();
        loadHistory();
      } else if (name === "error") {
        const err = new Error(data.error);
        err.status = data.status;
        throw err;
      }
    });
  } catch (err) {
    pending.remove();
    row?.remove(); // se descarta la respuesta a medias: no se guardó ni se cobró
    addMessage("model", err.message, "error");
    if (err.status === 402) { api("/api/me").then((u) => { me = u; renderUser(); }).catch(() => {}); openPlans(); }
  } finally {
    $("messages").removeAttribute("aria-busy");
    $("send").disabled = false;
    $("prompt").focus();
  }
});$("btn-new").addEventListener("click", resetChat);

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
document.addEventListener("keydown", (e) => {
  if (e.key !== "Escape") return;
  toggleSidebar(false);
  const menu = $("account-menu");
  if (menu.open) { menu.open = false; menu.querySelector("summary").focus(); } // Escape cierra el menú y devuelve el foco
});
$("sidebar").addEventListener("click", (e) => { if (e.target.closest("button.open, #btn-new")) toggleSidebar(false); });
$("messages").addEventListener("click", () => toggleSidebar(false));

$("btn-resend").addEventListener("click", async () => {
  $("btn-resend").disabled = true;
  try {
    await api("/api/auth/resend-verification", { method: "POST" });
    toast("Te enviamos un nuevo enlace. Revisa tu correo (y la carpeta de spam).");
  } catch (e) { toast(e.message); }
  setTimeout(() => ($("btn-resend").disabled = false), 15000);
});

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
