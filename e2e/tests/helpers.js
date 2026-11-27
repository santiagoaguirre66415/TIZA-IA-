const fs = require("fs");

/**
 * Un navegador con la sesión guardada, compartido por todas las pruebas de un archivo. El token de renovación de Tiza.ia rota
 * en cada uso y reutilizar uno viejo cierra la sesión (detección de robo): por eso la sesión NO se vuelve a cargar del archivo
 * en cada prueba, sino que vive en un solo contexto durante todo el archivo.
 */
function sessionPage(test, stateFile) {
  const holder = {};
  test.beforeAll(async ({ browser }) => {
    holder.context = await browser.newContext({ storageState: stateFile, baseURL: "http://localhost:8092", locale: "es-CO" });
    holder.page = await holder.context.newPage();
  });
  test.afterAll(async () => { await holder.context?.close(); });
  return () => holder.page;
}

const emailOf = (stateFile) => JSON.parse(fs.readFileSync(stateFile, "utf8")).email;

module.exports = { sessionPage, emailOf };