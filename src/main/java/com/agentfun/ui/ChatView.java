package com.agentfun.ui;

import com.agentfun.api.ChatEntry;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * The User page chat: your messages and the Conversation Optimizer's answers, nothing else.
 * When an answer has no optimized version (optimizer off, or the agent failed), the agent's own
 * answer is shown instead, marked "not optimized". Enter sends, Shift+Enter starts a new line.
 * Swing thread only.
 */
final class ChatView {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    private final JEditorPane transcript = Theme.htmlView(
            "body { margin: 10px; }\n"
                    + ".you { background-color: " + Theme.hex(Theme.SELECTION) + "; padding: 8px; margin-top: 12px; }\n"
                    + ".answer { padding: 8px; margin-top: 2px; }\n"
                    + ".name-you { color: " + Theme.hex(Theme.PURPLE) + "; font-weight: bold; }\n"
                    + ".name-optimized { color: " + Theme.hex(Theme.GREEN) + "; font-weight: bold; }\n"
                    + ".name-agent { color: " + Theme.hex(Theme.CYAN) + "; font-weight: bold; }\n"
                    + ".time { color: " + Theme.hex(Theme.COMMENT) + "; }\n"
                    + ".outcome { color: " + Theme.hex(Theme.RED) + "; font-weight: bold; }\n"
                    + ".note { color: " + Theme.hex(Theme.COMMENT) + "; font-style: italic; padding: 8px; }\n"
                    + ".laststep { background-color: " + Theme.hex(Theme.DARKER) + "; padding: 8px; margin-top: 4px; }\n"
                    + ".laststep-title { color: " + Theme.hex(Theme.COMMENT) + "; }\n"
                    + ".laststep-content { font-family: Monospaced; color: " + Theme.hex(Theme.FOREGROUND) + "; }");
    private final JScrollPane transcriptScroll = new JScrollPane(transcript);
    private final JTextArea input = new JTextArea(3, 20);
    private final JButton send = new JButton("Send");
    private final JButton stop = new JButton("Stop");
    private final JPanel panel = new JPanel(new BorderLayout(0, 6));
    private final List<ChatEntry> entries = new ArrayList<>();
    private String workingNote = "";
    private EventLog.Row lastStep;  // shown under the chat while the agent works; null when none
    private boolean running;

    ChatView(Runnable onSend, Runnable onStop) {
        Font base = UIManager.getFont("Label.font");
        transcript.setFont(base.deriveFont(base.getSize2D() + 2f));  // the chat is the big screen: larger text

        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        input.setFont(base.deriveFont(base.getSize2D() + 1f));
        input.setToolTipText("Enter sends, Shift+Enter starts a new line");
        input.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "send-message");
        input.getInputMap().put(KeyStroke.getKeyStroke("shift ENTER"), "insert-break");
        input.getActionMap().put("send-message", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                onSend.run();
            }
        });
        send.addActionListener(e -> onSend.run());
        stop.addActionListener(e -> onStop.run());

        transcriptScroll.setBorder(BorderFactory.createTitledBorder("Chat"));
        JPanel buttons = new JPanel(new GridLayout(2, 1, 0, 4));
        buttons.add(send);
        buttons.add(stop);
        JPanel inputRow = new JPanel(new BorderLayout(6, 0));
        inputRow.add(new JScrollPane(input), BorderLayout.CENTER);
        inputRow.add(buttons, BorderLayout.EAST);
        panel.add(transcriptScroll, BorderLayout.CENTER);
        panel.add(inputRow, BorderLayout.SOUTH);
        setRunning(false);
    }

    JComponent component() {
        return panel;
    }

    /** Returns the typed message and empties the box. */
    String takeInput() {
        String text = input.getText().strip();
        input.setText("");
        return text;
    }

    void setInput(String text) {
        input.setText(text);
    }

    void focusInput() {
        input.requestFocusInWindow();
    }

    void setRunning(boolean running) {
        this.running = running;
        send.setEnabled(!running);
        stop.setEnabled(running);
        render();
    }

    /** Replaces everything shown with this conversation. */
    void show(List<ChatEntry> conversation) {
        entries.clear();
        entries.addAll(conversation);
        workingNote = "";
        render();
    }

    void add(ChatEntry entry) {
        entries.add(entry);
        render();
    }

    /** A grey line under the chat, e.g. "Working…"; empty to remove it. */
    void setWorking(String note) {
        workingNote = note;
        render();
    }

    /** Shows the latest step and the start of its content under the chat; null removes it. */
    void setLastStep(EventLog.Row step) {
        lastStep = step;
        render();
    }

    private void render() {
        StringBuilder html = new StringBuilder("<html><body>");
        if (entries.isEmpty() && workingNote.isEmpty()) {
            html.append("<div class='note'>Send a message to start. The agent remembers the whole conversation, ")
                    .append("so you can ask follow-up questions. Your chats are on the left; ")
                    .append("everything the agents did is on the Agent page.</div>");
        }
        for (int i = 0; i < entries.size(); i++) {
            ChatEntry entry = entries.get(i);
            switch (entry.speaker()) {
                case YOU -> bubble(html, "you", "name-you", "You", entry);
                case OPTIMIZER -> bubble(html, "answer", "name-optimized", "Optimized", entry);
                case AGENT -> {
                    if (!optimizedLater(i) && !waitingForOptimizer(i)) {
                        bubble(html, "answer", "name-agent", "Agent (not optimized)", entry);
                    }
                }
            }
        }
        if (!workingNote.isEmpty()) {
            html.append("<div class='note'>").append(Theme.escape(workingNote)).append("</div>");
        }
        if (lastStep != null) {
            html.append("<div class='laststep'><span class='laststep-title'>Latest step</span>&nbsp;&nbsp;")
                    .append(lastStep.stepSymbol()).append(' ').append(Theme.escape(lastStep.stepLabel()))
                    .append("<br><span class='laststep-content'>").append(excerpt(lastStep.content())).append("</span></div>");
        }
        html.append("</body></html>");
        transcript.setText(html.toString());
        SwingUtilities.invokeLater(() -> {
            JScrollBar bar = transcriptScroll.getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
        });
    }

    private void bubble(StringBuilder html, String css, String nameCss, String name, ChatEntry entry) {
        html.append("<div class='").append(css).append("'><span class='").append(nameCss).append("'>").append(name)
                .append("</span> <span class='time'>").append(TIME.format(entry.time())).append("</span>");
        if (!entry.outcome().isEmpty() && !"done".equals(entry.outcome())) {
            html.append(" <span class='outcome'>[").append(Theme.escape(entry.outcome())).append("]</span>");
        }
        html.append("<br>").append(Theme.chatText(entry.text())).append("</div>");
    }

    /** The first lines of a step's content, enough to see what happened. */
    private static String excerpt(String content) {
        String[] lines = content.strip().split("\n");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(lines.length, 8); i++) {
            String line = lines[i].length() <= 160 ? lines[i] : lines[i].substring(0, 160) + "…";
            out.append(Theme.escape(line)).append("<br>");
        }
        if (lines.length > 8) {
            out.append("…");
        }
        return out.toString();
    }

    /** True if this agent answer has an optimized version later in the same turn. */
    private boolean optimizedLater(int index) {
        for (int i = index + 1; i < entries.size() && entries.get(i).speaker() != ChatEntry.Speaker.YOU; i++) {
            if (entries.get(i).speaker() == ChatEntry.Speaker.OPTIMIZER) {
                return true;
            }
        }
        return false;
    }

    /** True while the last answer may still get its optimized version (so it doesn't flash up). */
    private boolean waitingForOptimizer(int index) {
        return running && index == entries.size() - 1;
    }
}
