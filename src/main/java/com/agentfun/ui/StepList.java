package com.agentfun.ui;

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
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;

/**
 * The thin Steps column on the User page: the steps of every prompt in this chat, each group
 * under a "Prompt" line (hover over it for the prompt's text). Which kinds of events count as steps is decided on the Agent page. Hover
 * over a step for its details; click it to open it in its own window. Swing thread only.
 */
final class StepList {

    /** Thin on purpose: one short line per step. */
    static final int WIDTH = 160;

    private static final int TOOLTIP_LINES = 14;
    private static final int TOOLTIP_LINE_LENGTH = 110;

    /** A line in the column: the message a group belongs to, or one step. */
    private sealed interface Item permits Message, Step {
    }

    private record Message(String text) implements Item {
    }

    private record Step(EventLog.Row row) implements Item {
    }

    private final EventLog log;
    private final DefaultListModel<Item> items = new DefaultListModel<>();
    private final JList<Item> list = new JList<>(items) {
        @Override
        public String getToolTipText(MouseEvent event) {
            Item item = itemAt(event);
            if (item instanceof Step step) {
                return tooltip(step.row());
            }
            return item instanceof Message message ? promptTooltip(message.text()) : null;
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
                if (itemAt(event) instanceof Step step) {
                    onOpen.accept(step.row());
                }
            }

            @Override
            public void mouseMoved(MouseEvent event) {
                list.setCursor(itemAt(event) instanceof Step ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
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

    private void addRow(EventLog.Row row) {
        if (row.kind() == EventKind.TASK && row.bubble() != null) {
            items.addElement(new Message(row.bubble()));  // your message starts a new group
        }
        if (log.isStep(row)) {
            items.addElement(new Step(row));
        }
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

    /** The step's details: what it was, when, and the start of its content. */
    private static String tooltip(EventLog.Row row) {
        StringBuilder html = new StringBuilder("<html><b>").append(Theme.escape(row.kind().label())).append("</b>  ·  ")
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

    private static final class Renderer extends JLabel implements ListCellRenderer<Item> {

        Renderer() {
            setOpaque(true);
            setVerticalAlignment(TOP);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Item> list, Item item, int index,
                                                      boolean selected, boolean focused) {
            int width = Math.max(60, list.getWidth() - 40);  // room for the borders, so wrapped text isn't cut off
            if (item instanceof Message) {
                setText("<html><b>Prompt</b></html>");  // the prompt's text is in the tooltip
                setForeground(Theme.PURPLE);
                setBorder(new EmptyBorder(index == 0 ? 2 : 10, 4, 2, 4));
            } else {
                EventLog.Row row = ((Step) item).row();
                setText("<html><div style='width:" + width + "px'><font color='" + Theme.hex(symbolColor(row.stepSymbol()))
                        + "'>" + row.stepSymbol() + "</font>&nbsp;" + label(row.stepLabel()) + "</div></html>");
                setForeground(Theme.FOREGROUND);
                setBorder(new EmptyBorder(1, 10, 1, 4));
            }
            setBackground(selected ? Theme.SELECTION : Theme.BACKGROUND);
            return this;
        }

        private static Color symbolColor(String symbol) {
            return switch (symbol) {
                case "✓" -> Theme.GREEN;
                case "✗" -> Theme.RED;
                case "⊘" -> Theme.ORANGE;
                case "→" -> Theme.CYAN;
                default -> Theme.COMMENT;
            };
        }
    }
}
