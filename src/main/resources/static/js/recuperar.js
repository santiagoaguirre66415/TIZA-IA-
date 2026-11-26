import { api } from "/js/api.js";

const msg = document.getElementById("msg");
document.getElementById("form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = e.target.querySelector("button");
  btn.disabled = true;
  msg.className = "msg";
  msg.textContent = "";
  try {
    const res = await api("/api/auth/forgot", { method: "POST", body: { email: document.getElementById("email").value } });
    msg.className = "msg ok";
    msg.textContent = res.message; // misma respuesta exista o no la cuenta
  } catch (err) {
    msg.className = "msg error";
    msg.textContent = err.message;
    btn.disabled = false;
  }
});