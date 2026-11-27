package com.tizaia.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tizaia.ai.GeminiClient.Turn;
import com.tizaia.web.ApiException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Cliente para OpenAI y para Ollama (que expone el mismo protocolo "POST /v1/chat/completions"). Ollama corre en un
 * servidor propio y no cuesta por uso, lo que encaja con la restricción de costo cero (RNF-07). No registra el contenido
 * de los prompts.
 */
@Component
@ConditionalOnExpression("'${tiza.ai.provider:gemini}' == 'openai' or '${tiza.ai.provider:gemini}' == 'ollama'")
public class OpenAiCompatibleClient implements AiClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClient.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final RestClient http;
    private final String apiKey;
    private final String model;
    private final boolean keyRequired;

    public OpenAiCompatibleClient(@Value("${tiza.ai.provider:gemini}") String provider,
                                  @Value("${tiza.openai.api-key:}") String apiKey,
                                  @Value("${tiza.openai.model:}") String model,
                                  @Value("${tiza.openai.base-url:}") String baseUrl) {
        boolean ollama = "ollama".equals(provider);
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(180)); // un modelo local puede tardar más en empezar
        String base = !baseUrl.isBlank() ? baseUrl : ollama ? "http://localhost:11434" : "https://api.openai.com";
        this.http = RestClient.builder().baseUrl(base.replaceAll("/+$", "")).requestFactory(factory).build();
        this.apiKey = apiKey;
        this.model = !model.isBlank() ? model : ollama ? "llama3.1" : "gpt-4o-mini";
        this.keyRequired = !ollama;
    }

    @Override
    public String generate(String systemInstruction, List<Turn> turns) {
        checkKey();
        try {
            JsonNode res = request(systemInstruction, turns, false).retrieve().body(JsonNode.class);
            String text = res == null ? "" : res.path("choices").path(0).path("message").path("content").asText("");
            if (text.isEmpty()) throw new ApiException(502, "La IA no devolvió una respuesta. Intenta reformular la consulta.");
            return text;
        } catch (RestClientResponseException e) {
            log.warn("El proveedor de IA respondió HTTP {}", e.getStatusCode().value());
            throw new ApiException(502, "El servicio de IA devolvió un error (" + e.getStatusCode().value() + "). Intenta de nuevo.");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("No se pudo contactar al proveedor de IA: {}", e.getClass().getSimpleName());
            throw new ApiException(502, "No se pudo contactar al servicio de IA.");
        }
    }

    @Override
    public String stream(String systemInstruction, List<Turn> turns, Consumer<String> onChunk) {
        checkKey();
        try {
            return request(systemInstruction, turns, true).exchange((req, response) -> {
                if (response.getStatusCode().isError()) {
                    log.warn("El proveedor de IA (streaming) respondió HTTP {}", response.getStatusCode().value());
                    throw new ApiException(502, "El servicio de IA devolvió un error (" + response.getStatusCode().value() + "). Intenta de nuevo.");
                }
                StringBuilder all = new StringBuilder();
                try (BufferedReader in = new BufferedReader(new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
                    for (String line; (line = in.readLine()) != null; ) {
                        if (!line.startsWith("data:")) continue;
                        String payload = line.substring(5).trim();
                        if (payload.isEmpty()) continue;
                        if (payload.equals("[DONE]")) break;
                        String text = JSON.readTree(payload).path("choices").path(0).path("delta").path("content").asText("");
                        if (text.isEmpty()) continue;
                        all.append(text);
                        onChunk.accept(text);
                    }
                }
                if (all.isEmpty()) throw new ApiException(502, "La IA no devolvió una respuesta. Intenta reformular la consulta.");
                return all.toString();
            });
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("El streaming del proveedor de IA se interrumpió: {}", e.getClass().getSimpleName());
            throw new ApiException(502, "No se pudo completar la respuesta del servicio de IA.");
        }
    }

    private RestClient.RequestBodySpec request(String system, List<Turn> turns, boolean stream) {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", system));
        for (Turn t : turns) messages.add(Map.of("role", "model".equals(t.role()) ? "assistant" : "user", "content", t.text()));
        RestClient.RequestBodySpec spec = http.post().uri("/v1/chat/completions").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "messages", messages, "stream", stream));
        if (apiKey != null && !apiKey.isBlank()) spec = spec.header("Authorization", "Bearer " + apiKey);
        return spec;
    }

    private void checkKey() {
        if (keyRequired && (apiKey == null || apiKey.isBlank())) {
            throw new ApiException(503, "El servicio de IA no está configurado (falta TIZA_OPENAI_API_KEY).");
        }
    }
}