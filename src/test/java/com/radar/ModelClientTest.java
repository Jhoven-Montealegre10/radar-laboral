package com.radar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientResponseException;

import static org.junit.jupiter.api.Assertions.*;

class ModelClientTest {
    private record Request(String method, String path, String authorization, JsonNode body) {}

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<Request> request = new AtomicReference<>();
    private HttpServer server;
    private String base;
    private volatile String response;
    private volatile int status;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                request.set(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        exchange.getRequestHeaders().getFirst("Authorization"), mapper.readTree(exchange.getRequestBody())));
                byte[] body = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        status = 200;
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void ollamaUsesFormatOnlyForJsonCalls() {
        response = "{\"message\":{\"content\":\"respuesta Ollama\"}}";
        var client = new ModelClient("ollama", "", UUID.randomUUID().toString());

        assertEquals("respuesta Ollama", client.chat(endpoint(base), "Sistema", "Entrada", true));
        Request json = checkRequest("/api/chat", null, "Sistema");
        assertEquals("json", json.body().path("format").asText());
        assertFalse(json.body().has("response_format"));

        assertEquals("respuesta Ollama", client.chat(endpoint(base), "Sistema", "Entrada", false));
        Request text = checkRequest("/api/chat", null, "Sistema");
        assertFalse(text.body().has("format"));
        assertFalse(text.body().has("response_format"));
    }

    @Test
    void openAiUsesTheConfiguredBaseAndSendsBearerAndJsonFormat() {
        response = "{\"choices\":[{\"message\":{\"content\":\"respuesta compatible\"}}]}";
        String key = UUID.randomUUID().toString();
        var client = new ModelClient("openai", base + "/v1/", key);

        assertEquals("respuesta compatible",
                client.chat(endpoint("URL de Ollama ignorada"), "Responde en JSON", "Entrada", true));
        Request posted = checkRequest("/v1/chat/completions", "Bearer " + key, "Responde en JSON");
        assertEquals("json_object", posted.body().path("response_format").path("type").asText());
        assertFalse(posted.body().has("format"));
    }

    @Test
    void openAiOmitsBearerAndResponseFormatForPlainTextWithoutAKey() {
        response = "{\"choices\":[{\"message\":{\"content\":\"texto\"}}]}";
        var client = new ModelClient("openai", base + "/v1", "");

        assertEquals("texto", client.chat(endpoint(""), "Sistema", "Entrada", false));
        Request posted = checkRequest("/v1/chat/completions", null, "Sistema");
        assertFalse(posted.body().has("response_format"));
        assertFalse(posted.body().has("format"));
    }

    @Test
    void openAiRejectsJsonModeUnlessAPromptMentionsJson() {
        var client = new ModelClient("openai", base + "/v1", "");

        assertThrows(IllegalArgumentException.class,
                () -> client.chat(endpoint(""), "Devuelve un objeto", "texto jsonificado", true));
        assertNull(request.get());
    }

    @Test
    void httpErrorsKeepTheStatusWithoutEchoingTheKey() {
        String key = UUID.randomUUID().toString();
        status = 401;
        response = "{\"error\":\"Bearer " + key + "\"}";
        var client = new ModelClient("openai", base + "/v1", key);

        var error = assertThrows(RestClientResponseException.class,
                () -> client.chat(endpoint(""), "Sistema", "Entrada", false));

        assertEquals(401, error.getStatusCode().value());
        assertEquals("", error.getResponseBodyAsString());
        var trace = new StringWriter();
        error.printStackTrace(new PrintWriter(trace));
        assertFalse(trace.toString().contains(key));
        checkRequest("/v1/chat/completions", "Bearer " + key, "Sistema");
    }

    @Test
    void disabledModelDoesNotMakeARequest() {
        var client = new ModelClient("ollama", "", "");
        var disabled = new ModelClient.ModelEndpoint("", base, Duration.ofSeconds(2));

        assertThrows(IllegalStateException.class, () -> client.chat(disabled, "Sistema", "Entrada", false));
        assertNull(request.get());
    }

    private static ModelClient.ModelEndpoint endpoint(String url) {
        return new ModelClient.ModelEndpoint("modelo-prueba", url, Duration.ofSeconds(3));
    }

    private Request checkRequest(String path, String authorization, String systemPrompt) {
        Request posted = request.get();
        assertNotNull(posted);
        assertEquals("POST", posted.method());
        assertEquals(path, posted.path());
        assertEquals(authorization, posted.authorization());
        assertEquals("modelo-prueba", posted.body().path("model").asText());
        assertFalse(posted.body().path("stream").asBoolean(true));
        var messages = posted.body().path("messages");
        assertEquals(2, messages.size());
        assertEquals("system", messages.path(0).path("role").asText());
        assertEquals(systemPrompt, messages.path(0).path("content").asText());
        assertEquals("user", messages.path(1).path("role").asText());
        assertEquals("Entrada", messages.path(1).path("content").asText());
        return posted;
    }
}
