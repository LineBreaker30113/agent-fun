package com.agentfun.ui;

import com.agentfun.api.AgentControl;
import com.agentfun.api.ChatEntry;
import com.agentfun.api.ConversationInfo;
import com.agentfun.api.Role;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The Swing front end: two pages in one window, in FlatLaf's Dracula theme.
 *
 * <ul>
 *   <li><b>User</b> ({@link UserPage}): your chats, the chat with only your messages and the
 *       optimized answers, and a thin list of finished steps.</li>
 *   <li><b>Agent</b> ({@link AgentPage}): the current chat with everything: settings, what
 *       shows where (Agent view / User view), every event as an expandable header, token totals.</li>
 * </ul>
 *
 * It reaches the agents only through {@link AgentControl} (to steer them) and
 * {@link GuiListener} (to receive their data); it knows nothing about how they work.
 * Ctrl+1 and Ctrl+2 switch pages.
 */
public final class AgentWindow {

    private final AgentControl control;
    private final JFrame frame = new JFrame("Agent Fun");
    private final JTabbedPane pages = new JTabbedPane();
    private final EventLog log = new EventLog();
    private final UserPage user;
    private final AgentPage agent;
    private final Map<Role, long[]> tokens = new EnumMap<>(Role.class);
    private final Set<String> loaded = new HashSet<>();  // chats whose saved events are in the log
    private String conversationId;
    private boolean running;

    /** What the live GuiListeners call; each call already runs on the Swing thread. */
    private final GuiListener.Target live = new GuiListener.Target() {
        @Override
        public void addEvent(EventLog.Row row) {
            AgentWindow.this.addEvent(row);
        }

        @Override
        public void taskStarted(Role role, String task) {
            AgentWindow.this.taskStarted(role, task);
        }

        @Override
        public void taskFinished(Role role, String outcome, String text) {
            AgentWindow.this.taskFinished(role, outcome, text);
        }

        @Override
        public void addUsage(Role role, long input, long output, long cacheRead, long cacheWrite) {
            AgentWindow.this.addUsage(role, input, output, cacheRead, cacheWrite);
        }

        @Override
        public void conversationOpened(String id) {
            AgentWindow.this.conversationOpened(id);
        }
    };

    private AgentWindow(AgentControl control) {
        this.control = control;
        for (Role role : Role.values()) {
            tokens.put(role, new long[4]);
        }
        conversationId = control.currentConversation().id();
        user = new UserPage(log, this::send, control::stop, this::openConversation, this::newConversation,
                this::renameConversation, this::deleteConversation, step -> EventWindow.open(frame, step));
        agent = new AgentPage(control, log, this::showError, () -> running, this::askApproval, this::stepsChanged);

        pages.addTab("User", user.component());
        pages.addTab("Agent", agent.component());
        pages.setToolTipTextAt(0, "Your chats, with only the optimized answers (Ctrl+1)");
        pages.setToolTipTextAt(1, "Everything the agents did in this chat (Ctrl+2)");
        for (int i = 0; i < 2; i++) {
            int page = i;
            String name = "show-page-" + (i + 1);
            pages.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("control " + (i + 1)), name);
            pages.getActionMap().put(name, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    pages.setSelectedIndex(page);
                }
            });
        }

        frame.setContentPane(pages);
        frame.setSize(1440, 900);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                control.close();
            }
        });
        setRunning(false);
        updateTokens();
        loadSavedEvents(conversationId);
        user.steps.showChat(log.rowsFor(conversationId));
        reloadConversation();
    }

    // ---- Public entry points ----------------------------------------------------------------

    /** Builds the window and connects it to the agents. Call on the Swing thread. */
    public static AgentWindow create(AgentControl control) {
        Theme.install();
        AgentWindow window = new AgentWindow(control);
        for (Role role : Role.values()) {
            control.addListener(role, new GuiListener(role, window.live, true));
        }
        return window;
    }

    /** Builds and shows the window. Safe to call from any thread. */
    public static void open(AgentControl control) {
        SwingUtilities.invokeLater(() -> create(control).show());
    }

    public void show() {
        frame.setVisible(true);
        SwingUtilities.invokeLater(() -> {
            user.placeDividers();
            user.chat.focusInput();
        });
    }

    public JFrame frame() {
        return frame;
    }

    /** Same as typing the message on the User page and pressing Send. Call on the Swing thread. */
    public void submit(String message) {
        user.chat.setInput(message);
        send();
    }

    // ---- Called through the live GuiListener.Target, on the Swing thread, in the order the agents did things ----

    private void addEvent(EventLog.Row row) {
        EventLog.Row stored = log.add(row, conversationId);
        agent.timeline().eventAdded(stored);
        user.steps.append(stored);
        if (running && log.isLastStepInChat() && log.isStep(stored)) {
            user.chat.setLastStep(stored);
        }
    }

    private void addUsage(Role role, long input, long output, long cacheRead, long cacheWrite) {
        long[] total = tokens.get(role);
        total[0] += input;
        total[1] += output;
        total[2] += cacheRead;
        total[3] += cacheWrite;
        updateTokens();
    }

    private void taskStarted(Role role, String task) {
        if (role == Role.AGENT) {
            user.chat.add(new ChatEntry(ChatEntry.Speaker.YOU, task, "", Instant.now()));
            user.chat.setLastStep(null);
            user.chat.setWorking("Working…");
            agent.timeline().setWorking("Agent is working…");
        } else {
            user.chat.setWorking("Optimizing the answer…");
            agent.timeline().setWorking("Conversation Optimizer is rewriting the answer…");
        }
    }

    private void taskFinished(Role role, String outcome, String text) {
        ChatEntry.Speaker speaker = role == Role.AGENT ? ChatEntry.Speaker.AGENT : ChatEntry.Speaker.OPTIMIZER;
        user.chat.add(new ChatEntry(speaker, text, outcome, Instant.now()));
        user.chat.setWorking("");
        agent.timeline().setWorking("");
    }

    /** The Agent moved to another chat: show it on both pages. */
    private void conversationOpened(String id) {
        conversationId = id;
        loadSavedEvents(id);
        user.steps.showChat(log.rowsFor(id));
        reloadConversation();
        agent.refreshAgentProvider();
    }

    /**
     * The first time a chat is shown in this run, its saved events (from earlier runs) are
     * replayed into the log, so its steps and event headers show again.
     */
    private void loadSavedEvents(String id) {
        if (!loaded.add(id) || !log.rowsFor(id).isEmpty()) {
            return;
        }
        for (EventLog.Row row : GuiListener.replayAll(control.recordedEvents(id))) {
            log.add(row, id);
        }
    }

    /** The Agent page changed what counts as a step, or the latest-step box. */
    private void stepsChanged() {
        user.steps.showChat(log.rowsFor(conversationId));
        if (!log.isLastStepInChat()) {
            user.chat.setLastStep(null);
        }
    }

    // ---- Actions ----------------------------------------------------------------------------

    private void send() {
        if (running) {
            return;
        }
        String message = user.chat.takeInput();
        if (message.isEmpty()) {
            return;
        }
        CompletableFuture<Void> done;
        try {
            done = control.submit(message);
        } catch (RuntimeException e) {
            user.chat.setInput(message);
            showError(e.getMessage());
            return;
        }
        setRunning(true);
        done.whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
            setRunning(false);
            user.chat.setLastStep(null);  // the answer is in the chat now
            reloadConversation();  // the saved version: new title, message count, final answers
            if (error != null) {
                showError(String.valueOf(error));
            }
        }));
    }

    /** Shows the current chat on both pages, and refreshes the chat list. */
    private void reloadConversation() {
        List<ChatEntry> transcript = control.transcript();
        ConversationInfo current = control.currentConversation();
        user.chat.show(transcript);
        user.chats.show(control.conversations(), current.id());
        agent.showConversation(current, transcript);
    }

    private void openConversation(String id) {
        try {
            control.openConversation(id);  // the listener event then shows it
        } catch (RuntimeException e) {
            user.chats.show(control.conversations(), control.currentConversation().id());
            showError(e.getMessage());
        }
    }

    private void newConversation() {
        try {
            control.newConversation();
            user.chat.focusInput();
        } catch (RuntimeException e) {
            showError(e.getMessage());
        }
    }

    private void renameConversation(ConversationInfo conversation) {
        Object title = JOptionPane.showInputDialog(frame, "New title:", "Rename chat",
                JOptionPane.PLAIN_MESSAGE, null, null, conversation.title());
        if (title == null || title.toString().isBlank()) {
            return;
        }
        try {
            control.renameConversation(conversation.id(), title.toString());
            reloadConversation();
        } catch (RuntimeException e) {
            showError(e.getMessage());
        }
    }

    private void deleteConversation(ConversationInfo conversation) {
        int choice = JOptionPane.showConfirmDialog(frame,
                "Delete \"" + conversation.title() + "\"?\nIts saved file is removed; this can't be undone.",
                "Delete chat", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            control.deleteConversation(conversation.id());
            reloadConversation();
        } catch (RuntimeException e) {
            showError(e.getMessage());
        }
    }

    /** Runs on the agent's thread; waits for your answer in a dialog. */
    private boolean askApproval(String toolName, String inputJson) {
        AtomicBoolean approved = new AtomicBoolean(false);
        try {
            SwingUtilities.invokeAndWait(() -> {
                JTextArea input = new JTextArea(inputJson, 6, 50);
                input.setEditable(false);
                input.setLineWrap(true);
                input.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
                JPanel panel = new JPanel(new BorderLayout(0, 6));
                panel.add(new JLabel("The agent wants to run " + toolName + " with this input:"), BorderLayout.NORTH);
                panel.add(new JScrollPane(input), BorderLayout.CENTER);
                int choice = JOptionPane.showConfirmDialog(frame, panel, "Run " + toolName + "?",
                        JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
                approved.set(choice == JOptionPane.YES_OPTION);
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            // The dialog failed: treated as "no".
        }
        return approved.get();
    }

    private void setRunning(boolean running) {
        this.running = running;
        user.chat.setRunning(running);
        user.chats.setRunning(running);
        agent.setRunning(running);
    }

    private void updateTokens() {
        StringBuilder text = new StringBuilder("Tokens this session   ");
        for (Role role : Role.values()) {
            long[] total = tokens.get(role);
            text.append("   ").append(role.displayName()).append(": ")
                    .append(String.format("%,d in · %,d out · %,d cache read · %,d cache write",
                            total[0], total[1], total[2], total[3]));
        }
        agent.setTokens(text.toString());
    }

    /** Long messages go in a text box, so commands in them can be copied. */
    private void showError(String message) {
        Object shown = message;
        if (message != null && message.contains("\n")) {
            JTextArea text = new JTextArea(message);
            text.setEditable(false);
            text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            shown = new JScrollPane(text);
        }
        JOptionPane.showMessageDialog(frame, shown, "Agent Fun", JOptionPane.ERROR_MESSAGE);
    }
}
