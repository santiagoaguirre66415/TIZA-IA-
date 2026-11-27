// Crea dos usuarios con plan activo (uno para consultar y otro para borrar su cuenta) y guarda su sesión para las pruebas.
const { request } = require("@playwright/test");
const fs = require("fs");
const path = require("path");

const BASE = "http://localhost:8092";
const PASSWORD = "Clave-E2E-segura-2026";

module.exports = async () => {
  const dir = path.join(__dirname, ".auth");
  fs.mkdirSync(dir, { recursive: true });

  const admin = await request.newContext({ baseURL: BASE });
  const login = await admin.post("/api/auth/login", { data: { email: "admin@tiza.local", password: "Admin-e2e-12345" } });
  if (!login.ok()) throw new Error("No se pudo iniciar sesión como administrador: " + login.status());
  const adminToken = (await login.json()).token;

  for (const name of ["chat", "borrar", "a11y"]) {
    const ctx = await request.newContext({ baseURL: BASE });
    const email = `${name}-${Date.now()}@e2e.test`;
    const reg = await ctx.post("/api/auth/register", { data: { name: "Rector " + name, institution: "IE E2E", email, password: PASSWORD, acceptTerms: true } });
    if (!reg.ok()) throw new Error("No se pudo registrar a " + name + ": " + reg.status());
    const user = (await reg.json()).user;
    const plan = await admin.put(`/api/admin/usuarios/${user.id}/plan`, {
      headers: { Authorization: "Bearer " + adminToken }, data: { plan: "BASICO", days: 30 },
    });
    if (!plan.ok()) throw new Error("No se pudo asignar el plan: " + plan.status());
    const state = await ctx.storageState(); // cookie de sesión (refresh)
    state.origins = [{ origin: BASE, localStorage: [{ name: "tiza_hint", value: "1" }] }];
    fs.writeFileSync(path.join(dir, name + ".json"), JSON.stringify({ ...state, email }));
    await ctx.dispose();
  }
  await admin.dispose();
};

module.exports.PASSWORD = PASSWORD;