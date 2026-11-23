import { api, session } from "/js/api.js";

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
  submit(e.target, "/api/auth/register", {
    name: $("reg-name").value,
    institution: $("reg-institution").value,
    email: $("reg-email").value,
    password: $("reg-password").value,
  });
});

// Si ya hay una sesión válida, entrar directamente.
if (session.get()) {
  api("/api/me").then(() => (location.href = "/app.html")).catch(() => session.clear());
}
