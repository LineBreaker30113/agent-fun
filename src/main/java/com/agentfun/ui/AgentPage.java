package com.agentfun.ui;

import com.agentfun.api.AgentControl;
import com.agentfun.api.ConversationInfo;
import com.agentfun.api.ChatEntry;
import com.agentfun.api.Role;
import com.agentfun.api.ToolApprover;

import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JToggleButton;
import javax.swing.SpinnerNumberModel;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The Agent page: everything the User page leaves out, for the current chat only. Each agent's
 * provider, model and effort; what shows where (the Agent view and User view buttons in the
 * header switch the checkboxes below between this page's chat and the User page's steps); the
 * chat with an expandable header for every event of a ticked kind; and the token totals.
 */
final class AgentPage {

    private final AgentControl control;
    private final EventLog log;
    private final Timeline timeline;
    private final Map<Role, ProviderControls> providers = new EnumMap<>(Role.class);
    private final Map<EventKind, JCheckBox> kindBoxes = new EnumMap<>(EventKind.class);
    private final Map<EventKind, JCheckBox> stepBoxes = new EnumMap<>(EventKind.class);
    private final JLabel title = new JLabel(" ");
    private final JLabel state = new JLabel(" ");
    private final JButton stop = new JButton("Stop");
    private final JCheckBox followLatest = new JCheckBox("Follow latest", true);
    private final JLabel tokens = new JLabel(" ");
    private final JPanel panel = new JPanel(new BorderLayout(0, 6));
    private final CardLayout views = new CardLayout();
    private final JPanel filters = new JPanel(views);  // the Agent view's checkboxes, or the User view's
    private final JToggleButton agentView = small(new JToggleButton("Agent view", true));
    private final JToggleButton userView = small(new JToggleButton("User view"));
    private final Runnable onStepsChanged;

    /** Checkbox columns in the filters: 19 kinds fit in two rows, which keeps the bar thin. */
    private static final int KIND_COLUMNS = 10;
    private static final String AGENT_VIEW = "agent";
    private static final String USER_VIEW = "user";

    /** @param onStepsChanged called when the choice of what counts as a step on the User page changes */
    AgentPage(AgentControl control, EventLog log, Consumer<String> showError, BooleanSupplier running,
              ToolApprover approver, Runnable onStepsChanged) {
        this.control = control;
        this.log = log;
        this.timeline = new Timeline(log);
        this.onStepsChanged = onStepsChanged;
        for (Role role : Role.values()) {
            providers.put(role, new ProviderControls(control, role, showError, running));
        }

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(row(headerRow()));
        top.add(row(agentRow(approver)));
        top.add(row(optimizerRow()));
        filters.add(showEventsPanel(), AGENT_VIEW);
        filters.add(stepsPanel(), USER_VIEW);
        top.add(row(filters));

        tokens.setForeground(Theme.COMMENT);
        panel.setBorder(new EmptyBorder(8, 8, 6, 8));
        panel.add(top, BorderLayout.NORTH);
        panel.add(timeline.component(), BorderLayout.CENTER);
        panel.add(tokens, BorderLayout.SOUTH);
    }

    JComponent component() {
        return panel;
    }

    Timeline timeline() {
        return timeline;
    }

    void showConversation(ConversationInfo conversation, List<ChatEntry> transcript) {
        title.setText("Chat: " + conversation.title());
        timeline.showConversation(conversation.id(), transcript);
    }

    void setRunning(boolean running) {
        state.setText(running ? "   ● Running" : "   Idle");
        state.setForeground(running ? Theme.GREEN : Theme.COMMENT);
        stop.setEnabled(running);
        providers.values().forEach(ProviderControls::refreshEnabled);
    }

    void setTokens(String text) {
        tokens.setText(text);
    }

    /** Opening a chat can move the Agent to another provider and model. */
    void refreshAgentProvider() {
        providers.get(Role.AGENT).refresh();
    }

    private JComponent headerRow() {
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 3f));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.add(title);
        left.add(state);
        stop.addActionListener(e -> control.stop());
        JPanel row = new JPanel(new BorderLayout());
        row.setBorder(new EmptyBorder(0, 4, 6, 4));
        row.add(left, BorderLayout.WEST);
        row.add(viewButtons(), BorderLayout.CENTER);
        row.add(stop, BorderLayout.EAST);
        return row;
    }

    /** What shows where: pick the view whose checkboxes show below, or put that view back to its defaults. */
    private JComponent viewButtons() {
        ButtonGroup group = new ButtonGroup();
        group.add(agentView);
        group.add(userView);
        agentView.setToolTipText("Below: which events show as expandable headers in this page's chat");
        userView.setToolTipText("Below: which events count as steps in the User page's Steps column");
        agentView.addActionListener(e -> views.show(filters, AGENT_VIEW));
        userView.addActionListener(e -> views.show(filters, USER_VIEW));
        JButton defaults = button("Defaults", () -> {
            if (agentView.isSelected()) {
                showKinds(EventKind::shownByDefault);
            } else {
                stepDefaults();
            }
        });
        defaults.setToolTipText("Puts the checkboxes of the view shown below back to their defaults");
        JLabel label = small(new JLabel("Show options for"));
        label.setForeground(Theme.COMMENT);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttons.add(label);
        buttons.add(agentView);
        buttons.add(userView);
        buttons.add(defaults);
        buttons.add(new JLabel("    "));
        return buttons;
    }

    private JComponent agentRow(ToolApprover approver) {
        JPanel row = flow();
        row.add(bold(new JLabel(Role.AGENT.displayName())));
        providers.get(Role.AGENT).addTo(row);
        row.add(new JLabel("  Max steps"));
        JSpinner steps = new JSpinner(new SpinnerNumberModel(control.maxSteps(), 1, 100, 1));
        steps.addChangeListener(e -> control.setMaxSteps((Integer) steps.getValue()));
        row.add(steps);
        JCheckBox ask = new JCheckBox("Ask before running tools");
        ask.addActionListener(e -> control.setToolApprover(ask.isSelected() ? approver : null));
        row.add(ask);
        return row;
    }

    private JComponent optimizerRow() {
        JPanel row = flow();
        row.add(bold(new JLabel(Role.OPTIMIZER.displayName())));
        JCheckBox on = new JCheckBox("On", control.isOptimizerEnabled());
        ProviderControls controls = providers.get(Role.OPTIMIZER);
        on.addActionListener(e -> {
            control.setOptimizerEnabled(on.isSelected());
            controls.setActive(on.isSelected());
        });
        row.add(on);
        controls.addTo(row);
        return row;
    }

    private JComponent showEventsPanel() {
        JPanel kinds = new JPanel(new GridLayout(0, KIND_COLUMNS, 4, 0));
        for (EventKind kind : EventKind.values()) {
            JCheckBox box = small(new JCheckBox(kind.label(), log.isKindShown(kind)));
            box.setForeground(kind.color());
            box.setToolTipText("AgentListener." + kind.hook() + "(...)");
            box.addActionListener(e -> {
                log.setKindShown(kind, box.isSelected());
                timeline.refresh();
            });
            kindBoxes.put(kind, box);
            kinds.add(box);
        }

        JPanel extras = flow();
        extras.add(new JLabel("Agents:"));
        for (Role role : Role.values()) {
            JCheckBox box = small(new JCheckBox(role.displayName(), true));
            box.addActionListener(e -> {
                log.setRoleShown(role, box.isSelected());
                timeline.refresh();
            });
            extras.add(box);
        }
        extras.add(new JLabel("     "));
        extras.add(button("Show all", () -> showKinds(kind -> true)));
        extras.add(button("Expand all", timeline::expandAll));
        extras.add(button("Collapse all", timeline::collapseAll));
        small(followLatest);
        followLatest.addActionListener(e -> timeline.setFollowLatest(followLatest.isSelected()));
        extras.add(followLatest);

        JPanel box = new JPanel(new BorderLayout());
        box.setBorder(new EmptyBorder(4, 4, 0, 4));
        box.add(kinds, BorderLayout.CENTER);
        box.add(extras, BorderLayout.SOUTH);
        return box;
    }

    /** Which kinds of events the User page lists as steps, and the latest-step box under its chat. */
    private JComponent stepsPanel() {
        JPanel kinds = new JPanel(new GridLayout(0, KIND_COLUMNS, 4, 0));
        for (EventKind kind : EventKind.values()) {
            JCheckBox box = small(new JCheckBox(kind.label(), log.isStepKind(kind)));
            box.setForeground(kind.color());
            box.setToolTipText("List AgentListener." + kind.hook() + "(...) events as steps");
            box.addActionListener(e -> {
                log.setStepKind(kind, box.isSelected());
                onStepsChanged.run();
            });
            stepBoxes.put(kind, box);
            kinds.add(box);
        }

        JPanel extras = flow();
        JCheckBox lastStep = small(new JCheckBox("While the agent works, show the latest step's content under the User page chat",
                log.isLastStepInChat()));
        lastStep.addActionListener(e -> {
            log.setLastStepInChat(lastStep.isSelected());
            onStepsChanged.run();
        });
        extras.add(lastStep);

        JPanel box = new JPanel(new BorderLayout());
        box.setBorder(new EmptyBorder(4, 4, 0, 4));
        box.add(kinds, BorderLayout.CENTER);
        box.add(extras, BorderLayout.SOUTH);
        return box;
    }

    private void stepDefaults() {
        EnumSet<EventKind> defaults = EnumSet.noneOf(EventKind.class);
        for (EventKind kind : EventKind.values()) {
            stepBoxes.get(kind).setSelected(kind.stepByDefault());
            if (kind.stepByDefault()) {
                defaults.add(kind);
            }
        }
        log.stepsOnly(defaults);
        onStepsChanged.run();
    }

    private void showKinds(Predicate<EventKind> shown) {
        EnumSet<EventKind> kinds = EnumSet.noneOf(EventKind.class);
        for (EventKind kind : EventKind.values()) {
            boolean on = shown.test(kind);
            kindBoxes.get(kind).setSelected(on);
            if (on) {
                kinds.add(kind);
            }
        }
        log.showOnly(kinds);
        timeline.refresh();
    }

    private static JButton button(String text, Runnable action) {
        JButton button = small(new JButton(text));
        button.setMargin(new Insets(1, 8, 1, 8));
        button.addActionListener(e -> action.run());
        return button;
    }

    /** A slightly smaller font and less padding, so the filter bar stays thin. */
    private static <T extends JComponent> T small(T component) {
        component.setFont(component.getFont().deriveFont(component.getFont().getSize2D() - 1f));
        if (component instanceof JCheckBox box) {
            box.setMargin(new Insets(0, 2, 0, 2));
        } else if (component instanceof JToggleButton toggle) {
            toggle.setMargin(new Insets(1, 8, 1, 8));
        }
        return component;
    }

    private static JLabel bold(JLabel label) {
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        return label;
    }

    private static JPanel flow() {
        return new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    }

    /** Lets a row of the top panel grow sideways but not taller than it needs. */
    private static JComponent row(JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        component.setMaximumSize(new Dimension(Integer.MAX_VALUE, component.getPreferredSize().height));
        return component;
    }
}
