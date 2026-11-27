// IA falsa para las pruebas de extremo a extremo: imita la API de Gemini (respuesta completa y streaming SSE).
// Si la pregunta contiene "LENTA" responde despacio, para poder probar el botón Detener.
const http = require("http");
let n = 0;

http.createServer((req, res) => {
  let body = "";
  req.on("data", (c) => (body += c));
  req.on("end", () => {
    const slow = /LENTA/.test(body);
    const answer = ["## Resumen\n", "Respuesta ", "de prueba ", `número ${++n}.\n`, "## Pasos recomendados\n1. Primer paso.\n2. Segundo paso."];
    if (req.url.includes(":streamGenerateContent")) {
      res.writeHead(200, { "Content-Type": "text/event-stream" });
      const parts = slow ? Array.from({ length: 80 }, (_, i) => `palabra${i} `) : answer;
      let i = 0;
      const timer = setInterval(() => {
        if (i >= parts.length) { clearInterval(timer); res.end(); return; }
        res.write("data: " + JSON.stringify({ candidates: [{ content: { parts: [{ text: parts[i++] }] } }] }) + "\n\n");
      }, slow ? 150 : 25);
      res.on("close", () => clearInterval(timer)); // el cliente se fue (por ejemplo, pulsó Detener)
    } else {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ candidates: [{ content: { parts: [{ text: answer.join("") }] } }] }));
    }
  });
}).listen(9099, () => console.log("IA falsa en 9099"));