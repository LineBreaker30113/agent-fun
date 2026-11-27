package com.agentfun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A stand-in for api.anthropic.com with canned replies: no key, no network, no cost.
 * Listens on 127.0.0.1 only.
 *
 * <ul>
 *   <li>Agent, new task: thinking + text + two tool calls (get_current_time, list_directory_files).</li>
 *   <li>Agent, after tool results: thinking + a long-winded final answer.</li>
 *   <li>Optimizer (a request without tools): thinking + a short answer.</li>
 * </ul>
 */
public final class FakeAnthropicServer implements AutoCloseable {

    /** One request as received: path, query, headers (names in lower case) and body. */
    public record Received(String path, String query, Map<String, List<String>> headers, JsonNode body) {
        public String header(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private volatile long delayMillis;

    public FakeAnthropicServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/messages", this::handle);            // Anthropic, Ollama
        server.createContext("/anthropic/v1/messages", this::handle);  // Kimi
        server.setExecutor(threads);
        server.start();
    }

    /** Every request with its path and headers, in order. */
    public List<Received> received() {
        return received;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Every request body received, in order. */
    public List<JsonNode> requests() {
        return requests;
    }

    /** The query string of every request, in order. */
    public List<String> queries() {
        return queries;
    }

    /** Makes every reply wait this long, to test Stop. */
    public void setDelayMillis(long delayMillis) {
        this.delayMillis = delayMillis;
    }

    private void handle(HttpExchange exchange) throws IOException {
        JsonNode request = JSON.readTree(exchange.getRequestBody());
        Map<String, List<String>> headers = new HashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), List.copyOf(values)));
        String query = String.valueOf(exchange.getRequestURI().getQuery());
        received.add(new Received(exchange.getRequestURI().getPath(), query, headers, request));
        requests.add(request);
        queries.add(query);
        byte[] body = JSON.writeValueAsBytes(reply(request, requests.size()));
        try {
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("request-id", "req_fake_" + requests.size());
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        } catch (IOException | InterruptedException e) {
            // The client gave up (Stop pressed): nothing to do.
        } finally {
            exchange.close();
        }
    }

    private static ObjectNode reply(JsonNode request, int number) {
        String model = request.path("model").asText();
        if (!request.has("tools")) {
            return message(number, model, "end_turn",
                    thinking("The answer says two things: the time and the file list. I'll keep both."),
                    text("It's 15:30 on 26 November 2026. The folder holds pom.xml, README.md and src/."));
        }
        JsonNode messages = request.path("messages");
        JsonNode last = messages.get(messages.size() - 1);
        boolean afterToolResults = false;
        for (JsonNode block : last.path("content")) {
            afterToolResults |= "tool_result".equals(block.path("type").asText());
        }
        if (!afterToolResults) {
            return message(number, model, "tool_use",
                    thinking("I need the current time and the file list, so I'll call two tools."),
                    text("Let me check both."),
                    toolUse("toolu_" + number + "a", "get_current_time", JSON.createObjectNode()),
                    toolUse("toolu_" + number + "b", "list_directory_files",
                            JSON.createObjectNode().put("relative_path", ".")));
        }
        return message(number, model, "end_turn",
                thinking("Both tools answered. Now I'll write the final answer."),
                text("I have checked both things for you. According to the system clock, the current local time "
                        + "is 15:30 on 26 November 2026. As for the files, the current directory contains the "
                        + "following entries: a file called pom.xml, a file called README.md, and a folder called src."));
    }

    private static ObjectNode message(int number, String model, String stopReason, ObjectNode... blocks) {
        ObjectNode message = JSON.createObjectNode();
        message.put("id", "msg_fake_" + number);
        message.put("type", "message");
        message.put("role", "assistant");
        message.put("model", model);
        ArrayNode content = message.putArray("content");
        for (ObjectNode block : blocks) {
            content.add(block);
        }
        message.put("stop_reason", stopReason);
        message.putNull("stop_sequence");
        ObjectNode usage = message.putObject("usage");
        usage.put("input_tokens", 800 + 37 * number);
        usage.put("output_tokens", 60 + 11 * number);
        usage.put("cache_read_input_tokens", number > 1 ? 512 : 0);
        usage.put("cache_creation_input_tokens", 128);
        return message;
    }

    private static ObjectNode thinking(String text) {
        return JSON.createObjectNode().put("type", "thinking").put("thinking", text).put("signature", "fake-signature");
    }

    private static ObjectNode text(String text) {
        return JSON.createObjectNode().put("type", "text").put("text", text);
    }

    private static ObjectNode toolUse(String id, String name, ObjectNode input) {
        ObjectNode block = JSON.createObjectNode().put("type", "tool_use").put("id", id).put("name", name);
        block.set("input", input);
        return block;
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }
}
