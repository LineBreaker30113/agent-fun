package com.agentfun.core;

import com.agentfun.api.Effort;
import com.agentfun.api.Provider;
import com.agentfun.api.Role;
import com.agentfun.api.ToolApprover;
import com.anthropic.client.AnthropicClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.Headers;
import com.anthropic.core.http.HttpResponseFor;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.BashCodeExecutionToolResultBlock;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.CodeExecutionToolResultBlock;
import com.anthropic.models.messages.ContainerUploadBlock;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.RedactedThinkingBlock;
import com.anthropic.models.messages.RefusalStopDetails;
import com.anthropic.models.messages.ServerToolUseBlock;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlock;
import com.anthropic.models.messages.TextEditorCodeExecutionToolResultBlock;
import com.anthropic.models.messages.ThinkingBlock;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolSearchToolResultBlock;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Usage;
import com.anthropic.models.messages.WebFetchToolResultBlock;
import com.anthropic.models.messages.WebSearchToolResultBlock;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * One agent: its conversation, its settings and its loop. Together with {@link Tools} this is
 * where the SDK is used. Every SDK object it sees is turned into plain values and handed to
 * the listeners, so nothing outside this package needs the SDK.
 *
 * <p>All three providers speak the Anthropic message format, so the same loop serves each;
 * {@link ProviderSetup} says which optional request fields to leave out.
 */
final class ModelAgent {

    /** Anthropic models that accept server-side refusal fallbacks ({@code "fallbacks": "default"}). */
    private static final Set<String> FALLBACK_MODELS = Set.of(
            "claude-opus-5-5", "claude-opus-5", "claude-fable-5-2", "claude-fable-5-1", "claude-sonnet-5-5");

    /** @param error what went wrong when the outcome is "error", otherwise empty */
    record Result(String outcome, String finalText, String error) {
        boolean done() {
            return "done".equals(outcome);
        }
    }

    private final String systemPrompt;
    private final Tools tools;            // null: this agent has no tools
    private final boolean keepsHistory;   // false: every task starts from an empty conversation
    private final ListenerFanOut out;
    /** The conversation being continued. Swapped only while idle; changed only on the worker thread. */
    private volatile List<MessageParam> history = new ArrayList<>();

    private volatile Provider provider;
    private volatile ProviderSetup setup;
    private volatile AnthropicClient client;
    private volatile String model;
    private volatile Effort effort;
    private volatile int maxSteps;
    private volatile long maxTokens;
    private volatile ToolApprover approver;

    private volatile boolean stopRequested;
    private volatile Future<?> inFlight;

    ModelAgent(Role role, String systemPrompt, Tools tools, boolean keepsHistory, int maxSteps, long maxTokens) {
        this.systemPrompt = systemPrompt;
        this.tools = tools;
        this.keepsHistory = keepsHistory;
        this.out = new ListenerFanOut(role);
        this.maxSteps = maxSteps;
        this.maxTokens = maxTokens;
    }

    /** Points this agent at a provider. Only while no task runs. */
    void use(Provider provider, AnthropicClient client, String model, Effort effort) {
        this.provider = provider;
        this.setup = ProviderSetup.of(provider);
        this.client = client;
        this.model = model;
        this.effort = effort;
    }

    ListenerFanOut listeners() {
        return out;
    }

    Provider provider() {
        return provider;
    }

    String model() {
        return model;
    }

    void setModel(String model) {
        this.model = model;
    }

    Effort effort() {
        return effort;
    }

    void setEffort(Effort effort) {
        this.effort = effort;
    }

    int maxSteps() {
        return maxSteps;
    }

    void setMaxSteps(int maxSteps) {
        this.maxSteps = maxSteps;
    }

    void setApprover(ToolApprover approver) {
        this.approver = approver;
    }

    void resetStop() {
        stopRequested = false;
    }

    /** Safe to call from any thread. Cancels the request in flight, if there is one. */
    void requestStop() {
        stopRequested = true;
        Future<?> call = inFlight;
        if (call != null) {
            call.cancel(true);
        }
    }

    /** Continues this list of messages from now on (a conversation's history). Only while idle. */
    void useHistory(List<MessageParam> history) {
        this.history = history;
    }

    /** Runs one task to its end. Worker thread only. */
    Result runTask(String task) {
        List<MessageParam> history = this.history;
        if (!keepsHistory) {
            history.clear();
        }
        out.onTaskStarted(task);
        history.add(MessageParam.ofUser(task));

        String outcome;
        String finalText = "";
        String error = "";
        int step = 0;
        while (true) {
            if (stopRequested) {
                outcome = "stopped";
                break;
            }
            if (step >= maxSteps) {
                outcome = "max_steps";
                break;
            }
            step++;
            out.onStepStarted(step);

            MessageCreateParams request = buildRequest(history);
            out.onRequestJson(Json.pretty(request._body()));

            Message message;
            try {
                message = send(request);
            } catch (CancellationException e) {
                outcome = "stopped";
                break;
            } catch (Exception e) {
                error = describe(e);
                out.onError(error);
                outcome = "error";
                break;
            }

            // The reply joins the conversation exactly as it came back, thinking blocks included.
            history.add(MessageParam.ofAssistantOfContentBlockParams(
                    message.content().stream().map(ContentBlock::toParam).toList()));

            List<ToolUseBlock> toolCalls = report(message);
            String stopReason = message.stopReason().map(StopReason::asString).orElse("");

            if ("tool_use".equals(stopReason) && !toolCalls.isEmpty()) {
                answerToolCalls(history, toolCalls, null);
                continue;
            }
            if ("pause_turn".equals(stopReason)) {
                continue;  // the server paused a long turn; sending the conversation back resumes it
            }
            if (!toolCalls.isEmpty()) {
                // Every tool call needs a result, or the next request in this conversation is rejected.
                answerToolCalls(history, toolCalls, "Not run: the response ended (" + stopReason + ") before the tool could run.");
            }
            finalText = message.content().stream()
                    .flatMap(block -> block.text().stream())
                    .map(TextBlock::text)
                    .collect(Collectors.joining("\n\n"));
            outcome = switch (stopReason) {
                case "end_turn", "stop_sequence", "" -> "done";
                default -> stopReason;
            };
            break;
        }
        out.onTaskFinished(outcome, finalText);
        return new Result(outcome, finalText, error);
    }

    private MessageCreateParams buildRequest(List<MessageParam> history) {
        Provider provider = this.provider;
        ProviderSetup setup = this.setup;
        String model = this.model;
        Effort effort = this.effort;

        MessageCreateParams.Builder request = MessageCreateParams.builder()
                .model(model)
                .maxTokens(maxTokens)
                .system(systemPrompt)
                .messages(List.copyOf(history));
        if (setup.sendsThinking()) {
            // Ask for a readable summary of the thinking; by default it comes back empty.
            request.thinking(ThinkingConfigAdaptive.builder()
                    .display(ThinkingConfigAdaptive.Display.SUMMARIZED)
                    .build());
        }
        if (provider.hasEffort() && effort != null) {
            request.outputConfig(OutputConfig.builder().effort(toSdk(effort)).build());
        }
        if (setup.sendsCacheControl()) {
            // Caches the conversation so far, so each step pays full price only for what's new.
            request.cacheControl(CacheControlEphemeral.builder().build());
        }
        if (tools != null) {
            request.tools(tools.definitions());
        }
        if (provider == Provider.ANTHROPIC && FALLBACK_MODELS.contains(model)) {
            // Server-side refusal fallback (beta): if a safety classifier declines the request,
            // another model answers instead of the task stopping with "refusal". The SDK has this
            // field only on its beta builder, so it is added by hand: beta header, flag and field.
            request.putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                    .putAdditionalQueryParam("beta", "true")
                    .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
        }
        return request.build();
    }

    private Message send(MessageCreateParams request) throws Exception {
        CompletableFuture<HttpResponseFor<Message>> call =
                client.async().messages().withRawResponse().create(request);
        inFlight = call;
        try {
            if (stopRequested) {
                call.cancel(true);
            }
            try (HttpResponseFor<Message> response = call.get()) {
                reportHttp(response.statusCode(), response.headers());
                return response.parse();
            }
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof AnthropicServiceException apiError) {
                reportHttp(apiError.statusCode(), apiError.headers());
            }
            throw cause instanceof Exception exception ? exception : e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted");
        } finally {
            inFlight = null;
        }
    }

    private void reportHttp(int status, Headers headers) {
        StringBuilder text = new StringBuilder();
        for (String name : new TreeSet<>(headers.names())) {
            for (String value : headers.values(name)) {
                text.append(name).append(": ").append(value).append('\n');
            }
        }
        String requestId = headers.values("request-id").stream().findFirst().orElse("");
        out.onHttpResponse(status, requestId, text.toString());
    }

    /** Hands every part of the response to the listeners. Returns the tool calls in it. */
    private List<ToolUseBlock> report(Message message) {
        out.onResponseJson(Json.pretty(message));
        out.onResponseInfo(message.id(), message.model().asString());

        List<ToolUseBlock> toolCalls = new ArrayList<>();
        BlockReporter reporter = new BlockReporter(toolCalls);
        for (ContentBlock block : message.content()) {
            block.accept(reporter);
        }

        Usage usage = message.usage();
        out.onUsage(usage.inputTokens(), usage.outputTokens(),
                usage.cacheReadInputTokens().orElse(0L), usage.cacheCreationInputTokens().orElse(0L));
        out.onStopReason(message.stopReason().map(StopReason::asString).orElse(""),
                message.stopDetails().map(ModelAgent::describe).orElse(""));
        return toolCalls;
    }

    /**
     * Sends one result for every tool call, all in one message. With {@code notRunReason} null
     * the tools run (after approval); otherwise none runs and the model gets that reason.
     */
    private void answerToolCalls(List<MessageParam> history, List<ToolUseBlock> calls, String notRunReason) {
        boolean errorFlag = setup.sendsToolErrorFlag();
        List<ContentBlockParam> results = new ArrayList<>();
        for (ToolUseBlock call : calls) {
            String input = Json.compact(call._input());
            Tools.Result result;
            if (notRunReason != null) {
                result = new Tools.Result(notRunReason, true);
            } else if (stopRequested) {
                result = new Tools.Result("Not run: the user pressed Stop.", true);
            } else if (tools == null) {
                result = new Tools.Result("This agent has no tools.", true);
            } else if (!approved(call.name(), input)) {
                out.onToolDenied(call.id(), call.name(), input);
                result = new Tools.Result("The user denied this tool call.", true);
            } else {
                result = tools.execute(call.name(), call._input());
            }
            // Providers without an error flag learn about failures from the text itself.
            String sent = result.isError() && !errorFlag ? "Error: " + result.text() : result.text();
            out.onToolResult(call.id(), call.name(), sent, result.isError());
            ToolResultBlockParam.Builder block = ToolResultBlockParam.builder()
                    .toolUseId(call.id())
                    .content(sent);
            if (errorFlag) {
                block.isError(result.isError());
            }
            results.add(ContentBlockParam.ofToolResult(block.build()));
        }
        history.add(MessageParam.ofUserOfContentBlockParams(results));
    }

    private boolean approved(String toolName, String inputJson) {
        ToolApprover approver = this.approver;
        if (approver == null) {
            return true;
        }
        try {
            return approver.approve(toolName, inputJson);
        } catch (RuntimeException e) {
            out.onError("The tool approver failed, so the tool was not run: " + describe(e));
            return false;
        }
    }

    private static OutputConfig.Effort toSdk(Effort effort) {
        return switch (effort) {
            case LOW -> OutputConfig.Effort.LOW;
            case MEDIUM -> OutputConfig.Effort.MEDIUM;
            case HIGH -> OutputConfig.Effort.HIGH;
            case XHIGH -> OutputConfig.Effort.XHIGH;
            case MAX -> OutputConfig.Effort.MAX;
        };
    }

    private static String describe(Throwable e) {
        String message = e.getMessage();
        String name = e.getClass().getSimpleName();
        return message == null || message.isBlank() ? name : name + ": " + message;
    }

    private static String describe(RefusalStopDetails details) {
        String category = details.category().map(RefusalStopDetails.Category::asString).orElse("unspecified");
        return details.explanation().map(text -> category + ": " + text).orElse(category);
    }

    /**
     * One method per block type the SDK knows. Because the SDK's Visitor makes each of them
     * abstract, an SDK upgrade that adds a block type won't compile until it is handled here.
     */
    private final class BlockReporter implements ContentBlock.Visitor<Void> {

        private final List<ToolUseBlock> toolCalls;

        BlockReporter(List<ToolUseBlock> toolCalls) {
            this.toolCalls = toolCalls;
        }

        @Override
        public Void visitText(TextBlock block) {
            out.onText(block.text());
            return null;
        }

        @Override
        public Void visitThinking(ThinkingBlock block) {
            out.onThinking(block.thinking());
            return null;
        }

        @Override
        public Void visitRedactedThinking(RedactedThinkingBlock block) {
            out.onRedactedThinking(block.data());
            return null;
        }

        @Override
        public Void visitToolUse(ToolUseBlock block) {
            toolCalls.add(block);
            out.onToolCall(block.id(), block.name(), Json.compact(block._input()));
            return null;
        }

        @Override
        public Void visitServerToolUse(ServerToolUseBlock block) {
            return server("server_tool_use", block);
        }

        @Override
        public Void visitWebSearchToolResult(WebSearchToolResultBlock block) {
            return server("web_search_tool_result", block);
        }

        @Override
        public Void visitWebFetchToolResult(WebFetchToolResultBlock block) {
            return server("web_fetch_tool_result", block);
        }

        @Override
        public Void visitCodeExecutionToolResult(CodeExecutionToolResultBlock block) {
            return server("code_execution_tool_result", block);
        }

        @Override
        public Void visitBashCodeExecutionToolResult(BashCodeExecutionToolResultBlock block) {
            return server("bash_code_execution_tool_result", block);
        }

        @Override
        public Void visitTextEditorCodeExecutionToolResult(TextEditorCodeExecutionToolResultBlock block) {
            return server("text_editor_code_execution_tool_result", block);
        }

        @Override
        public Void visitToolSearchToolResult(ToolSearchToolResultBlock block) {
            return server("tool_search_tool_result", block);
        }

        @Override
        public Void visitContainerUpload(ContainerUploadBlock block) {
            return server("container_upload", block);
        }

        @Override
        public Void unknown(JsonValue json) {
            out.onUnknownBlock(Json.pretty(json));
            return null;
        }

        private Void server(String type, Object block) {
            out.onServerBlock(type, Json.pretty(block));
            return null;
        }
    }
}
