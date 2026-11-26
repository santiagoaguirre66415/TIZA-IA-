import { api } from "/js/api.js";

const msg = document.getElementById("msg");
// El token viaja en el fragmento (#t=...): no llega al servidor ni a otros sitios. Se borra de la barra al leerlo.
const token = new URLSearchParams(location.hash.slice(1)).get("t");
history.replaceState(null, "", location.pathname);

if (!token) {
  msg.className = "msg error";
  msg.textContent = "El enlace no es válido. Solicita uno nuevo desde la página de recuperación.";
  document.getElementById("form").hidden = true;
}

document.getElementById("form").addEventListener("submit", async (e) => {
  e.preventDefault();
  msg.className = "msg";
  msg.textContent = "";
  const pwd = document.getElementById("pwd").value;
  if (pwd !== document.getElementById("pwd2").value) {
    msg.className = "msg error";
    msg.textContent = "Las contraseñas no coinciden.";
    return;
  }
  const btn = e.target.querySelector("button");
  btn.disabled = true;
  try {
    const res = await api("/api/auth/reset", { method: "POST", body: { token, newPassword: pwd } });
    msg.className = "msg ok";
    msg.textContent = res.message;
    e.target.hidden = true;
  } catch (err) {
    msg.className = "msg error";
    msg.textContent = err.message;
    btn.disabled = false;
  }
});