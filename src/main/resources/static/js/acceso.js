import { api, session, restoreSession } from "/js/api.js";

const $ = (id) => document.getElementById(id);
const msg = $("msg");

function showTab(name) {
  const login = name === "login";
  $("login-form").hidden = !login;
  $("register-form").hidden = login;
  $("tab-login").setAttribute("aria-selected", String(login));
  $("tab-register").setAttribute("aria-selected", String(!login));
  msg.textContent = "";
}
$("tab-login").addEventListener("click", () => showTab("login"));
$("tab-register").addEventListener("click", () => showTab("register"));

async function submit(form, path, body) {
  const btn = form.querySelector("button[type=submit]");
  btn.disabled = true;
  msg.className = "msg";
  msg.textContent = "";
  try {
    const res = await api(path, { method: "POST", body });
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
