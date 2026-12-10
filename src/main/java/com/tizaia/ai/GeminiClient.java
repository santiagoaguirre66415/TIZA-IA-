package com.tizaia.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Cliente REST de Google AI Studio (Gemini) – RF-02. Nunca registra el contenido de los prompts. */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "tiza.ai.provider", havingValue = "gemini", matchIfMissing = true)
public class GeminiClient implements AiClient {

    /** Un turno de la conversación. role: "user" o "model". */
    public record Turn(String role, String text) {}

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    private final RestClient http;
    private final String apiKey;
    private final String model;
    private final double temperature;

    public GeminiClient(@Value("${tiza.gemini.api-key:}") String apiKey,
                        @Value("${tiza.gemini.model:gemini-3.5-flash-lite}") String model,
                        @Value("${tiza.gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
                        @Value("${tiza.gemini.temperature:0.2}") double temperature) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(90));
        this.http = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
        this.apiKey = apiKey;
        this.model = model;
        this.temperature = Math.max(0.0, Math.min(2.0, temperature));
    }

    @Override
    public String generate(String systemInstruction, List<Turn> turns) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new ApiException(503, "El servicio de IA no está configurado (falta GEMINI_API_KEY).");
        }
        Map<String, Object> body = Map.of(
                "system_instruction", Map.of("parts", List.of(Map.of("text", systemInstruction))),
                "generationConfig", Map.of("temperature", temperature),
                "contents", turns.stream()
                        .map(t -> Map.of("role", t.role(), "parts", List.of(Map.of("text", t.text()))))
                        .toList());
        try {
            JsonNode res = http.post()
                    .uri("/v1beta/models/{model}:generateContent", model)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            StringBuilder out = new StringBuilder();
            for (JsonNode part : res.path("candidates").path(0).path("content").path("parts")) {
                out.append(part.path("text").asText(""));
            }
            if (out.isEmpty()) throw new ApiException(502, "La IA no devolvió una respuesta. Intenta reformular la consulta.");
            return out.toString();
        } catch (RestClientResponseException e) {
            log.warn("Gemini respondió HTTP {}", e.getStatusCode().value());
            throw new ApiException(502, "El servicio de IA devolvió un error (" + e.getStatusCode().value() + "). Intenta de nuevo.");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("No se pudo contactar a Gemini: {}", e.getClass().getSimpleName());
            throw new ApiException(502, "No se pudo contactar al servicio de IA.");
        }
    }

    /**
     * Igual que {@link #generate} pero entrega la respuesta por trozos a medida que Gemini la produce
     * (streamGenerateContent con SSE). Devuelve el texto completo para poder guardarlo.
     */
    @Override
    public String stream(String systemInstruction, List<Turn> turns, java.util.function.Consumer<String> onChunk) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new ApiException(503, "El servicio de IA no está configurado (falta GEMINI_API_KEY).");
        }
        Map<String, Object> body = Map.of(
                "system_instruction", Map.of("parts", List.of(Map.of("text", systemInstruction))),
                "generationConfig", Map.of("temperature", temperature),
                "contents", turns.stream()
                        .map(t -> Map.of("role", t.role(), "parts", List.of(Map.of("text", t.text()))))
                        .toList());
        try {
            return http.post()
                    .uri("/v1beta/models/{model}:streamGenerateContent?alt=sse", model)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((request, response) -> {
                        if (response.getStatusCode().isError()) {
                            log.warn("Gemini (streaming) respondió HTTP {}", response.getStatusCode().value());
                            throw new ApiException(502, "El servicio de IA devolvió un error (" + response.getStatusCode().value() + "). Intenta de nuevo.");
                        }
                        StringBuilder all = new StringBuilder();
                        try (java.io.BufferedReader in = new java.io.BufferedReader(
                                new java.io.InputStreamReader(response.getBody(), java.nio.charset.StandardCharsets.UTF_8))) {
                            for (String line; (line = in.readLine()) != null; ) {
                                if (!line.startsWith("data:")) continue;
                                String payload = line.substring(5).trim();
                                if (payload.isEmpty() || payload.equals("[DONE]")) continue;
                                for (JsonNode part : JSON.readTree(payload).path("candidates").path(0).path("content").path("parts")) {
                                    String text = part.path("text").asText("");
                                    if (text.isEmpty()) continue;
                                    all.append(text);
                                    onChunk.accept(text);
                                }
                            }
                        }
                        if (all.isEmpty()) throw new ApiException(502, "La IA no devolvió una respuesta. Intenta reformular la consulta.");
                        return all.toString();
                    });
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            // Un fallo del consumidor (por ejemplo, el navegador cerró la conexión) también corta la generación
            log.warn("El streaming de Gemini se interrumpió: {}", e.getClass().getSimpleName());
            throw new ApiException(502, "No se pudo completar la respuesta del servicio de IA.");
        }
    }
}
