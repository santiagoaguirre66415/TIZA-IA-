import { api, apiStream, apiUpload, downloadFile, restoreSession, logout, toast, fmtDate, fmtCop, fmtSize } from "/js/api.js";

const $ = (id) => document.getElementById(id);
let me = null;
let currentId = null;
const TEXT_SIZES = ["normal", "large", "xlarge"];
let accessibilityPreferences = { textSize: "normal", highContrast: false };
try {
  const saved = JSON.parse(localStorage.getItem("tiza.accessibility.preferences.v1") || "{}");
  accessibilityPreferences.textSize = TEXT_SIZES.includes(saved.textSize) ? saved.textSize : "normal";
  accessibilityPreferences.highContrast = saved.highContrast === true;
} catch { /* Si el navegador bloquea el almacenamiento, se usan los valores predeterminados. */ }
function applyAccessibilityPreferences(save = true) {
  document.documentElement.dataset.textSize = accessibilityPreferences.textSize;
  document.documentElement.dataset.contrast = accessibilityPreferences.highContrast ? "high" : "normal";
  const value = $("text-size-value");
  if (value) value.textContent = ({ normal: "Normal", large: "Grande", xlarge: "Muy grande" })[accessibilityPreferences.textSize];
  const contrast = $("high-contrast");
  if (contrast) contrast.checked = accessibilityPreferences.highContrast;
  if (save) {
    try { localStorage.setItem("tiza.accessibility.preferences.v1", JSON.stringify(accessibilityPreferences)); }
    catch { toast("El navegador no pudo guardar la preferencia de accesibilidad."); }
  }
}
applyAccessibilityPreferences(false);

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
function messageActions(id, text, feedback = null) {
  const box = document.createElement("div");
  box.className = "msg-actions";
  const mk = (label, fn) => {
    const b = document.createElement("button");
    b.type = "button"; b.className = "btn small outline"; b.textContent = label;
    b.addEventListener("click", async () => { b.disabled = true; try { await fn(); } catch (e) { toast(e.message); } b.disabled = false; });
    box.append(b);
  };
  mk("Copiar", async () => { await navigator.clipboard.writeText(text); toast("Copiado al portapapeles"); });
  if (navigator.share || window.Capacitor?.Plugins?.Share) {
    // Hoja nativa de compartir (WhatsApp, correo...). En la app móvil usa el plugin de Capacitor; en el navegador, la API web.
    mk("Compartir", async () => {
      const cap = window.Capacitor?.Plugins?.Share;
      if (cap) await cap.share({ title: "Tiza IA", text, dialogTitle: "Compartir respuesta" });
      else await navigator.share({ title: "Tiza IA", text });
    });
  }
  mk("Descargar PDF", () => downloadFile(`/api/mensajes/${id}/exportar?formato=pdf`, "tiza-ia.pdf"));
  mk("Descargar Word", () => downloadFile(`/api/mensajes/${id}/exportar?formato=docx`, "tiza-ia.docx"));
  // Valoración: ayuda a saber qué respuestas fallan. Volver a pulsar el mismo botón la quita.
  const group = document.createElement("span");
  group.className = "fb"; group.setAttribute("role", "group"); group.setAttribute("aria-label", "¿Te sirvió esta respuesta?");
  let value = feedback;
  const fbBtns = [[1, "Me sirvió"], [-1, "No me sirvió"]].map(([v, label]) => {
    const b = document.createElement("button");
    b.type = "button"; b.className = "btn small outline"; b.textContent = label;
    b.setAttribute("aria-pressed", String(value === v));
    b.addEventListener("click", async () => {
      const next = value === v ? 0 : v;
      try {
        await api(`/api/mensajes/${id}/valoracion`, { method: "POST", body: { value: next } });
        value = next || null;
        fbBtns.forEach((x) => x.setAttribute("aria-pressed", String(value === Number(x.dataset.v))));
        toast(next === 0 ? "Valoración quitada" : "Gracias por tu valoración");
      } catch (e) { toast(e.message); }
    });
    b.dataset.v = String(v);
    group.append(b);
    return b;
  });
  box.append(group);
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
  if (kind === "user" && !extra) {
    const edit = document.createElement("button");
    edit.type = "button"; edit.className = "link-btn edit-q"; edit.textContent = "Editar y reenviar";
    edit.addEventListener("click", () => { $("prompt").value = text; autosize(); $("prompt").focus(); toast("Edita tu pregunta y envíala: se agrega al mismo caso."); });
    bubble.append(edit);
  }
  if (kind === "model" && meta.sources?.length) {
    const src = document.createElement("div");
    src.className = "sources";
    const h = document.createElement("strong"); h.textContent = "Fuentes consultadas";
    const ul = document.createElement("ul");
    for (const s of meta.sources) { const li = document.createElement("li"); li.textContent = s; ul.append(li); }
    src.append(h, ul);
    bubble.append(src);
  }
  if (kind === "model" && meta.id && !extra) {
    const note = document.createElement("p");
    note.className = "answer-note";
    note.textContent = "Orientación general: no reemplaza la asesoría de un abogado. Verifica las normas citadas en la fuente oficial.";
    bubble.append(note, messageActions(meta.id, text, meta.feedback ?? null));
  }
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
    ${historyCount === 0 ? `<section class="suggest">
      <h2>Prueba preguntando</h2>
      <div class="chips"></div>
    </section>` : ""}`;
  const chips = wrap.querySelector(".chips");
  for (const s of (historyCount === 0 ? SUGGESTIONS : [])) {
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

/* ---------- Primeros pasos ---------- */
let historyCount = 0;
function renderOnboarding() {
  const box = $("onboarding");
  if (!box || !me) return;
  if (!box.dataset.mobileInitialized) {
    box.classList.toggle("is-expanded", !matchMedia("(max-width: 800px)").matches);
    box.dataset.mobileInitialized = "true";
  }
  const onboardingExpanded = box.classList.contains("is-expanded");
  $("ob-toggle").setAttribute("aria-expanded", String(onboardingExpanded));
  $("ob-toggle").textContent = onboardingExpanded ? "Ocultar pasos" : "Ver los 3 pasos";
  const verified = me.emailVerified, hasPlan = me.planActive;
  box.hidden = verified && hasPlan;
  const set = (id, state) => {
    const li = $(id);
    li.classList.toggle("done", state === "done");
    li.classList.toggle("current", state === "current");
    if (state === "current") li.setAttribute("aria-current", "step"); else li.removeAttribute("aria-current");
  };
  set("ob-verify", verified ? "done" : "current");
  set("ob-plan", hasPlan ? "done" : verified ? "current" : "todo");
  set("ob-ask", historyCount > 0 ? "done" : verified && hasPlan ? "current" : "todo");
  $("btn-resend").hidden = verified;
  $("ob-plans").hidden = hasPlan;
  $("ob-plans").disabled = !verified;
  $("ob-plan-hint").textContent = hasPlan ? "Tu plan está activo."
    : verified ? "Cada plan dura 30 días. El pago se hace en la pasarela segura del proveedor."
    : "Primero verifica tu correo para poder pagar.";
}
$("ob-plans").addEventListener("click", () => openPlans());
$("ob-toggle").addEventListener("click", () => {
  const box = $("onboarding");
  const expanded = box.classList.toggle("is-expanded");
  $("ob-toggle").setAttribute("aria-expanded", String(expanded));
  $("ob-toggle").textContent = expanded ? "Ocultar pasos" : "Ver los 3 pasos";
});

/* ---------- Usuario y plan ---------- */
function renderUser() {
  const badge = $("plan-badge");
  const left = me.quota - me.used;
  if (me.planActive) {
    badge.textContent = `${me.planLabel} · ${me.used}/${me.quota} consultas · ${new Date(me.planExpiresAt) < new Date() ? "venció" : "vence"} ${fmtDate(me.planExpiresAt)}`;
    badge.classList.add("active");
  } else {
    badge.textContent = "Sin plan activo";
    badge.classList.remove("active");
  }
  // Aviso: sin plan, cupo agotado o quedan pocas consultas (10 % o menos).
  let text = "";
  if (!me.planActive) text = ""; // lo explica el recorrido de primeros pasos
  else if (new Date(me.planExpiresAt) < new Date()) text = `Tu plan venció el ${fmtDate(me.planExpiresAt)}. Estás en periodo de gracia: renueva para no perder el acceso.`;
  else if (left <= 0) text = "Agotaste las consultas de tu plan en este periodo. Renueva para seguir consultando.";
  else if (left <= Math.ceil(me.quota * 0.1)) text = `Te quedan ${left} ${left === 1 ? "consulta" : "consultas"} en este periodo.`;
  $("banner-text").textContent = text;
  $("banner").hidden = !text;
  renderOnboarding();
  $("link-admin").hidden = me.role !== "ADMIN";
  const planLabel = me.planActive ? "Planes" : "Elegir plan";
  $("btn-plans-label").textContent = planLabel;
  $("btn-plans").setAttribute("aria-label", me.planActive ? "Ver planes disponibles" : "Elegir un plan");
}

/* ---------- Historial ---------- */
function applyHistoryFilter() {
  const q = $("history-filter").value.trim().toLowerCase();
  let visible = 0;
  document.querySelectorAll("#history li").forEach((li) => {
    const show = !q || li.querySelector(".open").textContent.toLowerCase().includes(q);
    li.hidden = !show;
    if (show) visible++;
  });
  $("history-nomatch").hidden = !q || visible > 0;
}
$("history-filter").addEventListener("input", applyHistoryFilter);
async function loadHistory() {
  const items = await api("/api/conversaciones");
  const ul = $("history");
  ul.innerHTML = "";
  $("history-empty").hidden = items.length > 0;
  historyCount = items.length;
  renderOnboarding();
  if (currentId === null) {
    $("hero")?.remove();
    $("thread").append(renderHero());
  }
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
    const ren = document.createElement("button");
    ren.className = "ren"; ren.type = "button";
    ren.setAttribute("aria-label", `Renombrar la conversación «${c.title}»`);
    ren.innerHTML = '<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="M4 20h4L19 9l-4-4L4 16v4zM13.5 6.5l4 4"/></svg>';
    ren.addEventListener("click", async () => {
      const name = prompt("Nuevo nombre del caso", c.title);
      if (name === null || !name.trim() || name.trim() === c.title) return;
      try { await api(`/api/conversaciones/${c.id}`, { method: "PUT", body: { title: name.trim() } }); toast("Caso renombrado"); loadHistory(); }
      catch (e) { toast(e.message); }
    });
    del.addEventListener("click", async () => {
      if (!confirm("¿Eliminar esta conversación? No se puede deshacer.")) return;
      await api(`/api/conversaciones/${c.id}`, { method: "DELETE" });
      if (currentId === c.id) resetChat();
      loadHistory();
    });
    li.append(open, ren, del);
    ul.append(li);
    applyHistoryFilter();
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
    conv.messages.forEach((m) => addMessage(m.author === "USER" ? "user" : "model", m.text, "", { id: m.id, attachments: m.attachments, sources: m.sources, feedback: m.feedback }));
    markCurrent();
    markRegenerate();
  } catch (e) { toast(e.message); }
}

/* ---------- Regenerar la última respuesta ---------- */
/** Solo la última respuesta del caso abierto se puede regenerar: el botón se mueve a ella. */
function markRegenerate() {
  document.querySelectorAll("#thread .regen").forEach((b) => b.remove());
  if (!currentId) return;
  const rows = [...document.querySelectorAll("#thread .row")];
  const last = rows[rows.length - 1];
  const actions = last && last.classList.contains("model") ? last.querySelector(".msg-actions") : null;
  if (!actions) return;
  const b = document.createElement("button");
  b.type = "button"; b.className = "btn small outline regen"; b.textContent = "Regenerar";
  b.title = "Vuelve a generar esta respuesta. Cuenta como una consulta.";
  b.addEventListener("click", regenerate);
  actions.prepend(b);
}
async function regenerate() {
  if (!currentId || $("send").disabled) return;
  const rows = [...document.querySelectorAll("#thread .row.model")];
  rows[rows.length - 1]?.remove();
  $("send").disabled = true;
  const controller = new AbortController();
  $("stop").hidden = false;
  $("stop").onclick = () => controller.abort();
  const pending = addMessage("model", "", "thinking");
  let row = null, bubble = null, acc = "", scheduled = false;
  const paint = () => { scheduled = false; bubble.innerHTML = md(acc); $("messages").scrollTop = $("messages").scrollHeight; };
  $("messages").setAttribute("aria-busy", "true");
  try {
    await apiStream(`/api/conversaciones/${currentId}/regenerar/stream`, {}, (name, data) => {
      if (name === "chunk") {
        if (!row) { pending.remove(); row = addMessage("model", "", "streaming"); bubble = row.querySelector(".bubble"); }
        acc += data.t;
        if (!scheduled) { scheduled = true; requestAnimationFrame(paint); }
      } else if (name === "done") {
        me.used += 1;
        renderUser();
      } else if (name === "error") {
        const err = new Error(data.error); err.status = data.status; throw err;
      }
    }, controller.signal);
    await openConversation(currentId); // se vuelve a dibujar el caso: la respuesta nueva reemplazó a la vieja
  } catch (err) {
    pending.remove(); row?.remove();
    if (err.name === "AbortError") toast("Detuviste la regeneración: se conserva la respuesta anterior.");
    else { toast(err.message); if (err.status === 402) { api("/api/me").then((u) => { me = u; renderUser(); }).catch(() => {}); openPlans(); } }
    await openConversation(currentId); // se restaura la respuesta anterior
  } finally {
    $("stop").hidden = true;
    $("messages").removeAttribute("aria-busy");
    $("send").disabled = false;
  }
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
$("file").addEventListener("change", () => { const f = $("file").files[0]; $("file").value = ""; uploadFile(f); });
async function uploadFile(file) {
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
}
// Arrastrar y soltar un archivo sobre la caja de consulta
const composerBox = $("composer");
for (const ev of ["dragenter", "dragover"]) composerBox.addEventListener(ev, (e) => { if (e.dataTransfer?.types?.includes("Files")) { e.preventDefault(); composerBox.classList.add("dragging"); } });
for (const ev of ["dragleave", "drop"]) composerBox.addEventListener(ev, () => composerBox.classList.remove("dragging"));
composerBox.addEventListener("drop", (e) => { e.preventDefault(); uploadFile(e.dataTransfer.files[0]); });

$("composer").addEventListener("submit", async (e) => {
  e.preventDefault();
  const text = $("prompt").value.trim();
  if (!text) return;
  $("prompt").value = "";
  autosize();
  $("send").disabled = true;
  const controller = new AbortController();
  $("stop").hidden = false;
  $("stop").onclick = () => controller.abort();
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
        addMessage("model", data.answer, "", { id: data.messageId, sources: data.sources }); // versión final, con sus botones de copiar y descargar
        attached.length = 0;
        renderChips();
        currentId = data.conversationId;
        me.used += 1;
        renderUser();
        loadHistory();
        markRegenerate();
      } else if (name === "error") {
        const err = new Error(data.error);
        err.status = data.status;
        throw err;
      }
    }, controller.signal);
  } catch (err) {
    pending.remove();
    row?.remove(); // se descarta la respuesta a medias: no se guardó ni se cobró
    if (err.name === "AbortError") {
      $("prompt").value = text; autosize(); // la pregunta vuelve a la caja para editarla o reenviarla
      addMessage("model", "Detuviste la respuesta. Si no llegó a completarse, no se descuenta de tu cupo. Tu pregunta quedó en la caja por si quieres editarla.", "error");
    } else addMessage("model", err.message, "error");
    if (err.status === 402) { api("/api/me").then((u) => { me = u; renderUser(); }).catch(() => {}); openPlans(); }
  } finally {
    $("stop").hidden = true;
    $("messages").removeAttribute("aria-busy");
    $("send").disabled = false;
    $("prompt").focus();
  }
});$("btn-new").addEventListener("click", resetChat);
$("messages").addEventListener("scroll", () => {
  const m = $("messages");
  $("to-bottom").hidden = m.scrollHeight - m.scrollTop - m.clientHeight < 240;
});
$("to-bottom").addEventListener("click", () => { $("messages").scrollTo({ top: $("messages").scrollHeight, behavior: matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth" }); });

/* ---------- Planes y pagos ---------- */
async function openPlans() {
  const plans = await api("/api/planes");
  const box = $("plans");
  box.innerHTML = "";
  for (const p of plans) {
    const features = p.rag
      ? [`${p.quota} consultas o documentos al mes`, "Normativa colombiana como respaldo de cada respuesta, con sus fuentes", "Generación de resoluciones y documentos"]
      : [`${p.quota} consultas al mes`, "Historial cifrado de tus casos", "Contexto propio por cada caso"];
    const card = document.createElement("article");
    card.className = "plan" + (p.rag ? " featured" : "");
    card.innerHTML =
      (p.rag ? '<span class="tag">Normativa y documentos</span>' : '<span class="tag soft">Esencial</span>') +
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
$("btn-accessibility").addEventListener("click", () => {
  $("account-menu").open = false;
  applyAccessibilityPreferences(false);
  $("accessibility-dialog").showModal();
});
function changeTextSize(offset) {
  const current = TEXT_SIZES.indexOf(accessibilityPreferences.textSize);
  accessibilityPreferences.textSize = TEXT_SIZES[Math.max(0, Math.min(TEXT_SIZES.length - 1, current + offset))];
  applyAccessibilityPreferences();
  $("text-smaller").disabled = accessibilityPreferences.textSize === TEXT_SIZES[0];
  $("text-larger").disabled = accessibilityPreferences.textSize === TEXT_SIZES.at(-1);
}
$("text-smaller").addEventListener("click", () => changeTextSize(-1));
$("text-larger").addEventListener("click", () => changeTextSize(1));
$("high-contrast").addEventListener("change", (e) => {
  accessibilityPreferences.highContrast = e.currentTarget.checked;
  applyAccessibilityPreferences();
});
$("accessibility-reset").addEventListener("click", () => {
  accessibilityPreferences = { textSize: "normal", highContrast: false };
  applyAccessibilityPreferences();
  changeTextSize(0);
});
changeTextSize(0);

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
  api("/api/normativa/estado").then((n) => {
    $("normativa-estado").textContent = n.fragmentos > 0
      ? ` Base de normativa del Plan Avanzado: ${n.fragmentos} fragmentos, actualizada el ${fmtDate(n.actualizadoEn)}.`
      : " La base de normativa del Plan Avanzado aún no tiene contenido cargado.";
  }).catch(() => {});
  await loadHistory();
  resetChat();
}
init().catch((e) => toast(e.message));
