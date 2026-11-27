// Arranca la aplicación empaquetada (target/tiza-ia-*.jar) con una base en memoria y la IA falsa. Primero: mvn -DskipTests package
const { spawn } = require("child_process");
const fs = require("fs");
const path = require("path");

const targetDir = path.join(__dirname, "..", "target");
const jar = fs.readdirSync(targetDir).find((f) => /^tiza-ia-.*\.jar$/.test(f) && !f.endsWith(".original"));
if (!jar) { console.error("No hay target/tiza-ia-*.jar. Ejecuta: mvn -DskipTests package"); process.exit(1); }

const child = spawn("java", ["-jar", path.join(targetDir, jar)], {
  stdio: "inherit",
  env: {
    ...process.env,
    PORT: "8092",
    DB_URL: "jdbc:h2:mem:e2e;DB_CLOSE_DELAY=-1",
    TIZA_PUBLIC_URL: "http://localhost:8092",
    TIZA_ADMIN_PASSWORD: "Admin-e2e-12345",
    TIZA_JWT_SECRET: "clave-jwt-solo-para-pruebas-e2e-0123456789",
    TIZA_ENC_KEY: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    GEMINI_API_KEY: "clave-falsa",
    GEMINI_BASE_URL: "http://localhost:9099",
  },
});
child.on("exit", (code) => process.exit(code ?? 0));
process.on("SIGTERM", () => child.kill());
process.on("SIGINT", () => child.kill());