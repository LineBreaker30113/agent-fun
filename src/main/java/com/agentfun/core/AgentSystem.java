package com.agentfun.core;

import com.agentfun.api.AgentControl;
import com.agentfun.api.AgentListener;
import com.agentfun.api.Effort;
import com.agentfun.api.Provider;
import com.agentfun.api.Role;
import com.agentfun.api.ToolApprover;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;

import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The two agents behind {@link AgentControl}: the agent that does the work, and the
 * Conversation Optimizer that rewrites its final answer. Both run on one background thread,
 * one after the other. Each can use its own provider.
 */
public final class AgentSystem implements AgentControl {

    private static final String AGENT_PROMPT = """
            You are an AI agent with tools. Use a tool whenever the task needs information you \
            don't have. Once you have what you need, answer clearly and briefly.""";

    private static final String OPTIMIZER_PROMPT = """
            You are the Conversation Optimizer. You receive a task that a user gave to another AI \
            agent, inside <task> tags, and that agent's response, inside <response> tags.

            Rewrite the response so it says the same thing in fewer, clearer words. Keep every \
            fact, number, name, file path, command and warning. Don't add information, opinions, \
            greetings or comments about the rewrite. If the response is already as short and \
            clear as it can be, return it unchanged.

            Reply with only the rewritten response.""";

    /** Where keys come from: the key files, or fixed fake keys in tests. */
    @FunctionalInterface
    interface KeySource {
        String keyFor(Provider provider) throws IOException;
    }

    private final KeySource keys;
    private final String originOverride;
    private final Map<Provider, AnthropicClient> clients = new EnumMap<>(Provider.class);
    private final ModelAgent agent;
    private final ModelAgent optimizer;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "agent-worker");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean optimizerEnabled = true;
    private volatile boolean stopRequested;

    private AgentSystem(Provider initial, KeySource keys, String originOverride) throws IOException {
        this.keys = keys;
        this.originOverride = originOverride;
        agent = new ModelAgent(Role.AGENT, AGENT_PROMPT, new Tools(Path.of("")), true, 10, 16_000);
        optimizer = new ModelAgent(Role.OPTIMIZER, OPTIMIZER_PROMPT, null, false, 1, 16_000);
        AnthropicClient client = clientFor(initial);
        for (Role role : Role.values()) {
            agentFor(role).use(initial, client, initial.defaultModel(), initial.defaultEffort(role));
        }
    }

    /**
     * Both agents start on {@code initial}; each can be moved later.
     *
     * @throws IOException when that provider's key file is missing or unsafe (the message says how to fix it)
     */
    public static AgentControl create(Provider initial) throws IOException {
        return new AgentSystem(initial, ApiKeyFile::read, null);
    }

    /**
     * For tests and previews: every provider is reached at {@code origin} (each keeping its own
     * path, e.g. /anthropic for Kimi) with the fake key "fake-key-&lt;provider&gt;".
     */
    public static AgentControl createWithServer(Provider initial, String origin) {
        try {
            return new AgentSystem(initial, provider -> "fake-key-" + provider.name().toLowerCase(), origin);
        } catch (IOException e) {
            throw new IllegalStateException(e);  // fake keys never fail
        }
    }

    private synchronized AnthropicClient clientFor(Provider provider) throws IOException {
        AnthropicClient existing = clients.get(provider);
        if (existing != null) {
            return existing;
        }
        ProviderSetup setup = ProviderSetup.of(provider);
        String key = setup.usesKeyFile() || originOverride != null ? keys.keyFor(provider) : "local";
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder().baseUrl(setup.baseUrl(originOverride));
        if (setup.bearerAuth()) {
            builder.authToken(key);
        } else {
            builder.apiKey(key);
        }
        AnthropicClient client = builder.build();
        clients.put(provider, client);
        return client;
    }

    @Override
    public CompletableFuture<Void> submit(String task) {
        if (task == null || task.isBlank()) {
            throw new IllegalArgumentException("The task is empty.");
        }
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("A task is already running.");
        }
        stopRequested = false;
        agent.resetStop();
        optimizer.resetStop();
        return CompletableFuture.runAsync(() -> runPipeline(task), worker)
                .whenComplete((ignored, error) -> running.set(false));
    }

    private void runPipeline(String task) {
        ModelAgent.Result result = agent.runTask(task);
        if (optimizerEnabled && !stopRequested && result.done() && !result.finalText().isBlank()) {
            optimizer.runTask("<task>\n" + task + "\n</task>\n\n<response>\n" + result.finalText() + "\n</response>");
        }
    }

    @Override
    public void stop() {
        stopRequested = true;
        agent.requestStop();
        optimizer.requestStop();
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void newConversation() {
        if (running.get()) {
            throw new IllegalStateException("Stop the running task first.");
        }
        worker.execute(agent::clearHistory);
    }

    @Override
    public void addListener(Role role, AgentListener listener) {
        agentFor(role).listeners().add(listener);
    }

    @Override
    public Provider provider(Role role) {
        return agentFor(role).provider();
    }

    @Override
    public void setProvider(Role role, Provider provider) {
        Objects.requireNonNull(provider);
        if (running.get()) {
            throw new IllegalStateException("Stop the running task first.");
        }
        ModelAgent target = agentFor(role);
        if (target.provider() == provider) {
            return;
        }
        AnthropicClient client;
        try {
            client = clientFor(provider);
        } catch (IOException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
        target.use(provider, client, provider.defaultModel(), provider.defaultEffort(role));
        if (role == Role.AGENT) {
            worker.execute(agent::clearHistory);  // a conversation can't move between providers
        }
    }

    @Override
    public String model(Role role) {
        return agentFor(role).model();
    }

    @Override
    public void setModel(Role role, String model) {
        Objects.requireNonNull(model);
        if (model.isBlank()) {
            throw new IllegalArgumentException("The model name is empty.");
        }
        agentFor(role).setModel(model.strip());
    }

    @Override
    public Effort effort(Role role) {
        return agentFor(role).effort();
    }

    @Override
    public void setEffort(Role role, Effort effort) {
        Objects.requireNonNull(effort);
        Provider provider = agentFor(role).provider();
        if (!provider.efforts().contains(effort)) {
            throw new IllegalArgumentException(provider.displayName() + " doesn't offer effort " + effort
                    + (provider.hasEffort() ? "; it offers " + provider.efforts() : "; it has no effort setting") + ".");
        }
        agentFor(role).setEffort(effort);
    }

    @Override
    public boolean isOptimizerEnabled() {
        return optimizerEnabled;
    }

    @Override
    public void setOptimizerEnabled(boolean enabled) {
        optimizerEnabled = enabled;
    }

    @Override
    public int maxSteps() {
        return agent.maxSteps();
    }

    @Override
    public void setMaxSteps(int maxSteps) {
        if (maxSteps < 1) {
            throw new IllegalArgumentException("Max steps must be at least 1.");
        }
        agent.setMaxSteps(maxSteps);
    }

    @Override
    public void setToolApprover(ToolApprover approver) {
        agent.setApprover(approver);
    }

    @Override
    public synchronized void close() {
        stop();
        worker.shutdownNow();
        clients.values().forEach(AnthropicClient::close);
        clients.clear();
    }

    private ModelAgent agentFor(Role role) {
        return switch (role) {
            case AGENT -> agent;
            case OPTIMIZER -> optimizer;
        };
    }
}
