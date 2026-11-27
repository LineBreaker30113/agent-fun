package com.agentfun;

import com.agentfun.api.AgentControl;
import com.agentfun.api.AgentListener;
import com.agentfun.api.Effort;
import com.agentfun.api.Provider;
import com.agentfun.api.Role;
import com.agentfun.core.AgentSystem;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Runs both agents against {@link FakeAnthropicServer} and checks what they send and report.
 * Plain main method, no test framework:
 *
 * <pre>
 *   ./mvnw -q test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.agentfun.FakeApiCheck
 * </pre>
 */
public final class FakeApiCheck {

    private static int failures;

    public static void main(String[] args) throws Exception {
        try (FakeAnthropicServer server = new FakeAnthropicServer()) {
            AgentControl control = AgentSystem.createWithServer(Provider.ANTHROPIC, server.baseUrl());
            Recorder agent = new Recorder();
            Recorder optimizer = new Recorder();
            control.addListener(Role.AGENT, agent);
            control.addListener(Role.OPTIMIZER, optimizer);
            control.addListener(Role.AGENT, new AgentHooks(Role.AGENT) {
                @Override
                public void onText(String text) {
                    throw new IllegalStateException("a broken hook (expected in this check)");
                }
            });

            System.out.println("1. A full task: two tool calls, final answer, optimizer");
            control.submit("What time is it and what files are here?").get(30, TimeUnit.SECONDS);
            check("agent finished with outcome done", agent.has("onTaskFinished done"));
            check("agent called both tools", agent.has("onToolCall get_current_time") && agent.has("onToolCall list_directory_files"));
            check("both tool results succeeded", agent.count("onToolResult") == 2 && !agent.has("onToolResult error"));
            check("the file list came from the real folder", agent.has("[FILE] pom.xml"));
            check("optimizer finished with the short answer", optimizer.has("onTaskFinished done It's 15:30"));
            check("a broken hook did not stop the agent", agent.has("onTaskFinished done"));
            for (String hook : List.of("onTaskStarted", "onStepStarted", "onRequestJson", "onHttpResponse",
                    "onResponseJson", "onResponseInfo", "onThinking", "onText", "onToolCall", "onToolResult",
                    "onUsage", "onStopReason", "onTaskFinished")) {
                check("agent reported " + hook, agent.has(hook));
            }
            check("thinking summary reached the listener", agent.has("onThinking I need the current time"));
            check("HTTP status and request id reached the listener", agent.has("onHttpResponse 200 req_fake_1"));
            check("usage numbers reached the listener", agent.has("onUsage 837 71 0 128"));
            check("the API key never reaches a listener", agent.noneContains("fake-key-anthropic") && optimizer.noneContains("fake-key-anthropic"));
            check("3 requests: 2 for the agent, 1 for the optimizer", server.requests().size() == 3);
            FakeAnthropicServer.Received firstReceived = server.received().get(0);
            // SDK 3.14 sends apiKey(...) as "Authorization: Bearer" (checked with a probe); the API accepts it.
            check("Anthropic: the Anthropic key is sent (authorization=" + mask(firstReceived.header("authorization")) + ")",
                    "Bearer fake-key-anthropic".equals(firstReceived.header("authorization"))
                            || "fake-key-anthropic".equals(firstReceived.header("x-api-key")));
            check("Anthropic: path /v1/messages", firstReceived.path().equals("/v1/messages"));

            JsonNode first = server.requests().get(0);
            check("model is claude-opus-5-5", first.path("model").asText().equals("claude-opus-5-5"));
            check("agent effort is medium", first.at("/output_config/effort").asText().equals("medium"));
            check("thinking summaries requested", first.at("/thinking/type").asText().equals("adaptive")
                    && first.at("/thinking/display").asText().equals("summarized"));
            check("automatic caching requested", first.at("/cache_control/type").asText().equals("ephemeral"));
            check("refusal fallback field sent", first.path("fallbacks").asText().equals("default"));
            check("beta flag in the URL", server.queries().get(0).contains("beta=true"));
            check("the request JSON shown to listeners includes the fallback field", agent.has("\"fallbacks\" : \"default\""));
            check("tools sent to the agent", first.path("tools").size() == 3);

            JsonNode second = server.requests().get(1);
            check("second request carries the thinking block back", second.toString().contains("fake-signature"));
            check("second request answers both tool calls", toolCallsAnswered(second));

            JsonNode opt = server.requests().get(2);
            check("optimizer effort is max", opt.at("/output_config/effort").asText().equals("max"));
            check("optimizer gets no tools", !opt.has("tools"));
            check("optimizer sees task and response in tags", opt.at("/messages/0/content").asText().contains("<response>"));

            System.out.println("2. Tool calls denied, optimizer off");
            control.setOptimizerEnabled(false);
            control.setToolApprover((tool, input) -> false);
            int before = server.requests().size();
            control.submit("Same again, please.").get(30, TimeUnit.SECONDS);
            check("both tool calls denied", agent.count("onToolDenied") == 2);
            check("optimizer did not run", server.requests().size() == before + 2);
            JsonNode afterDenial = last(server);
            check("denials go back as tool errors", afterDenial.toString().contains("The user denied this tool call.")
                    && afterDenial.toString().contains("\"is_error\":true"));
            check("conversation kept the first task", afterDenial.path("messages").size() > 4);
            check("every tool call in the conversation has a result", toolCallsAnswered(afterDenial));

            System.out.println("3. New chat");
            control.setToolApprover(null);
            control.newConversation();
            before = server.requests().size();
            control.submit("Fresh start.").get(30, TimeUnit.SECONDS);
            check("listeners heard about the new chat", agent.has("onConversationCleared"));
            check("first request after New chat has only the new task",
                    server.requests().get(before).path("messages").size() == 1);

            System.out.println("4. Stop while a request is in flight");
            server.setDelayMillis(5_000);
            long start = System.nanoTime();
            CompletableFuture<Void> slow = control.submit("This one is slow.");
            Thread.sleep(500);
            control.stop();
            slow.get(3, TimeUnit.SECONDS);
            long millis = (System.nanoTime() - start) / 1_000_000;
            check("stopped in under 2 s (took " + millis + " ms)", millis < 2_000);
            check("task ended with outcome stopped", agent.has("onTaskFinished stopped"));
            check("idle again after Stop", !control.isRunning());
            server.setDelayMillis(0);
            control.submit("After the stop.").get(30, TimeUnit.SECONDS);
            check("the next task works after a Stop", agent.count("onTaskFinished done") >= 3);
            check("conversation still valid after Stop", toolCallsAnswered(last(server)));

            System.out.println("5. Busy guard");
            server.setDelayMillis(1_000);
            CompletableFuture<Void> busy = control.submit("Keep busy.");
            boolean refused;
            try {
                control.submit("A second task at the same time.");
                refused = false;
            } catch (IllegalStateException e) {
                refused = true;
            }
            check("a second task is refused while one runs", refused);
            boolean switchRefused;
            try {
                control.setProvider(Role.AGENT, Provider.KIMI);
                switchRefused = false;
            } catch (IllegalStateException e) {
                switchRefused = true;
            }
            check("switching provider is refused while a task runs", switchRefused);
            control.stop();
            busy.get(3, TimeUnit.SECONDS);
            server.setDelayMillis(0);

            System.out.println("6. Kimi: both agents on Kimi");
            long clearedBefore = agent.count("onConversationCleared");
            control.setProvider(Role.AGENT, Provider.KIMI);
            control.setProvider(Role.OPTIMIZER, Provider.KIMI);
            control.setOptimizerEnabled(true);
            check("model and effort reset to Kimi defaults", control.model(Role.AGENT).equals("kimi-k3.1-pro")
                    && control.effort(Role.AGENT) == Effort.HIGH && control.effort(Role.OPTIMIZER) == Effort.MAX);
            boolean mediumRefused;
            try {
                control.setEffort(Role.AGENT, Effort.MEDIUM);
                mediumRefused = false;
            } catch (IllegalArgumentException e) {
                mediumRefused = true;
            }
            check("effort medium refused on Kimi (it offers low, high, max)", mediumRefused);
            before = server.received().size();
            control.submit("What time is it and what files are here?").get(30, TimeUnit.SECONDS);
            check("switching the Agent's provider started a new chat", agent.count("onConversationCleared") > clearedBefore);
            FakeAnthropicServer.Received kimi1 = server.received().get(before);
            FakeAnthropicServer.Received kimi2 = server.received().get(before + 1);
            FakeAnthropicServer.Received kimiOpt = server.received().get(before + 2);
            check("Kimi: path /anthropic/v1/messages", kimi1.path().equals("/anthropic/v1/messages"));
            check("Kimi: key sent as Bearer token, no x-api-key", "Bearer fake-key-kimi".equals(kimi1.header("authorization"))
                    && kimi1.header("x-api-key") == null);
            check("Kimi: conversation starts fresh", kimi1.body().path("messages").size() == 1);
            check("Kimi: model kimi-k3.1-pro", kimi1.body().path("model").asText().equals("kimi-k3.1-pro"));
            check("Kimi: effort high for the agent", kimi1.body().at("/output_config/effort").asText().equals("high"));
            check("Kimi: no thinking field", !kimi1.body().has("thinking"));
            check("Kimi: no fallbacks field, no beta flag", !kimi1.body().has("fallbacks") && !kimi1.query().contains("beta"));
            check("Kimi: caching requested", kimi1.body().at("/cache_control/type").asText().equals("ephemeral"));
            check("Kimi: tool results carry no is_error field", !kimi2.body().toString().contains("is_error"));
            check("Kimi: every tool call answered", toolCallsAnswered(kimi2.body()));
            check("Kimi: optimizer at effort max", kimiOpt.body().at("/output_config/effort").asText().equals("max"));
            check("Kimi: agent and optimizer finished", agent.has("onTaskFinished done") && optimizer.count("onTaskFinished") >= 2);

            System.out.println("7. Local (Ollama)");
            control.setProvider(Role.AGENT, Provider.LOCAL);
            control.setProvider(Role.OPTIMIZER, Provider.LOCAL);
            control.setToolApprover((tool, input) -> false);
            check("Local has no effort setting", control.effort(Role.AGENT) == null);
            before = server.received().size();
            control.submit("What time is it?").get(30, TimeUnit.SECONDS);
            FakeAnthropicServer.Received local1 = server.received().get(before);
            FakeAnthropicServer.Received local2 = server.received().get(before + 1);
            check("Local: path /v1/messages, model qwen3:8b", local1.path().equals("/v1/messages")
                    && local1.body().path("model").asText().equals("qwen3:8b"));
            check("Local: no thinking, effort or cache fields", !local1.body().has("thinking")
                    && !local1.body().has("output_config") && !local1.body().has("cache_control"));
            check("Local: denied tool says 'Error:' in its text instead of is_error",
                    local2.body().toString().contains("Error: The user denied this tool call.")
                            && !local2.body().toString().contains("is_error"));
            control.setToolApprover(null);
            control.close();
        }
        System.out.println(failures == 0 ? "\nALL CHECKS PASSED" : "\n" + failures + " CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    /** Only fake keys pass through here, but keep the habit of not printing whole credentials. */
    private static String mask(String value) {
        return value == null ? "none" : value.length() <= 12 ? value : value.substring(0, 12) + "…";
    }

    private static JsonNode last(FakeAnthropicServer server) {
        return server.requests().get(server.requests().size() - 1);
    }

    /** Every tool_use id in an assistant turn must have a tool_result in the next message. */
    private static boolean toolCallsAnswered(JsonNode request) {
        JsonNode messages = request.path("messages");
        for (int i = 0; i < messages.size(); i++) {
            JsonNode message = messages.get(i);
            if (!"assistant".equals(message.path("role").asText())) {
                continue;
            }
            Set<String> ids = new HashSet<>();
            for (JsonNode block : message.path("content")) {
                if ("tool_use".equals(block.path("type").asText())) {
                    ids.add(block.path("id").asText());
                }
            }
            if (ids.isEmpty()) {
                continue;
            }
            if (i + 1 >= messages.size()) {
                return false;
            }
            for (JsonNode block : messages.get(i + 1).path("content")) {
                if ("tool_result".equals(block.path("type").asText())) {
                    ids.remove(block.path("tool_use_id").asText());
                }
            }
            if (!ids.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "   ok    " : "   FAIL  ") + what);
        if (!ok) {
            failures++;
        }
    }

    /** Writes every call down as "methodName arg1 arg2 ...". */
    private static final class Recorder implements AgentListener {

        private final List<String> calls = new CopyOnWriteArrayList<>();

        private void note(String method, Object... values) {
            List<String> parts = new ArrayList<>();
            parts.add(method);
            for (Object value : values) {
                parts.add(String.valueOf(value));
            }
            calls.add(String.join(" ", parts));
        }

        boolean has(String fragment) {
            return calls.stream().anyMatch(call -> call.startsWith(fragment) || call.contains(fragment));
        }

        long count(String method) {
            return calls.stream().filter(call -> call.startsWith(method + " ") || call.equals(method)).count();
        }

        boolean noneContains(String fragment) {
            return calls.stream().noneMatch(call -> call.contains(fragment));
        }

        @Override public void onTaskStarted(String task) { note("onTaskStarted", task); }
        @Override public void onStepStarted(int step) { note("onStepStarted", step); }
        @Override public void onRequestJson(String json) { note("onRequestJson", json); }
        @Override public void onHttpResponse(int status, String requestId, String headers) { note("onHttpResponse", status, requestId, headers); }
        @Override public void onResponseJson(String json) { note("onResponseJson", json); }
        @Override public void onResponseInfo(String id, String model) { note("onResponseInfo", id, model); }
        @Override public void onThinking(String summary) { note("onThinking", summary); }
        @Override public void onRedactedThinking(String data) { note("onRedactedThinking", data); }
        @Override public void onText(String text) { note("onText", text); }
        @Override public void onToolCall(String id, String name, String input) { note("onToolCall", name, id, input); }
        @Override public void onToolResult(String id, String name, String result, boolean isError) { note("onToolResult", isError ? "error" : "ok", name, result); }
        @Override public void onToolDenied(String id, String name, String input) { note("onToolDenied", name, input); }
        @Override public void onServerBlock(String type, String json) { note("onServerBlock", type, json); }
        @Override public void onUnknownBlock(String json) { note("onUnknownBlock", json); }
        @Override public void onUsage(long in, long out, long cacheRead, long cacheWrite) { note("onUsage", in, out, cacheRead, cacheWrite); }
        @Override public void onStopReason(String reason, String details) { note("onStopReason", reason, details); }
        @Override public void onTaskFinished(String outcome, String text) { note("onTaskFinished", outcome, text); }
        @Override public void onError(String message) { note("onError", message); }
        @Override public void onConversationCleared() { note("onConversationCleared"); }
    }
}
