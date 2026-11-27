const { test, expect } = require("@playwright/test");
const { PASSWORD } = require("../global-setup");
const { sessionPage, emailOf } = require("./helpers");

const getPage = sessionPage(test, ".auth/borrar.json");

test("eliminar la cuenta exige confirmación y después no se puede volver a entrar", async () => {
  const page = getPage();
  await page.goto("/cuenta.html");
  await page.getByRole("button", { name: "Eliminar cuenta" }).click();
  const dialog = page.getByRole("dialog", { name: "Eliminar tu cuenta" });
  await dialog.locator("#del-password").fill(PASSWORD);
  await dialog.locator("#del-confirm").fill("no");
  await dialog.getByRole("button", { name: "Eliminar definitivamente" }).click();
  await expect(dialog.locator("#del-msg")).toContainText("ELIMINAR"); // sin la palabra no se borra nada
  await dialog.locator("#del-confirm").fill("ELIMINAR");
  await dialog.getByRole("button", { name: "Eliminar definitivamente" }).click();
  await expect(page).toHaveURL(/cuenta=eliminada/);
  const res = await page.request.post("/api/auth/login", { data: { email: emailOf(".auth/borrar.json"), password: PASSWORD } });
  expect(res.status()).toBe(401);
});