// Revisión automática de accesibilidad (axe-core, WCAG 2.1 A y AA) y de reflujo en pantallas angostas (WCAG 1.4.10).
// Es un apoyo: no sustituye las pruebas con lector de pantalla (NVDA, VoiceOver) ni el zoom real.
const { test, expect } = require("@playwright/test");
const AxeBuilder = require("@axe-core/playwright").default;
const { sessionPage } = require("./helpers");

const PUBLICAS = ["/", "/acceso.html", "/terminos.html", "/privacidad.html", "/recuperar.html"];
const PRIVADAS = ["/app.html", "/cuenta.html"];

async function graves(page) {
  const r = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"]).analyze();
  return r.violations.filter((v) => ["serious", "critical"].includes(v.impact))
    .map((v) => `${v.id} (${v.impact}): ${v.nodes.slice(0, 3).map((n) => n.target.join(" ") + " :: " + (n.any[0]?.message || n.failureSummary || "").replace(/\s+/g, " ").slice(0, 160)).join(" | ")}`);
}
const desborda = (page) => page.evaluate(() => ({ sw: document.documentElement.scrollWidth, vw: window.innerWidth }));

test.describe("páginas públicas", () => {
  for (const url of PUBLICAS) {
    test(`axe: ${url} no tiene problemas graves`, async ({ page }) => {
      await page.goto(url);
      // espera a que terminen las animaciones del ejemplo: a medio aparecer el texto está transparente y el contraste no es el real
      await page.waitForFunction(() => document.getAnimations().every((a) => a.playState === "finished"), null, { timeout: 15_000 });
      expect(await graves(page)).toEqual([]);
    });
    for (const width of [320, 640]) {
      test(`reflujo a ${width}px: ${url} no se desborda`, async ({ page }) => {
        await page.setViewportSize({ width, height: 800 });
        await page.goto(url);
        await page.waitForLoadState("networkidle");
        const { sw, vw } = await desborda(page);
        expect(sw, `${url} a ${width}px`).toBeLessThanOrEqual(vw + 1);
      });
    }
  }
});

test.describe("páginas con sesión", () => {
  test.describe.configure({ mode: "serial" });
  const getPage = sessionPage(test, ".auth/a11y.json");
  for (const url of PRIVADAS) {
    test(`axe: ${url} no tiene problemas graves`, async () => {
      const page = getPage();
      await page.setViewportSize({ width: 1280, height: 800 });
      await page.goto(url);
      await page.waitForLoadState("networkidle");
      expect(await graves(page)).toEqual([]);
    });
    for (const width of [320, 640]) {
      test(`reflujo a ${width}px: ${url} no se desborda`, async () => {
        const page = getPage();
        await page.setViewportSize({ width, height: 800 });
        await page.goto(url);
        await page.waitForLoadState("networkidle");
        const { sw, vw } = await desborda(page);
        expect(sw, `${url} a ${width}px`).toBeLessThanOrEqual(vw + 1);
      });
    }
  }
});
// Preferencias del sistema: alto contraste (Windows) y movimiento reducido.
test.describe("preferencias de accesibilidad del sistema", () => {
  test("en alto contraste los botones y las etiquetas conservan un borde visible", async ({ page }) => {
    await page.emulateMedia({ forcedColors: "active" });
    await page.goto("/acceso.html");
    const borde = await page.evaluate(() => parseFloat(getComputedStyle(document.querySelector("#login-form .btn")).borderTopWidth));
    expect(borde).toBeGreaterThan(0);
    await page.goto("/");
    const { sw, vw } = await desborda(page);
    expect(sw).toBeLessThanOrEqual(vw + 1);
  });

  test("con movimiento reducido el ejemplo de la portada no se anima", async ({ page }) => {
    await page.emulateMedia({ reducedMotion: "reduce" });
    await page.goto("/");
    const animacion = await page.evaluate(() => getComputedStyle(document.querySelector(".a-line")).animationName);
    expect(animacion).toBe("none");
  });
});