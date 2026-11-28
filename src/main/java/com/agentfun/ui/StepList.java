package com.agentfun.ui;

import com.agentfun.api.Role;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.ToolTipManager;
import javax.swing.border.EmptyBorder;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;

/**
 * The thin Steps column on the User page: the steps of every prompt in this chat, each group
 * under a "Prompt" line (hover over it for the prompt's text). Which kinds of events count as
 * steps is decided on the Agent page.
 *
 * <p>A step still in progress (a tool that is running, the answer being written) has a golden
 * background; when it finishes, the finished step takes its place with a neon green background
 * (red if it failed, orange if you denied it). Hover over a step for its details; click it to
 * open it in its own window. Swing thread only.
 */
final class StepList {

    /** Thin on purpose: one short line per step. */
    static final int WIDTH = 160;

    private static final int TOOLTIP_LINES = 14;
    private static final int TOOLTIP_LINE_LENGTH = 110;
    private static final String IN_PROGRESS = "…";

    /** A line in the column: the message a group belongs to, a finished step, or one in progress. */
    private sealed interface Item permits Message, Step, Pending {
    }

    private record Message(String text) implements Item {
    }

    /** A finished step: the event that finished it. */
    private record Step(EventLog.Row row) implements Item {
    }

    /**
     * A step in progress: the event that started it (your message, a request, a tool call),
     * shown until the event that finishes it arrives and takes its place.
     *
     * @param last kept below the prompt's other steps (the answer comes after the tools it used)
     */
    private record Pending(EventLog.Row start, String label, boolean last) implements Item {
    }

    private final EventLog log;
    private final DefaultListModel<Item> items = new DefaultListModel<>();
    private final JList<Item> list = new JList<>(items) {
        @Override
        public String getToolTipText(MouseEvent event) {
            return switch (itemAt(event)) {
                case Step step -> tooltip(step.row().kind().label(), step.row());
                case Pending pending -> tooltip("In progress: " + pending.label(), pending.start());
                case Message message -> promptTooltip(message.text());
                case null -> null;
            };
        }
    };
    private final JScrollPane scroll = new JScrollPane(list,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

    StepList(EventLog log, Consumer<EventLog.Row> onOpen) {
        this.log = log;
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellWidth(80);  // cells take the column's width
        list.setCellRenderer(new Renderer());
        list.setBackground(Theme.BACKGROUND);
        ToolTipManager.sharedInstance().registerComponent(list);
        ToolTipManager.sharedInstance().setDismissDelay(30_000);  // long enough to read a tool result
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                switch (itemAt(event)) {
                    case Step step -> onOpen.accept(step.row());
                    case Pending pending -> onOpen.accept(pending.start());  // what it is doing, e.g. the tool's input
                    case null, default -> {
                    }
                }
            }

            @Override
            public void mouseMoved(MouseEvent event) {
                Item item = itemAt(event);
                boolean opens = item instanceof Step || item instanceof Pending;
                list.setCursor(opens ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            }
        };
        list.addMouseListener(mouse);
        list.addMouseMotionListener(mouse);
        scroll.setBorder(BorderFactory.createTitledBorder("Steps"));
        scroll.setPreferredSize(new Dimension(WIDTH, 200));
        scroll.setMinimumSize(new Dimension(120, 100));
    }

    JComponent component() {
        return scroll;
    }

    /** Shows the steps of a whole chat (after switching chats or changing which kinds count). */
    void showChat(List<EventLog.Row> rows) {
        items.clear();
        rows.forEach(this::addRow);
        scrollToEnd();
    }

    /** A new event of the current chat. */
    void append(EventLog.Row row) {
        int before = items.size();
        addRow(row);
        if (items.size() != before) {
            scrollToEnd();
        }
    }

    /**
     * Files one event. An event that finishes something (a tool result, an answer) takes the
     * place of its in-progress line; an event that starts something whose finish counts as a
     * step adds an in-progress line. Rebuilding a chat sends every event through here again, so
     * a rebuilt column looks the same as the live one.
     */
    private void addRow(EventLog.Row row) {
        if (row.kind() == EventKind.TASK && row.bubble() != null) {
            items.addElement(new Message(row.bubble()));  // your message starts a new group
        }
        int pending = pendingFinishedBy(row);
        if (pending >= 0 && log.isStep(row)) {
            items.set(pending, new Step(row));
        } else if (pending >= 0) {
            items.remove(pending);
        } else if (log.isStep(row)) {
            insert(new Step(row));
        }
        if (row.kind() == EventKind.FINISHED) {
            removePending(row.role());  // whatever this agent left unfinished when it was stopped or failed
        }
        EventKind finish = row.kind().finishedBy();
        if (finish != null && log.isStepKind(finish)) {
            insert(new Pending(row, pendingLabel(row), row.kind() == EventKind.TASK));
        }
    }

    /** Where the in-progress line that this event finishes is, or -1. Only the current prompt's group is searched. */
    private int pendingFinishedBy(EventLog.Row row) {
        for (int i = items.size() - 1; i >= 0 && !(items.get(i) instanceof Message); i--) {
            if (items.get(i) instanceof Pending pending && pending.start().role() == row.role()
                    && pending.start().kind().finishedBy() == row.kind()
                    && pending.start().pairKey().equals(row.pairKey())) {
                return i;
            }
        }
        return -1;
    }

    private void removePending(Role role) {
        for (int i = items.size() - 1; i >= 0 && !(items.get(i) instanceof Message); i--) {
            if (items.get(i) instanceof Pending pending && pending.start().role() == role) {
                items.remove(i);
            }
        }
    }

    /** Adds a line at the end of the column, but above the "Answering" line while there is one. */
    private void insert(Item item) {
        int index = items.size();
        while (index > 0 && items.get(index - 1) instanceof Pending pending && pending.last()) {
            index--;
        }
        items.add(index, item);
    }

    private static String pendingLabel(EventLog.Row start) {
        if (start.kind() == EventKind.TASK) {
            return start.role() == Role.AGENT ? "Answering" : "Optimizing";
        }
        return start.stepLabel();  // the tool's name, or "Request 2"
    }

    private void scrollToEnd() {
        if (!items.isEmpty()) {
            list.ensureIndexIsVisible(items.size() - 1);
        }
    }

    private Item itemAt(MouseEvent event) {
        int index = list.locationToIndex(event.getPoint());
        if (index < 0) {
            return null;
        }
        Rectangle cell = list.getCellBounds(index, index);
        return cell != null && cell.contains(event.getPoint()) ? items.get(index) : null;
    }

    /** The prompt's text, wrapped to a readable width. */
    private static String promptTooltip(String prompt) {
        String text = prompt.length() <= 1500 ? prompt : prompt.substring(0, 1500) + "…";
        return "<html><b>Prompt</b><br><div style='width:360px'>" + Theme.escape(text).replace("\n", "<br>") + "</div></html>";
    }

    /** A step's details: what it is, when, and the start of its content. */
    private static String tooltip(String heading, EventLog.Row row) {
        StringBuilder html = new StringBuilder("<html><b>").append(Theme.escape(heading)).append("</b>  ·  ")
                .append(row.role().displayName()).append(row.step() > 0 ? "  ·  step " + row.step() : "")
                .append("  ·  ").append(row.time().format(EventLog.TIME)).append("<br><br><tt>");
        String[] lines = row.content().split("\n");
        for (int i = 0; i < Math.min(lines.length, TOOLTIP_LINES); i++) {
            String line = lines[i].length() <= TOOLTIP_LINE_LENGTH ? lines[i] : lines[i].substring(0, TOOLTIP_LINE_LENGTH) + "…";
            html.append(Theme.escape(line).replace(" ", "&nbsp;")).append("<br>");
        }
        if (lines.length > TOOLTIP_LINES) {
            html.append("…");
        }
        return html.append("</tt><br><i>Click to open it in its own window.</i></html>").toString();
    }

    private static String label(String text) {
        return Theme.escape(text.replace('_', ' '));  // "get current time" can wrap in the thin column
    }

    /** Draws each step on a rounded background with a soft glow; "Prompt" lines have none. */
    private static final class Renderer extends JLabel implements ListCellRenderer<Item> {

        private static final int ARC = 10;
        private static final int CHIP_LEFT = 4;   // the background's distance from the cell's edges, room for the glow
        private static final int CHIP_RIGHT = 4;
        private static final int TEXT_LEFT = 10;  // the text's distance from the cell's edges
        private static final int TEXT_RIGHT = 9;

        private Color chip;  // the step's background; null for a "Prompt" line
        private boolean selected;

        Renderer() {
            setOpaque(false);  // paintComponent draws the background
            setVerticalAlignment(TOP);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Item> list, Item item, int index,
                                                      boolean selected, boolean focused) {
            this.selected = selected;
            // The text's width inside the background. Swing's HTML draws a CSS pixel 1.3 screen pixels wide.
            int width = Math.max(40, (int) ((list.getWidth() - TEXT_LEFT - TEXT_RIGHT - 2) / 1.3));
            switch (item) {
                case Message ignored -> {
                    chip = null;
                    setText("<html><b>Prompt</b></html>");  // the prompt's text is in the tooltip
                    setForeground(Theme.PURPLE);
                    setBorder(new EmptyBorder(index == 0 ? 2 : 10, 4, 2, 4));
                }
                case Pending pending -> showStep(Theme.GOLD, IN_PROGRESS, pending.label(), width);
                case Step step -> showStep(chipColor(step.row().stepSymbol()), step.row().stepSymbol(), step.row().stepLabel(), width);
            }
            return this;
        }

        private void showStep(Color background, String symbol, String text, int width) {
            chip = background;
            setText("<html><div style='width:" + width + "px'>" + symbol + "&nbsp;" + label(text) + "</div></html>");
            setForeground(Theme.BACKGROUND);  // dark text on the bright background
            setBorder(new EmptyBorder(5, TEXT_LEFT, 5, TEXT_RIGHT));
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (chip != null) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int x = CHIP_LEFT;
                int y = 3;
                int w = getWidth() - CHIP_LEFT - CHIP_RIGHT;
                int h = getHeight() - 6;
                for (int glow = 3; glow >= 1; glow--) {  // a soft halo, for the neon look
                    g2.setColor(new Color(chip.getRed(), chip.getGreen(), chip.getBlue(), 22 * (4 - glow)));
                    g2.fillRoundRect(x - glow, y - glow, w + 2 * glow, h + 2 * glow, ARC + 2 * glow, ARC + 2 * glow);
                }
                g2.setColor(chip);
                g2.fillRoundRect(x, y, w, h, ARC, ARC);
                if (selected) {
                    g2.setColor(Theme.FOREGROUND);
                    g2.setStroke(new BasicStroke(2f));
                    g2.drawRoundRect(x + 1, y + 1, w - 2, h - 2, ARC - 2, ARC - 2);
                }
                g2.dispose();
            }
            super.paintComponent(g);
        }

        private static Color chipColor(String symbol) {
            return switch (symbol) {
                case "✗" -> Theme.RED;
                case "⊘" -> Theme.ORANGE;
                default -> Theme.NEON_GREEN;  // ✓ done; → and • (events that simply happened) are finished too
            };
        }
    }
}
