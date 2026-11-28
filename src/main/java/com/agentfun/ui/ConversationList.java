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
import java.awt.Insets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;

/**
 * The chat list on the User page: every conversation, newest first, with where it runs and
 * how big it is; New, Rename and Delete below. Swing thread only.
 */
final class ConversationList {

    /** 10% wider than the first version's 240 pixels, so titles get cut off less. */
    static final int WIDTH = 264;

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
        list.setFixedCellWidth(120);  // cells take the list's width; long titles end in "…" instead of scrolling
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
        scroll.setBorder(BorderFactory.createTitledBorder("Chats"));
        JPanel buttons = new JPanel(new GridLayout(1, 3, 4, 0));
        for (JButton button : List.of(newButton, renameButton, deleteButton)) {
            button.setMargin(new Insets(2, 4, 2, 4));  // so "Rename" fits in a third of the list's width
            buttons.add(button);
        }
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        panel.setPreferredSize(new Dimension(WIDTH, 400));
        panel.setMinimumSize(new Dimension(170, 100));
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

    /** Three lines per chat: its title; provider and model; size and when it was last used. */
    private static final class Renderer extends JPanel implements ListCellRenderer<ConversationInfo> {

        private final JLabel title = new JLabel();
        private final JLabel provider = new JLabel();
        private final JLabel details = new JLabel();

        Renderer() {
            super(new GridLayout(3, 1));
            setBorder(new EmptyBorder(5, 8, 5, 8));
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            Font small = details.getFont().deriveFont(details.getFont().getSize2D() - 1f);
            provider.setFont(small);
            details.setFont(small);
            add(title);
            add(provider);
            add(details);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ConversationInfo> list, ConversationInfo value,
                                                      int index, boolean selected, boolean focused) {
            title.setText(value.title());
            provider.setText(value.provider().displayName() + " · " + value.model());
            details.setText(value.turns() + (value.turns() == 1 ? " message · " : " messages · ")
                    + WHEN.format(value.updated()));
            setToolTipText(value.title());
            // Copied into plain Colors: some looks ignore a panel background that is one of their theme colors.
            setBackground(new Color((selected ? list.getSelectionBackground() : list.getBackground()).getRGB()));
            Color text = selected ? list.getSelectionForeground() : list.getForeground();
            title.setForeground(text);
            provider.setForeground(selected ? text : Theme.CYAN);
            details.setForeground(selected ? text : Theme.COMMENT);
            setOpaque(true);
            return this;
        }
    }
}
