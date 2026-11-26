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
public class GeminiClient {

    /** Un turno de la conversación. role: "user" o "model". */
    public record Turn(String role, String text) {}

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

    private final RestClient http;
    private final String apiKey;
    private final String model;

    public GeminiClient(@Value("${tiza.gemini.api-key:}") String apiKey,
                        @Value("${tiza.gemini.model:gemini-2.5-flash}") String model,
                        @Value("${tiza.gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(90));
        this.http = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
        this.apiKey = apiKey;
        this.model = model;
    }

    public String generate(String systemInstruction, List<Turn> turns) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new ApiException(503, "El servicio de IA no está configurado (falta GEMINI_API_KEY).");
        }
        Map<String, Object> body = Map.of(
                "system_instruction", Map.of("parts", List.of(Map.of("text", systemInstruction))),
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
}
