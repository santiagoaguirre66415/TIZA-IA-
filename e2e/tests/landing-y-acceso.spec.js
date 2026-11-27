const { test, expect } = require("@playwright/test");

test("la landing explica el producto y lleva a crear la cuenta", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toContainText("Orientación legal");
  await expect(page.getByRole("heading", { name: "Planes" })).toBeVisible();
  await page.getByRole("link", { name: "Crear cuenta" }).first().click();
  await expect(page).toHaveURL(/acceso\.html\?registro/);
  await expect(page.getByRole("tab", { name: "Crear cuenta" })).toHaveAttribute("aria-selected", "true");
});

test("un registro nuevo entra a la app y ve los primeros pasos", async ({ page }) => {
  await page.goto("/acceso.html?registro");
  await page.locator("#reg-name").fill("Rector Nuevo");
  await page.locator("#reg-institution").fill("IE Nueva");
  await page.locator("#reg-email").fill(`nuevo-${Date.now()}@e2e.test`);
  await page.locator("#reg-password").fill("Clave-E2E-segura-2026");
  await page.locator("#reg-terms").check();
  await page.locator("#register-form").getByRole("button", { name: "Crear cuenta" }).click();
  await expect(page).toHaveURL(/app\.html/);
  await expect(page.getByRole("heading", { name: "Empieza en tres pasos" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Elegir plan" })).toBeVisible();
});

test("la contraseña se puede mostrar y el indicador de fortaleza orienta", async ({ page }) => {
  await page.goto("/acceso.html?registro");
  const pw = page.locator("#reg-password");
  await expect(pw).toHaveAttribute("type", "password");
  await pw.fill("corta");
  await expect(page.locator(".pw-meter")).toContainText("Muy corta");
  await pw.fill("Clave-E2E-segura-2026!");
  await expect(page.locator(".pw-meter")).toContainText("fuerte");
  await page.getByRole("button", { name: "Mostrar la contraseña" }).last().click();
  await expect(pw).toHaveAttribute("type", "text");
});

test("una contraseña incorrecta muestra un mensaje claro y no revela si el correo existe", async ({ page }) => {
  await page.goto("/acceso.html");
  await page.locator("#login-email").fill("nadie@e2e.test");
  await page.locator("#login-password").fill("incorrecta-123456");
  await page.locator("#login-form").getByRole("button", { name: "Ingresar" }).click();
  await expect(page.locator("#msg")).toContainText("Correo o contraseña incorrectos");
});