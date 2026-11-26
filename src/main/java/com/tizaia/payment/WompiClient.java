package com.tizaia.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Integración con Wompi (Bancolombia): Web Checkout con firma de integridad, consulta de transacciones y
 * verificación de eventos (webhooks). La app nunca recibe ni guarda datos de tarjeta (RNF-03).
 * Docs: https://docs.wompi.co
 */
@Component
public class WompiClient {

    private static final Logger log = LoggerFactory.getLogger(WompiClient.class);
    public static final String CURRENCY = "COP";

    private final String publicKey;
    private final String integritySecret;
    private final String eventsSecret;
    private final String checkoutUrl;
    private final RestClient http;

    public WompiClient(@Value("${tiza.wompi.public-key:}") String publicKey,
                       @Value("${tiza.wompi.integrity-secret:}") String integritySecret,
                       @Value("${tiza.wompi.events-secret:}") String eventsSecret,
                       @Value("${tiza.wompi.api-url:https://sandbox.wompi.co/v1}") String apiUrl,
                       @Value("${tiza.wompi.checkout-url:https://checkout.wompi.co/p/}") String checkoutUrl) {
        this.publicKey = publicKey;
        this.integritySecret = integritySecret;
        this.eventsSecret = eventsSecret;
        this.checkoutUrl = checkoutUrl;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(5).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(10).toMillis());
        this.http = RestClient.builder().baseUrl(apiUrl).requestFactory(factory).build();
        if (!configured()) log.warn("Wompi no está configurado (TIZA_WOMPI_*): pasarela SIMULADA, solo válida en localhost.");
    }

    public boolean configured() {
        return !publicKey.isBlank() && !integritySecret.isBlank() && !eventsSecret.isBlank();
    }

    /** URL del Web Checkout de Wompi con la firma de integridad (impide alterar monto o referencia). */
    public String checkoutUrl(String reference, long amountCop, String redirectUrl, String customerEmail) {
        long cents = amountCop * 100;
        String signature = sha256Hex(reference + cents + CURRENCY + integritySecret);
        return checkoutUrl + "?public-key=" + enc(publicKey)
                + "&currency=" + CURRENCY
                + "&amount-in-cents=" + cents
                + "&reference=" + enc(reference)
                + "&signature:integrity=" + signature   // ':' literal, tal como lo documenta Wompi
                + "&redirect-url=" + enc(redirectUrl)
                + "&customer-data:email=" + enc(customerEmail);
    }

    /** Consulta la transacción directamente a Wompi: la fuente de verdad, no lo que diga el navegador. */
    public JsonNode fetchTransaction(String transactionId) {
        try {
            JsonNode res = http.get().uri("/transactions/{id}", transactionId).retrieve().body(JsonNode.class);
            return res == null ? null : res.path("data");
        } catch (RestClientException e) {
            log.warn("No se pudo consultar la transacción en Wompi: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Verifica el checksum de un evento: SHA256(valores de signature.properties + timestamp + events secret).
     * Comparación en tiempo constante.
     */
    public boolean verifyEvent(JsonNode event) {
        if (!configured() || event == null) return false;
        JsonNode sig = event.path("signature");
        JsonNode props = sig.path("properties");
        String checksum = sig.path("checksum").asText("");
        if (!props.isArray() || checksum.isBlank() || !event.hasNonNull("timestamp")) return false;
        StringBuilder sb = new StringBuilder();
        List<String> paths = new ArrayList<>();
        props.forEach(p -> paths.add(p.asText()));
        for (String path : paths) {
            JsonNode node = event.path("data");
            for (String part : path.split("\\.")) node = node.path(part);
            if (node.isMissingNode() || node.isNull()) return false;
            sb.append(node.asText());
        }
        sb.append(event.get("timestamp").asText()).append(eventsSecret);
        return MessageDigest.isEqual(sha256Hex(sb.toString()).getBytes(StandardCharsets.UTF_8),
                checksum.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
