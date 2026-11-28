package com.agentfun.ui;

import com.agentfun.api.ChatEntry;
import com.agentfun.api.Role;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.HyperlinkEvent;
import java.awt.Point;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The Agent page chat: one conversation with everything in it. Your messages, the agent's
 * answers and the optimized answers are bubbles; every event whose kind is ticked under
 * "Show events" is a header you click to expand. Swing thread only.
 *
 * <p>Events are kept for this session. For messages from an earlier session only the
 * messages themselves were saved, so those turns show without event headers.
 */
final class Timeline {

    private enum Scroll { BOTTOM, KEEP, AUTO }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final EventLog log;
    private final JEditorPane view = Theme.htmlView(
            "body { margin: 8px; }\n"
                    + ".you { background-color: " + Theme.hex(Theme.SELECTION) + "; padding: 6px; margin-top: 10px; margin-bottom: 4px; }\n"
                    + ".agent { padding: 6px; margin-top: 4px; margin-bottom: 4px; }\n"
                    + ".optimized { background-color: " + Theme.hex(Theme.DARKER) + "; padding: 6px; margin-bottom: 6px; }\n"
                    + ".name-you { color: " + Theme.hex(Theme.PURPLE) + "; font-weight: bold; }\n"
                    + ".name-agent { color: " + Theme.hex(Theme.CYAN) + "; font-weight: bold; }\n"
                    + ".name-optimized { color: " + Theme.hex(Theme.GREEN) + "; font-weight: bold; }\n"
                    + ".event { margin-left: 4px; margin-top: 2px; }\n"
                    + ".meta { color: " + Theme.hex(Theme.COMMENT) + "; }\n"
                    + ".detail { font-family: Monospaced; background-color: " + Theme.hex(Theme.DARKER)
                    + "; padding: 6px; margin-left: 18px; margin-top: 2px; margin-bottom: 4px; }\n"
                    + ".outcome { color: " + Theme.hex(Theme.RED) + "; font-weight: bold; }\n"
                    + ".note { color: " + Theme.hex(Theme.COMMENT) + "; font-style: italic; padding: 6px; }");
    private final JScrollPane scroll = new JScrollPane(view);
    private final Set<Long> expanded = new HashSet<>();
    private final Timer renderSoon = new Timer(120, e -> render(Scroll.AUTO));  // gathers bursts of events
    private String conversationId = "";
    private List<ChatEntry> transcript = List.of();
    private String workingNote = "";
    private boolean followLatest = true;

    Timeline(EventLog log) {
        this.log = log;
        renderSoon.setRepeats(false);
        scroll.setBorder(BorderFactory.createTitledBorder("Chat with events (click a header to expand it)"));
        view.addHyperlinkListener(e -> {
            String link = e.getDescription();
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && link != null && link.startsWith("event:")) {
                long id = Long.parseLong(link.substring("event:".length()));
                if (!expanded.remove(id)) {
                    expanded.add(id);
                }
                render(Scroll.KEEP);
            }
        });
    }

    JComponent component() {
        return scroll;
    }

    /** Shows this conversation (or updates it, keeping your place, when it is the same one). */
    void showConversation(String id, List<ChatEntry> conversation) {
        boolean same = id.equals(conversationId);
        conversationId = id;
        transcript = conversation;
        workingNote = "";
        render(same ? Scroll.AUTO : Scroll.BOTTOM);
    }

    void eventAdded(EventLog.Row row) {
        if (row.conversationId().equals(conversationId) && !renderSoon.isRunning()) {
            renderSoon.start();
        }
    }

    /** The "Show events" filter changed. */
    void refresh() {
        render(Scroll.KEEP);
    }

    void setWorking(String note) {
        workingNote = note;
        render(Scroll.AUTO);
    }

    void setFollowLatest(boolean follow) {
        followLatest = follow;
        if (follow) {
            render(Scroll.BOTTOM);
        }
    }

    void expandAll() {
        log.rowsFor(conversationId).stream().filter(log::isShown).forEach(row -> expanded.add(row.id()));
        render(Scroll.KEEP);
    }

    void collapseAll() {
        expanded.clear();
        render(Scroll.KEEP);
    }

    private void render(Scroll mode) {
        renderSoon.stop();
        Point position = scroll.getViewport().getViewPosition();
        view.setText(html());
        boolean toBottom = mode == Scroll.BOTTOM || (mode == Scroll.AUTO && followLatest);
        SwingUtilities.invokeLater(() -> {
            if (toBottom) {
                JScrollBar bar = scroll.getVerticalScrollBar();
                bar.setValue(bar.getMaximum());
            } else {
                scroll.getViewport().setViewPosition(position);
            }
        });
    }

    private String html() {
        List<EventLog.Row> rows = log.rowsFor(conversationId);
        long turnsThisSession = rows.stream().filter(r -> r.role() == Role.AGENT && r.kind() == EventKind.TASK).count();
        List<List<ChatEntry>> turns = turns(transcript);
        int earlier = (int) Math.max(0, turns.size() - turnsThisSession);

        StringBuilder html = new StringBuilder("<html><body>");
        if (rows.isEmpty() && transcript.isEmpty()) {
            html.append("<div class='note'>Nothing here yet. Send a message on the User page; ")
                    .append("everything the agents do in this chat shows up here.</div>");
        }
        for (int t = 0; t < earlier; t++) {
            for (ChatEntry entry : turns.get(t)) {
                bubble(html, entry.speaker(), entry.text(), entry.outcome(), TIME.format(entry.time()));
            }
        }
        if (earlier > 0) {
            html.append("<div class='note'>The messages above are from an earlier session. ")
                    .append("Only the messages were saved, so they have no event headers.</div>");
        }
        for (EventLog.Row row : rows) {
            if (log.isShown(row)) {
                header(html, row);
            }
            if (row.bubble() != null) {
                ChatEntry.Speaker speaker = row.role() == Role.OPTIMIZER ? ChatEntry.Speaker.OPTIMIZER
                        : row.kind() == EventKind.TASK ? ChatEntry.Speaker.YOU : ChatEntry.Speaker.AGENT;
                bubble(html, speaker, row.bubble(), row.outcome(), row.time().format(EventLog.TIME));
            }
        }
        if (!workingNote.isEmpty()) {
            html.append("<div class='note'>").append(Theme.escape(workingNote)).append("</div>");
        }
        return html.append("</body></html>").toString();
    }

    private void header(StringBuilder html, EventLog.Row row) {
        boolean open = expanded.contains(row.id());
        html.append("<div class='event'><a href='event:").append(row.id()).append("'>")
                .append("<font color='").append(Theme.hex(row.kind().color())).append("'><b>")
                .append(open ? "&minus;&nbsp;" : "+&nbsp;").append(Theme.escape(row.kind().label())).append("</b></font>")
                .append("&nbsp;&nbsp;<font color='").append(Theme.hex(Theme.FOREGROUND)).append("'>")
                .append(Theme.escape(row.summary())).append("</font></a>")
                .append("&nbsp;&nbsp;<span class='meta'>").append(row.time().format(EventLog.TIME))
                .append(" · ").append(row.role().displayName());
        if (row.step() > 0) {
            html.append(" · step ").append(row.step());
        }
        html.append("</span></div>");
        if (open) {
            String text = row.detail().isEmpty() ? row.summary() : row.detail();
            html.append("<div class='detail'>").append(preformatted(text)).append("</div>");
        }
    }

    private static void bubble(StringBuilder html, ChatEntry.Speaker speaker, String text, String outcome, String time) {
        String css = switch (speaker) {
            case YOU -> "you";
            case AGENT -> "agent";
            case OPTIMIZER -> "optimized";
        };
        String name = switch (speaker) {
            case YOU -> "You";
            case AGENT -> "Agent";
            case OPTIMIZER -> "Optimized";
        };
        html.append("<div class='").append(css).append("'><span class='name-").append(css).append("'>").append(name)
                .append("</span> <span class='meta'>").append(time).append("</span>");
        if (outcome != null && !outcome.isEmpty() && !"done".equals(outcome)) {
            html.append(" <span class='outcome'>[").append(Theme.escape(outcome)).append("]</span>");
        }
        html.append("<br>").append(Theme.chatText(text)).append("</div>");
    }

    /** Keeps line breaks and indentation (JSON) but still wraps long lines. */
    private static String preformatted(String text) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            int indent = 0;
            while (indent < line.length() && line.charAt(indent) == ' ') {
                indent++;
            }
            out.append("&nbsp;".repeat(indent)).append(Theme.escape(line.substring(indent))).append("<br>");
        }
        return out.toString();
    }

    /** Splits a conversation into turns, each starting with one of your messages. */
    private static List<List<ChatEntry>> turns(List<ChatEntry> entries) {
        List<List<ChatEntry>> turns = new ArrayList<>();
        for (ChatEntry entry : entries) {
            if (entry.speaker() == ChatEntry.Speaker.YOU || turns.isEmpty()) {
                turns.add(new ArrayList<>());
            }
            turns.get(turns.size() - 1).add(entry);
        }
        return turns;
    }
}
