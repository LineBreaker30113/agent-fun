package com.agentfun.ui;

import com.agentfun.api.ConversationInfo;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.util.function.Consumer;

/**
 * The User page: where you use the agent. Your chats on the left (with each one's provider and
 * model), the chat itself as the big area in the middle (your messages and the optimized
 * answers), and a thin, fixed-width list of finished steps on the right.
 */
final class UserPage {

    final ConversationList chats;
    final ChatView chat;
    final StepList steps;
    private final JSplitPane split;
    private final JPanel panel = new JPanel(new BorderLayout());

    UserPage(EventLog log, Runnable onSend, Runnable onStop, Consumer<String> onOpen, Runnable onNew,
             Consumer<ConversationInfo> onRename, Consumer<ConversationInfo> onDelete,
             Consumer<EventLog.Row> onOpenStep) {
        chats = new ConversationList(onOpen, onNew, onRename, onDelete);
        chat = new ChatView(onSend, onStop);
        steps = new StepList(log, onOpenStep);
        JPanel chatAndSteps = new JPanel(new BorderLayout(8, 0));
        chatAndSteps.add(chat.component(), BorderLayout.CENTER);
        chatAndSteps.add(steps.component(), BorderLayout.EAST);  // keeps its width; the chat takes the rest
        split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, chats.component(), chatAndSteps);
        split.setResizeWeight(0.0);
        split.setContinuousLayout(true);
        panel.setBorder(new EmptyBorder(8, 8, 8, 8));
        panel.add(split, BorderLayout.CENTER);
    }

    JComponent component() {
        return panel;
    }

    /** Call once the window is visible, when the sizes are known. */
    void placeDividers() {
        split.setDividerLocation(ConversationList.WIDTH);
    }
}
