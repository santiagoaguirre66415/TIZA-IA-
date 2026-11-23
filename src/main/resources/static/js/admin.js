import { api, session, toast, fmtDate } from "/js/api.js";

const tbody = document.getElementById("users");

function cell(content) {
  const td = document.createElement("td");
  if (content instanceof Node) td.append(content);
  else td.textContent = content;
  return td;
}

function row(u, myId) {
  const tr = document.createElement("tr");

  const roleSel = document.createElement("select");
  roleSel.setAttribute("aria-label", "Rol de " + u.name);
  for (const r of ["USER", "ADMIN"]) roleSel.add(new Option(r, r, false, r === u.role));
  roleSel.disabled = u.id === myId;
  roleSel.addEventListener("change", async () => {
    try { await api(`/api/admin/usuarios/${u.id}/rol`, { method: "PUT", body: { role: roleSel.value } }); toast("Rol actualizado"); }
    catch (e) { toast(e.message); roleSel.value = u.role; }
  });

  const planSel = document.createElement("select");
  planSel.setAttribute("aria-label", "Plan para " + u.name);
  for (const p of ["NINGUNO", "BASICO", "AVANZADO"]) planSel.add(new Option(p, p, false, p === u.plan));
  const days = document.createElement("input");
  days.type = "number"; days.min = 1; days.max = 3650; days.value = 30;
  days.setAttribute("aria-label", "Días de vigencia");
  const apply = document.createElement("button");
  apply.className = "btn small"; apply.type = "button"; apply.textContent = "Aplicar";
  apply.addEventListener("click", async () => {
    try {
      await api(`/api/admin/usuarios/${u.id}/plan`, { method: "PUT", body: { plan: planSel.value, days: Number(days.value) } });
      toast("Plan actualizado");
      load();
    } catch (e) { toast(e.message); }
  });
  const assign = document.createElement("div");
  assign.style.cssText = "display:flex;gap:.3rem;align-items:center";
  assign.append(planSel, days, apply);

  tr.append(cell(u.name), cell(u.institution), cell(u.email), cell(roleSel),
    cell(u.planActive ? u.plan : "—"), cell(fmtDate(u.planExpiresAt)), cell(assign));
  return tr;
}

async function load() {
  const me = await api("/api/me");
  const users = await api("/api/admin/usuarios");
  tbody.innerHTML = "";
  users.forEach((u) => tbody.append(row(u, me.id)));
}

if (!session.get()) location.href = "/index.html";
else load().catch((e) => { toast(e.message); setTimeout(() => (location.href = "/app.html"), 1500); });
