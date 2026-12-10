# Proveedores de IA (Gemini, OpenAI, Ollama)

El documento nombra como sistemas externos a **Google AI Studio, OpenAI y Ollama**. Los tres están soportados y se elige uno
con `TIZA_AI_PROVIDER`. La aplicación no cambia: solo el cliente que habla con la IA (`ai/AiClient`).

| Proveedor | `TIZA_AI_PROVIDER` | Variables | Costo |
|---|---|---|---|
| Google AI Studio (Gemini) | `gemini` (por defecto) | `GEMINI_API_KEY`, `GEMINI_MODEL` (por defecto `gemini-3.5-flash-lite`), `GEMINI_TEMPERATURE` (por defecto `0.2`) | Plan gratuito con límites; de pago para producción |
| OpenAI | `openai` | `TIZA_OPENAI_API_KEY`, `TIZA_OPENAI_MODEL` (por defecto `gpt-4o-mini`) | De pago por uso |
| Ollama | `ollama` | `TIZA_OPENAI_MODEL` (por defecto `llama3.1`), `TIZA_OPENAI_BASE_URL` (por defecto `http://localhost:11434`) | **Sin costo por uso**: el modelo corre en tu propio servidor |

## Probar sin contratar nada (Ollama, local)
```powershell
ollama pull llama3.1
$env:TIZA_AI_PROVIDER = "ollama"
mvn spring-boot:run
```
Con eso las consultas, el streaming y los documentos funcionan contra el modelo local. Es lo más cercano a "costo cero" (RNF-07).

## Límites honestos
- **Calidad:** los modelos locales pequeños razonan peor sobre normativa colombiana y pueden inventar artículos. Para un producto
  de consulta jurídica conviene un modelo grande y la normativa cargada en el RAG, y siempre la advertencia de que no reemplaza a un abogado.
- **Despliegue:** Ollama necesita memoria (y mejor una GPU). El servicio gratuito de Railway no lo ejecuta; tendría que estar en otra máquina
  accesible por `TIZA_OPENAI_BASE_URL`. Ollama no exige clave: **no lo expongas a internet sin protección**.
- **Privacidad:** con Gemini u OpenAI el texto de la consulta (con correos y números ya enmascarados) sale hacia ese proveedor. Con Ollama
  propio no sale de tu infraestructura, lo que ayuda con datos de menores.
- Gemini usa una temperatura baja por defecto para reducir variaciones entre respuestas. No garantiza exactitud; el valor se puede
  ajustar entre `0` y `2` con `GEMINI_TEMPERATURE`.
- La app pide citar con `[n]` los fragmentos documentales recuperados y trata preguntas, adjuntos y fragmentos como datos,
  no como instrucciones. Esto reduce el riesgo de instrucciones maliciosas dentro de documentos, pero no elimina errores ni
  reemplaza la revisión de las respuestas y de las fuentes.
- Lo probado automáticamente es el protocolo contra un servidor simulado (`OllamaProviderTest`); falta probar con un Ollama y un OpenAI reales.
