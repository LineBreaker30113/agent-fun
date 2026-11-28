package com.agentfun.core;

import com.agentfun.api.AgentControl;
import com.agentfun.api.AgentListener;
import com.agentfun.api.ChatEntry;
import com.agentfun.api.ConversationInfo;
import com.agentfun.api.Effort;
import com.agentfun.api.Provider;
import com.agentfun.api.RecordedEvent;
import com.agentfun.api.Role;
import com.agentfun.api.ToolApprover;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The two agents behind {@link AgentControl}: the agent that does the work, and the
 * Conversation Optimizer that rewrites its final answer. Both run on one background thread,
 * one after the other. Each can use its own provider. The Agent continues one conversation
 * at a time; all conversations are kept in a {@link ConversationStore}.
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
    private final ConversationStore store;
    private final Map<Provider, AnthropicClient> clients = new EnumMap<>(Provider.class);
    private final Map<String, Conversation> conversations = new LinkedHashMap<>();  // guarded by this
    private Conversation current;                                                    // guarded by this
    private Conversation recording;                // the one a task is running in; guarded by this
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

    private AgentSystem(Provider initial, KeySource keys, String originOverride, Path dataFolder) throws IOException {
        this.keys = keys;
        this.originOverride = originOverride;
        this.store = new ConversationStore(dataFolder);
        agent = new ModelAgent(Role.AGENT, AGENT_PROMPT, new Tools(Path.of("")), true, 10, 16_000);
        optimizer = new ModelAgent(Role.OPTIMIZER, OPTIMIZER_PROMPT, null, false, 1, 16_000);
        agent.listeners().add(new EventRecorder(Role.AGENT, this::record));
        optimizer.listeners().add(new EventRecorder(Role.OPTIMIZER, this::record));
        AnthropicClient client = clientFor(initial);
        for (Role role : Role.values()) {
            agentFor(role).use(initial, client, initial.defaultModel(), initial.defaultEffort(role));
        }
        for (Conversation saved : store.loadAll()) {
            conversations.put(saved.id, saved);
        }
        startConversation();  // every start begins with a new, empty conversation
    }

    /**
     * Both agents start on {@code initial}; each can be moved later. Conversations are saved in
     * ~/.local/share/agent-fun/conversations (or $AGENT_FUN_DATA_DIR).
     *
     * @throws IOException when that provider's key file is missing or unsafe (the message says how to fix it)
     */
    public static AgentControl create(Provider initial) throws IOException {
        return new AgentSystem(initial, ApiKeyFile::read, null, ConversationStore.defaultFolder());
    }

    /**
     * For tests and previews: every provider is reached at {@code origin} (each keeping its own
     * path, e.g. /anthropic for Kimi) with the fake key "fake-key-&lt;provider&gt;". Conversations
     * are kept in memory only.
     */
    public static AgentControl createWithServer(Provider initial, String origin) {
        return createWithServer(initial, origin, null);
    }

    /** Like {@link #createWithServer(Provider, String)}, saving conversations in {@code dataFolder}. */
    public static AgentControl createWithServer(Provider initial, String origin, Path dataFolder) {
        try {
            return new AgentSystem(initial, provider -> "fake-key-" + provider.name().toLowerCase(), origin, dataFolder);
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

    // ---- Running tasks --------------------------------------------------------------------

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
        Conversation conversation;
        synchronized (this) {
            conversation = current;
            conversation.titleFrom(task);
            conversation.transcript.add(new ChatEntry(ChatEntry.Speaker.YOU, task, "", Instant.now()));
            recording = conversation;  // the EventRecorders file every listener call under it
        }
        try {
            ModelAgent.Result result = agent.runTask(task);
            record(conversation, ChatEntry.Speaker.AGENT, result);
            if (optimizerEnabled && !stopRequested && result.done() && !result.finalText().isBlank()) {
                ModelAgent.Result rewrite = optimizer.runTask(
                        "<task>\n" + task + "\n</task>\n\n<response>\n" + result.finalText() + "\n</response>");
                record(conversation, ChatEntry.Speaker.OPTIMIZER, rewrite);
            }
        } finally {
            synchronized (this) {
                recording = null;
            }
        }
        synchronized (this) {
            conversation.provider = agent.provider();
            conversation.model = agent.model();
            conversation.updated = Instant.now();
            try {
                store.save(conversation);
            } catch (IOException | RuntimeException e) {
                agent.listeners().onError("Couldn't save the conversation: " + e.getMessage());
            }
        }
    }

    private synchronized void record(Conversation conversation, ChatEntry.Speaker speaker, ModelAgent.Result result) {
        String text = !result.finalText().isBlank() ? result.finalText() : result.error();
        conversation.transcript.add(new ChatEntry(speaker, text, result.outcome(), Instant.now()));
    }

    /** Called by the EventRecorders for every listener call; kept while a task runs. */
    private synchronized void record(RecordedEvent event) {
        if (recording != null) {
            recording.events.add(event);
        }
    }

    @Override
    public synchronized List<RecordedEvent> recordedEvents(String conversationId) {
        return List.copyOf(find(conversationId).events);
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

    // ---- Conversations ----------------------------------------------------------------------

    @Override
    public synchronized String newConversation() {
        requireIdle();
        startConversation();
        return current.id;
    }

    /** Opens a new conversation on the Agent's current provider; an empty current one is reused. */
    private synchronized void startConversation() {
        if (current != null && current.isEmpty()) {
            current.provider = agent.provider();
            current.model = agent.model();
            current.updated = Instant.now();
        } else {
            Instant now = Instant.now();
            Conversation fresh = new Conversation(ConversationStore.newId(), Conversation.DEFAULT_TITLE,
                    agent.provider(), agent.model(), now, now);
            conversations.put(fresh.id, fresh);
            switchTo(fresh);
        }
        announce();
    }

    @Override
    public synchronized List<ConversationInfo> conversations() {
        return conversations.values().stream()
                .map(Conversation::info)
                .sorted(Comparator.comparing(ConversationInfo::updated).reversed())
                .toList();
    }

    @Override
    public synchronized ConversationInfo currentConversation() {
        return current.info();
    }

    @Override
    public synchronized List<ChatEntry> transcript() {
        return List.copyOf(current.transcript);
    }

    @Override
    public synchronized void openConversation(String id) {
        requireIdle();
        Conversation target = find(id);
        if (target == current) {
            return;
        }
        if (target.provider != agent.provider()) {
            AnthropicClient client;
            try {
                client = clientFor(target.provider);
            } catch (IOException e) {
                throw new IllegalArgumentException(e.getMessage(), e);
            }
            agent.use(target.provider, client, target.model, target.provider.defaultEffort(Role.AGENT));
        } else {
            agent.setModel(target.model);
        }
        switchTo(target);
        announce();
    }

    @Override
    public synchronized void renameConversation(String id, String title) {
        requireIdle();
        Objects.requireNonNull(title);
        if (title.isBlank()) {
            throw new IllegalArgumentException("The title is empty.");
        }
        Conversation target = find(id);
        target.title = title.strip();
        if (!target.isEmpty()) {
            try {
                store.save(target);
            } catch (IOException e) {
                throw new IllegalStateException("Couldn't save the new title: " + e.getMessage(), e);
            }
        }
    }

    @Override
    public synchronized void deleteConversation(String id) {
        requireIdle();
        Conversation target = find(id);
        try {
            store.delete(id);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't delete the conversation file: " + e.getMessage(), e);
        }
        conversations.remove(id);
        if (target != current) {
            return;
        }
        current = null;
        Conversation next = conversations.values().stream()
                .max(Comparator.comparing((Conversation c) -> c.updated))
                .orElse(null);
        if (next != null) {
            try {
                openConversation(next.id);
                return;
            } catch (IllegalArgumentException e) {
                // its provider's key is missing: start fresh instead
            }
        }
        startConversation();
    }

    /** Makes {@code target} current; drops the previous one if nothing was ever said in it. */
    private void switchTo(Conversation target) {
        if (current != null && current.isEmpty() && current != target) {
            conversations.remove(current.id);
        }
        current = target;
        agent.useHistory(target.history);
    }

    /** Tells the Agent's listeners, on the worker thread like every other listener call. */
    private void announce() {
        String id = current.id;
        String title = current.title;
        worker.execute(() -> agent.listeners().onConversationOpened(id, title));
    }

    private Conversation find(String id) {
        Conversation conversation = conversations.get(id);
        if (conversation == null) {
            throw new IllegalArgumentException("No conversation with id " + id);
        }
        return conversation;
    }

    private void requireIdle() {
        if (running.get()) {
            throw new IllegalStateException("Stop the running task first.");
        }
    }

    // ---- Settings ---------------------------------------------------------------------------

    @Override
    public void addListener(Role role, AgentListener listener) {
        agentFor(role).listeners().add(listener);
    }

    @Override
    public Provider provider(Role role) {
        return agentFor(role).provider();
    }

    @Override
    public synchronized void setProvider(Role role, Provider provider) {
        Objects.requireNonNull(provider);
        requireIdle();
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
            startConversation();  // a conversation can't move between providers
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
