const { defineConfig } = require("@playwright/test");

module.exports = defineConfig({
  testDir: "./tests",
  globalSetup: require.resolve("./global-setup.js"),
  timeout: 45_000,
  expect: { timeout: 10_000 },
  fullyParallel: false, // comparten una base en memoria y un solo servidor
  workers: 1,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : "list",
  use: {
    baseURL: "http://localhost:8092",
    locale: "es-CO",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
  webServer: [
    { command: "node fake-gemini.js", port: 9099, reuseExistingServer: !process.env.CI },
    { command: "node start-app.js", port: 8092, timeout: 180_000, reuseExistingServer: !process.env.CI, stdout: "pipe", stderr: "pipe" },
  ],
});