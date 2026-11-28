package com.agentfun.ui;

import com.agentfun.api.ConversationInfo;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;

/** The sidebar: every conversation, newest first, with New, Rename and Delete. Swing thread only. */
final class ConversationList {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault());

    private final DefaultListModel<ConversationInfo> items = new DefaultListModel<>();
    private final JList<ConversationInfo> list = new JList<>(items);
    private final JButton newButton = new JButton("New");
    private final JButton renameButton = new JButton("Rename");
    private final JButton deleteButton = new JButton("Delete");
    private final JPanel panel = new JPanel(new BorderLayout(0, 4));
    private boolean updating;

    ConversationList(Consumer<String> onOpen, Runnable onNew,
                     Consumer<ConversationInfo> onRename, Consumer<ConversationInfo> onDelete) {
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new Renderer());
        list.setFixedCellWidth(120);  // cells take the sidebar's width; long titles end in "…" instead of scrolling
        list.addListSelectionListener(e -> {
            ConversationInfo chosen = list.getSelectedValue();
            if (!updating && !e.getValueIsAdjusting() && chosen != null) {
                onOpen.accept(chosen.id());
            }
        });
        newButton.setToolTipText("Start a new conversation");
        newButton.addActionListener(e -> onNew.run());
        renameButton.addActionListener(e -> {
            if (list.getSelectedValue() != null) {
                onRename.accept(list.getSelectedValue());
            }
        });
        deleteButton.addActionListener(e -> {
            if (list.getSelectedValue() != null) {
                onDelete.accept(list.getSelectedValue());
            }
        });

        JScrollPane scroll = new JScrollPane(list, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createTitledBorder("Conversations"));
        JPanel buttons = new JPanel(new GridLayout(1, 3, 4, 0));
        buttons.add(newButton);
        buttons.add(renameButton);
        buttons.add(deleteButton);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        panel.setPreferredSize(new Dimension(240, 400));
        panel.setMinimumSize(new Dimension(160, 100));
    }

    JComponent component() {
        return panel;
    }

    /** Shows these conversations and selects the current one, without opening anything. */
    void show(List<ConversationInfo> conversations, String currentId) {
        updating = true;
        items.clear();
        conversations.forEach(items::addElement);
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id().equals(currentId)) {
                list.setSelectedIndex(i);
                list.ensureIndexIsVisible(i);
            }
        }
        updating = false;
    }

    /** While a task runs, the conversation can't change. */
    void setRunning(boolean running) {
        list.setEnabled(!running);
        newButton.setEnabled(!running);
        renameButton.setEnabled(!running);
        deleteButton.setEnabled(!running);
    }

    /** Two lines per conversation: its title, and where it runs, its size and when it was used. */
    private static final class Renderer extends JPanel implements ListCellRenderer<ConversationInfo> {

        private final JLabel title = new JLabel();
        private final JLabel details = new JLabel();

        Renderer() {
            super(new GridLayout(2, 1));
            setBorder(new EmptyBorder(4, 6, 4, 6));
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            details.setFont(details.getFont().deriveFont(details.getFont().getSize2D() - 1.5f));
            add(title);
            add(details);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ConversationInfo> list, ConversationInfo value,
                                                      int index, boolean selected, boolean focused) {
            title.setText(value.title());
            details.setText(value.provider().displayName() + " · " + value.turns()
                    + (value.turns() == 1 ? " message · " : " messages · ") + WHEN.format(value.updated()));
            setToolTipText(value.title() + "  (" + value.model() + ")");
            // Copied into plain Colors: Nimbus ignores a panel background that is one of its own theme colors.
            setBackground(new Color((selected ? list.getSelectionBackground() : list.getBackground()).getRGB()));
            title.setForeground(selected ? list.getSelectionForeground() : list.getForeground());
            details.setForeground(selected ? list.getSelectionForeground() : Color.GRAY);
            setOpaque(true);
            return this;
        }
    }
}
