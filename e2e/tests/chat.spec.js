const { test, expect } = require("@playwright/test");
const { sessionPage } = require("./helpers");

test.describe.configure({ mode: "serial" });
const getPage = sessionPage(test, ".auth/chat.json");
const lastAnswer = (page) => page.locator(".row.model .bubble").last();

test("consultar con streaming, valorar, regenerar, renombrar y buscar en el historial", async () => {
  const page = getPage();
  await page.goto("/app.html");
  await expect(page.locator("#plan-badge")).toContainText("consultas");

  await page.locator("#prompt").fill("¿Cómo manejo un caso de acoso entre estudiantes?");
  await page.getByRole("button", { name: "Enviar consulta" }).click();
  await expect(lastAnswer(page)).toContainText("Respuesta de prueba");
  // la respuesta llega estructurada y con la nota legal
  await expect(lastAnswer(page).locator("h4").first()).toHaveText("Resumen");
  await expect(lastAnswer(page).locator(".answer-note")).toContainText("no reemplaza la asesoría de un abogado");

  // valorar
  const util = page.getByRole("button", { name: "Me sirvió", exact: true });
  await util.click();
  await expect(util).toHaveAttribute("aria-pressed", "true");

  // regenerar: la respuesta cambia y sigue habiendo una sola
  const before = await lastAnswer(page).innerText();
  await page.getByRole("button", { name: "Regenerar" }).click();
  await expect(lastAnswer(page)).not.toHaveText(before);
  await expect(page.locator(".row.model")).toHaveCount(1);

  // renombrar el caso
  page.once("dialog", (d) => d.accept("Caso de acoso grado 9"));
  await page.getByRole("button", { name: /Renombrar la conversación/ }).first().click();
  await expect(page.locator("#history .open").first()).toHaveText("Caso de acoso grado 9");

  // buscar en el historial
  await page.locator("#history-filter").fill("zzz-nada");
  await expect(page.locator("#history-nomatch")).toBeVisible();
  await page.locator("#history-filter").fill("acoso");
  await expect(page.locator("#history .open")).toHaveCount(1);
});

test("el botón Detener corta una respuesta lenta y devuelve la pregunta a la caja", async () => {
  const page = getPage();
  await page.goto("/app.html");
  await page.locator("#prompt").fill("LENTA pregunta larga");
  await page.getByRole("button", { name: "Enviar consulta" }).click();
  const stop = page.getByRole("button", { name: "Detener la respuesta" });
  await expect(stop).toBeVisible();
  await expect(page.locator(".row.model.streaming .bubble")).toContainText("palabra");
  await stop.click();
  await expect(page.locator(".row.model.error")).toContainText("Detuviste la respuesta");
  await expect(page.locator("#prompt")).toHaveValue("LENTA pregunta larga");
  await expect(stop).toBeHidden();
});

test("un usuario con plan puede descargar sus datos", async () => {
  const page = getPage();
  await page.goto("/cuenta.html");
  await expect(page.locator("#plan-title")).toContainText("Plan Básico");
  const [download] = await Promise.all([page.waitForEvent("download"), page.locator("#btn-export").click()]);
  expect(download.suggestedFilename()).toBe("tiza-mis-datos.json");
});