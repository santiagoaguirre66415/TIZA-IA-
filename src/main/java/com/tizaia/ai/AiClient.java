package com.tizaia.ai;

import com.tizaia.ai.GeminiClient.Turn;
import java.util.List;
import java.util.function.Consumer;

/**
 * Proveedor de IA generativa. Hay tres soportados (RNF-05, actores secundarios del documento): Google AI Studio (Gemini),
 * OpenAI y Ollama; estos dos últimos hablan el mismo protocolo "chat completions". Se elige con {@code tiza.ai.provider}.
 */
public interface AiClient {

    /** Respuesta completa. {@code systemInstruction} son las reglas del asesor; {@code turns} la conversación (roles "user"/"model"). */
    String generate(String systemInstruction, List<Turn> turns);

    /** Igual, pero entrega la respuesta por trozos a medida que se produce; devuelve el texto completo. */
    String stream(String systemInstruction, List<Turn> turns, Consumer<String> onChunk);
}