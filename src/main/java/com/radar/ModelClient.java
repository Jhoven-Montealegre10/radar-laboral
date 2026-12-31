package com.radar;

import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

@Component
class ModelClient {
    record ModelEndpoint(String model, String url, Duration timeout) {}

    private static final Pattern JSON_WORD = Pattern.compile("\\bJSON\\b", Pattern.CASE_INSENSITIVE);
    private final boolean openAi;
    private final String openAiBaseUrl;
    private final String apiKey;

    ModelClient(@Value("${app.ai.provider:ollama}") String provider,
                @Value("${app.ai.openai-base-url:https://api.openai.com/v1}") String openAiBaseUrl,
                @Value("${app.ai.openai-api-key:}") String apiKey) {
        this.openAi = switch (provider.strip()) {
            case "ollama" -> false;
            case "openai" -> true;
            default -> throw new IllegalArgumentException("AI_PROVIDER debe ser ollama u openai.");
        };
        this.openAiBaseUrl = openAiBaseUrl;
        this.apiKey = apiKey.strip();
        if (openAi && this.apiKey.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("OPENAI_API_KEY no es válida.");
        }
    }

    String chat(ModelEndpoint endpoint, String systemPrompt, String userPrompt, boolean json) {
        if (endpoint.model().isBlank()) {
            throw new IllegalStateException("El modelo de IA no está habilitado.");
        }
        var payload = new LinkedHashMap<String, Object>();
        payload.put("model", endpoint.model());
        payload.put("stream", false);
        payload.put("messages", List.of(Map.of("role", "system", "content", systemPrompt),
                                      Map.of("role", "user", "content", userPrompt)));
        if (json) {
            if (openAi) {
                if (!JSON_WORD.matcher(systemPrompt).find() && !JSON_WORD.matcher(userPrompt).find()) {
                    throw new IllegalArgumentException("El prompt debe mencionar JSON para solicitar ese formato.");
                }
                payload.put("response_format", Map.of("type", "json_object"));
            } else {
                payload.put("format", "json");
            }
        }

        var factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws java.io.IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(endpoint.timeout());
        URI uri = chatUri(endpoint);
        try {
            var request = RestClient.builder().requestFactory(factory).build().post()
                    .uri(uri).contentType(MediaType.APPLICATION_JSON).body(payload);
            if (openAi && !apiKey.isBlank()) request.headers(headers -> headers.setBearerAuth(apiKey));
            var response = request.retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (ignored, failed) -> {
                        var status = failed.getStatusCode();
                        // Provider error bodies and headers can echo credentials.
                        throw new RestClientResponseException("El proveedor de IA devolvió HTTP " + status.value(),
                                status, "", null, new byte[0], null);
                    })
                    .body(JsonNode.class);
            if (response == null) return "";
            JsonNode message = openAi ? response.path("choices").path(0).path("message") : response.path("message");
            String text = message.path("content").asText("");
            if (openAi && !apiKey.isBlank() && text.contains(apiKey)) {
                throw new RestClientException("La respuesta del proveedor de IA contiene datos reservados.");
            }
            return text;
        } catch (RestClientResponseException statusError) {
            throw statusError;
        } catch (RestClientException transportError) {
            throw new RestClientException("No se pudo leer la respuesta del proveedor de IA.");
        }
    }

    private URI chatUri(ModelEndpoint endpoint) {
        try {
            URI base = URI.create(openAi ? openAiBaseUrl.strip() : endpoint.url());
            if (!openAi) return base.resolve("/api/chat");
            if (base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                    || !("https".equalsIgnoreCase(base.getScheme()) || "http".equalsIgnoreCase(base.getScheme()))
                    || (!apiKey.isBlank() && base.toString().contains(apiKey))) {
                throw new IllegalArgumentException();
            }
            return URI.create(base.toString().replaceFirst("/+$", "") + "/chat/completions");
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("La URL base del proveedor de IA no es válida.");
        }
    }
}
