import { api } from "/js/api.js";

const msg = document.getElementById("msg");
const token = new URLSearchParams(location.hash.slice(1)).get("t");
history.replaceState(null, "", location.pathname);

(async () => {
  if (!token) throw new Error("El enlace no es válido. Pide uno nuevo desde la aplicación.");
  const res = await api("/api/auth/verify", { method: "POST", body: { token } });
  document.querySelector("h1").textContent = "¡Correo verificado!";
  document.querySelector(".sub").textContent = "Ya puedes contratar un plan.";
  msg.className = "msg ok";
  msg.textContent = res.message;
  document.querySelector(".hint a").textContent = "Ir a la aplicación";
  document.querySelector(".hint a").href = "/app.html";
})().catch((err) => {
  document.querySelector("h1").textContent = "No pudimos verificar tu correo";
  document.querySelector(".sub").textContent = "";
  msg.className = "msg error";
  msg.textContent = err.message;
});