import { api, session, restoreSession } from "/js/api.js";

const $ = (id) => document.getElementById(id);
const msg = $("msg");

function showTab(name) {
  const login = name === "login";
  $("login-form").hidden = !login;
  $("register-form").hidden = login;
  $("tab-login").setAttribute("aria-selected", String(login));
  $("tab-register").setAttribute("aria-selected", String(!login));
  // Patrón de pestañas accesibles: solo la activa entra en el orden del Tab; las demás se alcanzan con las flechas.
  $("tab-login").tabIndex = login ? 0 : -1;
  $("tab-register").tabIndex = login ? -1 : 0;
  msg.textContent = "";
}
$("tab-login").addEventListener("click", () => showTab("login"));
$("tab-register").addEventListener("click", () => showTab("register"));
for (const tab of [$("tab-login"), $("tab-register")]) {
  tab.addEventListener("keydown", (e) => {
    const order = ["login", "register"];
    let i = order.indexOf(tab.id === "tab-login" ? "login" : "register");
    if (e.key === "ArrowRight" || e.key === "ArrowLeft") i = (i + 1) % 2;
    else if (e.key === "Home") i = 0;
    else if (e.key === "End") i = 1;
    else return;
    e.preventDefault();
    showTab(order[i]);
    $("tab-" + order[i]).focus();
  });
}
$("tab-register").tabIndex = -1;

let challenge = null;
let oidcEnabled = false;

/** Segundo paso del login: se oculta todo lo demás y se pide el código. */
function showTwoFactor(token) {
  challenge = token;
  $("login-form").hidden = true;
  $("register-form").hidden = true;
  document.querySelector(".tabs").hidden = true;
  $("oidc-box").hidden = true;
  $("tfa-form").hidden = false;
  msg.textContent = "";
  $("tfa-code").value = "";
  $("tfa-code").focus();
  const btn = $("login-form").querySelector("button[type=submit]");
  btn.disabled = false;
}

$("tfa-back").addEventListener("click", () => {
  challenge = null;
  $("tfa-form").hidden = true;
  document.querySelector(".tabs").hidden = false;
  if (oidcEnabled) $("oidc-box").hidden = false;
  showTab("login");
  $("login-password").value = "";
  $("login-email").focus();
});

$("tfa-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = e.target.querySelector("button[type=submit]");
  btn.disabled = true;
  msg.className = "msg";
  msg.textContent = "";
  try {
    const res = await api("/api/auth/2fa/verify", { method: "POST", body: { challenge, code: $("tfa-code").value } });
    session.set(res.token);
    location.href = "/app.html";
  } catch (err) {
    msg.className = "msg error";
    msg.textContent = err.status === 401 && /venci|no es válida/i.test(err.message) ? err.message + " Vuelve a ingresar." : err.message;
    btn.disabled = false;
    $("tfa-code").focus();
  }
});

async function submit(form, path, body) {
  const btn = form.querySelector("button[type=submit]");
  btn.disabled = true;
  msg.className = "msg";
  msg.textContent = "";
  try {
    const res = await api(path, { method: "POST", body });
    if (res.twoFactorRequired) { showTwoFactor(res.challenge); return; } // contraseña correcta: falta el segundo paso
    session.set(res.token);
    location.href = "/app.html";
  } catch (e) {
    msg.className = "msg error";
    msg.textContent = e.message;
    btn.disabled = false;
  }
}

$("login-form").addEventListener("submit", (e) => {
  e.preventDefault();
  submit(e.target, "/api/auth/login", { email: $("login-email").value, password: $("login-password").value });
});

$("register-form").addEventListener("submit", (e) => {
  e.preventDefault();
  if (!$("reg-terms").checked) {
    msg.className = "msg error";
    msg.textContent = "Acepta los términos y el tratamiento de datos para crear tu cuenta.";
    return;
  }
  submit(e.target, "/api/auth/register", {
    name: $("reg-name").value,
    institution: $("reg-institution").value,
    email: $("reg-email").value,
    password: $("reg-password").value,
    acceptTerms: true,
  });
});

// Desde la página de inicio: /acceso.html?registro abre directamente "Crear cuenta".
if (new URLSearchParams(location.search).has("registro")) showTab("register");

// Si queda una sesión válida (cookie de refresh), entrar directamente.
if (session.hasHint()) restoreSession().then((u) => { if (u) location.href = "/app.html"; });

// OAuth 2.0 / OpenID Connect (Auth0): el botón solo aparece si el servidor lo tiene configurado.
fetch("/api/auth/oidc/status").then((r) => (r.ok ? r.json() : null)).then((s) => {
  if (!s || !s.enabled) return;
  oidcEnabled = true;
  $("oidc-btn").textContent = "Continuar con " + s.label;
  if ($("tfa-form").hidden) $("oidc-box").hidden = false;
}).catch(() => {});

// Vuelta del proveedor: sesión lista (cookie de refresh), desafío de 2FA en el fragmento, o un error.
{
  const q = new URLSearchParams(location.search);
  const frag = new URLSearchParams(location.hash.slice(1));
  if (q.get("oidc") === "ok") {
    history.replaceState(null, "", "/acceso.html");
    restoreSession().then((u) => {
      if (u) location.href = "/app.html";
      else { msg.className = "msg error"; msg.textContent = "No se pudo iniciar la sesión. Inténtalo de nuevo."; }
    });
  } else if (frag.get("tfa")) {
    const ch = frag.get("tfa");
    history.replaceState(null, "", "/acceso.html");
    showTwoFactor(ch);
  } else if (q.get("oidc_error")) {
    const e = q.get("oidc_error");
    history.replaceState(null, "", "/acceso.html");
    msg.className = "msg error";
    msg.textContent = e === "cancelado" ? "Se canceló el inicio de sesión con el proveedor." : e;
  }
}
// Mostrar u ocultar la contraseña (evita errores al escribirla, sobre todo en el teléfono)
for (const id of ["login-password", "reg-password"]) {
  const input = $(id);
  const wrap = document.createElement("div");
  wrap.className = "pw-field";
  input.replaceWith(wrap);
  const toggle = document.createElement("button");
  toggle.type = "button"; toggle.className = "pw-toggle"; toggle.textContent = "Mostrar";
  toggle.setAttribute("aria-pressed", "false"); toggle.setAttribute("aria-label", "Mostrar la contraseña");
  toggle.addEventListener("click", () => {
    const show = input.type === "password";
    input.type = show ? "text" : "password";
    toggle.textContent = show ? "Ocultar" : "Mostrar";
    toggle.setAttribute("aria-pressed", String(show));
    toggle.setAttribute("aria-label", show ? "Ocultar la contraseña" : "Mostrar la contraseña");
  });
  wrap.append(input, toggle);
}

// Indicador de fortaleza al crear la cuenta: orienta, no reemplaza las reglas del servidor
{
  const help = $("pwd-help");
  const meter = document.createElement("p");
  meter.className = "pw-meter"; meter.setAttribute("role", "status");
  help.after(meter);
  $("reg-password").addEventListener("input", () => {
    const v = $("reg-password").value;
    if (!v) { meter.textContent = ""; meter.dataset.level = ""; return; }
    let score = 0;
    if (v.length >= 10) score++;
    if (v.length >= 14) score++;
    if (/[A-Za-zÁÉÍÓÚáéíóúñÑ]/.test(v) && /\d/.test(v)) score++;
    if (/[^A-Za-z0-9ÁÉÍÓÚáéíóúñÑ]/.test(v)) score++;
    const level = v.length < 10 ? 0 : score >= 3 ? 2 : 1;
    meter.dataset.level = String(level);
    meter.textContent = ["Muy corta: usa al menos 10 caracteres.", "Aceptable. Añade más letras, números o símbolos.", "Contraseña fuerte."][level];
  });
}