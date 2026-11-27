package com.tizaia.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Convierte un texto en un vector que representa su significado (embedding), para buscar normativa por sentido y no solo por
 * palabras. Usa el mismo proveedor que el chat ({@code tiza.ai.provider}): Gemini, OpenAI u Ollama (gratis, en servidor
 * propio). Es opcional: solo existe con {@code tiza.rag.embeddings=true}.
 */
@Component
@ConditionalOnProperty(name = "tiza.rag.embeddings", havingValue = "true")
public class EmbeddingClient {

    private final RestClient http;
    private final boolean gemini;
    private final boolean keyRequired;
    private final String apiKey;
    private final String model;

    public EmbeddingClient(@Value("${tiza.ai.provider:gemini}") String provider,
                           @Value("${tiza.rag.embedding-model:}") String model,
                           @Value("${tiza.gemini.api-key:}") String geminiKey,
                           @Value("${tiza.gemini.base-url:https://generativelanguage.googleapis.com}") String geminiUrl,
                           @Value("${tiza.openai.api-key:}") String openaiKey,
                           @Value("${tiza.openai.base-url:}") String openaiUrl) {
        boolean ollama = "ollama".equals(provider);
        this.gemini = !ollama && !"openai".equals(provider);
        String base = gemini ? geminiUrl : !openaiUrl.isBlank() ? openaiUrl : ollama ? "http://localhost:11434" : "https://api.openai.com";
        this.apiKey = gemini ? geminiKey : openaiKey;
        this.keyRequired = !ollama;
        this.model = !model.isBlank() ? model : gemini ? "gemini-embedding-001" : ollama ? "nomic-embed-text" : "text-embedding-3-small";
        var f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(5));
        f.setReadTimeout(Duration.ofSeconds(20));
        this.http = RestClient.builder().baseUrl(base.replaceAll("/+$", "")).requestFactory(f).build();
    }

    public String model() { return model; }

    /** @return el vector del texto, normalizado a longitud 1 (así el producto punto es la similitud coseno). */
    public float[] embed(String text) {
        if (keyRequired && (apiKey == null || apiKey.isBlank())) throw new ApiException(503, "El servicio de IA no está configurado");
        JsonNode values;
        try {
            if (gemini) {
                JsonNode r = http.post().uri("/v1beta/models/{m}:embedContent", model).header("x-goog-api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("content", Map.of("parts", List.of(Map.of("text", text))))).retrieve().body(JsonNode.class);
                values = r == null ? null : r.path("embedding").path("values");
            } else {
                var spec = http.post().uri("/v1/embeddings").contentType(MediaType.APPLICATION_JSON).body(Map.of("model", model, "input", text));
                if (apiKey != null && !apiKey.isBlank()) spec = spec.header("Authorization", "Bearer " + apiKey);
                JsonNode r = spec.retrieve().body(JsonNode.class);
                values = r == null ? null : r.path("data").path(0).path("embedding");
            }
        } catch (RuntimeException e) {
            throw new ApiException(502, "No se pudo calcular el significado del texto");
        }
        if (values == null || !values.isArray() || values.isEmpty()) throw new ApiException(502, "La IA no devolvió un vector");
        float[] v = new float[values.size()];
        double norm = 0;
        for (int i = 0; i < v.length; i++) { v[i] = (float) values.get(i).asDouble(); norm += (double) v[i] * v[i]; }
        norm = Math.sqrt(norm);
        if (norm == 0) throw new ApiException(502, "La IA devolvió un vector vacío");
        for (int i = 0; i < v.length; i++) v[i] /= (float) norm;
        return v;
    }
}