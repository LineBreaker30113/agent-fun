package com.agentfun.ui;

import com.agentfun.api.ChatEntry;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;
import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * The current conversation as a chat, with the message box under it. Enter sends,
 * Shift+Enter starts a new line. Swing thread only.
 */
final class ChatView {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    private final JEditorPane transcript = new JEditorPane();
    private final JTextArea input = new JTextArea(3, 20);
    private final JButton send = new JButton("Send");
    private final JButton stop = new JButton("Stop");
    private final JPanel panel = new JPanel(new BorderLayout(0, 6));
    private final List<ChatEntry> entries = new ArrayList<>();
    private String workingNote = "";

    ChatView(Runnable onSend, Runnable onStop) {
        HTMLEditorKit kit = new HTMLEditorKit();
        StyleSheet css = kit.getStyleSheet();
        css.addRule("body { font-family: sans-serif; font-size: 11pt; margin: 4px; }");
        css.addRule(".you { background-color: #e8eefc; padding: 6px; margin-top: 8px; }");
        css.addRule(".agent { padding: 6px; }");
        css.addRule(".optimizer { background-color: #e9f5ec; padding: 6px; margin-bottom: 4px; }");
        css.addRule(".name-you { color: #3b3b98; font-weight: bold; }");
        css.addRule(".name-agent { color: #1f5fa8; font-weight: bold; }");
        css.addRule(".name-optimizer { color: #1b7f3b; font-weight: bold; }");
        css.addRule(".time { color: #888888; font-size: 9pt; }");
        css.addRule(".outcome { color: #b00020; font-weight: bold; }");
        css.addRule(".note { color: #888888; font-style: italic; padding: 6px; }");
        css.addRule("code { font-family: monospace; background-color: #f0f0f0; }");
        transcript.setEditorKit(kit);
        transcript.setEditable(false);

        input.setLineWrap(true);
        input.setWrapStyleWord(true);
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

        JScrollPane transcriptScroll = new JScrollPane(transcript);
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
        render();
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
        send.setEnabled(!running);
        stop.setEnabled(running);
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

    /** A grey line under the chat, e.g. "Agent is working…"; empty to remove it. */
    void setWorking(String note) {
        workingNote = note;
        render();
    }

    private void render() {
        StringBuilder html = new StringBuilder("<html><body>");
        if (entries.isEmpty() && workingNote.isEmpty()) {
            html.append("<div class='note'>Send a message to start. The agent remembers the whole conversation, ")
                    .append("so you can ask follow-up questions. Earlier conversations are on the left.</div>");
        }
        for (ChatEntry entry : entries) {
            String css = switch (entry.speaker()) {
                case YOU -> "you";
                case AGENT -> "agent";
                case OPTIMIZER -> "optimizer";
            };
            String name = switch (entry.speaker()) {
                case YOU -> "You";
                case AGENT -> "Agent";
                case OPTIMIZER -> "Optimized";
            };
            html.append("<div class='").append(css).append("'><span class='name-").append(css).append("'>")
                    .append(name).append("</span> <span class='time'>").append(TIME.format(entry.time())).append("</span>");
            if (!entry.outcome().isEmpty() && !"done".equals(entry.outcome())) {
                html.append(" <span class='outcome'>[").append(escape(entry.outcome())).append("]</span>");
            }
            html.append("<br>").append(format(entry.text())).append("</div>");
        }
        if (!workingNote.isEmpty()) {
            html.append("<div class='note'>").append(escape(workingNote)).append("</div>");
        }
        html.append("</body></html>");
        transcript.setText(html.toString());
        transcript.setCaretPosition(transcript.getDocument().getLength());
    }

    /** Escapes HTML, then shows **bold** and `code` the way chat answers use them. */
    private static String format(String text) {
        return escape(text)
                .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                .replaceAll("`([^`]+)`", "<code>$1</code>")
                .replace("\n", "<br>");
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
