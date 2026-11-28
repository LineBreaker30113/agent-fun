package com.agentfun.ui;

import com.agentfun.api.AgentControl;
import com.agentfun.api.ChatEntry;
import com.agentfun.api.ConversationInfo;
import com.agentfun.api.Effort;
import com.agentfun.api.Provider;
import com.agentfun.api.Role;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumnModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * The Swing front end. It reaches the agents only through {@link AgentControl} (to steer them)
 * and {@link GuiListener} (to receive their data); it knows nothing about how they work.
 *
 * <pre>
 *   top:    each agent's provider, model and effort; the "Show" filters for the event log
 *   left:   conversations ({@link ConversationList})
 *   middle: every event, filtered, with the selected one in full below
 *   right:  the current conversation as a chat, with the message box ({@link ChatView})
 * </pre>
 */
public final class AgentWindow {

    private final AgentControl control;
    private final JFrame frame = new JFrame("Agent Fun");
    private final EventLog log = new EventLog();
    private final JTable table = new JTable(log);
    private final JTextArea detail = textArea(true);
    private final ChatView chat;
    private final ConversationList conversations;
    private final JCheckBox followLatest = new JCheckBox("Follow latest", true);
    private final Map<EventKind, JCheckBox> kindBoxes = new EnumMap<>(EventKind.class);
    private final JLabel status = new JLabel(" ");
    private final Map<Role, long[]> tokens = new EnumMap<>(Role.class);
    private final Map<Role, RoleControls> roleControls = new EnumMap<>(Role.class);
    private final JSplitPane outer;
    private final JSplitPane inner;
    private final JSplitPane events;
    private String agentError = "";
    private boolean running;

    private AgentWindow(AgentControl control) {
        this.control = control;
        for (Role role : Role.values()) {
            tokens.put(role, new long[4]);
            roleControls.put(role, new RoleControls(role));
        }
        chat = new ChatView(this::send, control::stop);
        conversations = new ConversationList(this::openConversation, this::newConversation,
                this::renameConversation, this::deleteConversation);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(row(agentRow()));
        top.add(row(optimizerRow()));
        top.add(row(filterPanel()));

        setUpTable();
        events = split(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), titled("Selected event", detail), 0.62);
        inner = split(JSplitPane.HORIZONTAL_SPLIT, events, chat.component(), 0.5);
        outer = split(JSplitPane.HORIZONTAL_SPLIT, conversations.component(), inner, 0.0);

        JPanel root = new JPanel(new BorderLayout(0, 6));
        root.setBorder(new EmptyBorder(8, 8, 6, 8));
        root.add(top, BorderLayout.NORTH);
        root.add(outer, BorderLayout.CENTER);
        root.add(status, BorderLayout.SOUTH);

        frame.setContentPane(root);
        frame.setSize(1440, 880);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                control.close();
            }
        });
        setRunning(false);
        reloadConversation();
    }

    // ---- Public entry points ----------------------------------------------------------------

    /** Builds the window and connects it to the agents. Call on the Swing thread. */
    public static AgentWindow create(AgentControl control) {
        useNimbus();
        AgentWindow window = new AgentWindow(control);
        for (Role role : Role.values()) {
            control.addListener(role, new GuiListener(role, window));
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
            outer.setDividerLocation(250);
            inner.setDividerLocation(0.52);
            events.setDividerLocation(0.62);
            chat.focusInput();
        });
    }

    public JFrame frame() {
        return frame;
    }

    /** Same as typing the message and pressing Send. Call on the Swing thread. */
    public void submit(String message) {
        chat.setInput(message);
        send();
    }

    // ---- Called by GuiListener, on the Swing thread ---------------------------------------

    void addEvent(EventLog.Row row) {
        if (log.add(row) && followLatest.isSelected()) {
            selectRow(log.getRowCount() - 1);
        }
    }

    void addUsage(Role role, long input, long output, long cacheRead, long cacheWrite) {
        long[] total = tokens.get(role);
        total[0] += input;
        total[1] += output;
        total[2] += cacheRead;
        total[3] += cacheWrite;
        updateStatus();
    }

    void taskStarted(Role role, String task) {
        if (role == Role.AGENT) {
            agentError = "";
            chat.add(new ChatEntry(ChatEntry.Speaker.YOU, task, "", Instant.now()));
            chat.setWorking("Agent is working…");
        } else {
            chat.setWorking("Conversation Optimizer is rewriting the answer…");
        }
    }

    void taskError(Role role, String message) {
        if (role == Role.AGENT) {
            agentError = message;
        }
    }

    void taskFinished(Role role, String outcome, String text) {
        ChatEntry.Speaker speaker = role == Role.AGENT ? ChatEntry.Speaker.AGENT : ChatEntry.Speaker.OPTIMIZER;
        String shown = text.isBlank() && role == Role.AGENT ? agentError : text;
        chat.add(new ChatEntry(speaker, shown, outcome, Instant.now()));
        chat.setWorking("");
    }

    /** The Agent moved to another conversation: show it, refresh the list and its provider/model. */
    void conversationOpened() {
        reloadConversation();
        roleControls.get(Role.AGENT).refresh();
    }

    // ---- Actions ----------------------------------------------------------------------------

    private void send() {
        if (running) {
            return;
        }
        String message = chat.takeInput();
        if (message.isEmpty()) {
            return;
        }
        CompletableFuture<Void> done;
        try {
            done = control.submit(message);
        } catch (RuntimeException e) {
            chat.setInput(message);
            showError(e.getMessage());
            return;
        }
        setRunning(true);
        done.whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
            setRunning(false);
            reloadConversation();  // the saved version: new title, message count, final answers
            if (error != null) {
                showError(String.valueOf(error));
            }
        }));
    }

    /** Shows the current conversation and the list, as the agents' side has them. */
    private void reloadConversation() {
        chat.show(control.transcript());
        refreshList();
    }

    private void refreshList() {
        conversations.show(control.conversations(), control.currentConversation().id());
    }

    private void openConversation(String id) {
        try {
            control.openConversation(id);  // the listener event reloads the chat
        } catch (RuntimeException e) {
            refreshList();  // puts the selection back on the current conversation
            showError(e.getMessage());
        }
    }

    private void newConversation() {
        try {
            control.newConversation();
            chat.focusInput();
        } catch (RuntimeException e) {
            showError(e.getMessage());
        }
    }

    private void renameConversation(ConversationInfo conversation) {
        Object title = JOptionPane.showInputDialog(frame, "New title:", "Rename conversation",
                JOptionPane.PLAIN_MESSAGE, null, null, conversation.title());
        if (title == null || title.toString().isBlank()) {
            return;
        }
        try {
            control.renameConversation(conversation.id(), title.toString());
            refreshList();
        } catch (RuntimeException e) {
            showError(e.getMessage());
        }
    }

    private void deleteConversation(ConversationInfo conversation) {
        int choice = JOptionPane.showConfirmDialog(frame,
                "Delete \"" + conversation.title() + "\"?\nIts saved file is removed; this can't be undone.",
                "Delete conversation", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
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
                JTextArea input = textArea(true);
                input.setText(inputJson);
                input.setRows(6);
                input.setColumns(50);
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
        chat.setRunning(running);
        conversations.setRunning(running);
        roleControls.values().forEach(RoleControls::refreshEnabled);  // no provider switch mid-task
        updateStatus();
    }

    private void updateStatus() {
        StringBuilder text = new StringBuilder(running ? "Running…" : "Idle");
        for (Role role : Role.values()) {
            long[] total = tokens.get(role);
            text.append("      ").append(role.displayName()).append(": ")
                    .append(String.format("%,d in · %,d out · %,d cache read · %,d cache write",
                            total[0], total[1], total[2], total[3]));
        }
        status.setText(text.toString());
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

    // ---- Layout -----------------------------------------------------------------------------

    private JComponent agentRow() {
        JPanel row = flow();
        row.add(bold(new JLabel(Role.AGENT.displayName())));
        roleControls.get(Role.AGENT).addTo(row);
        row.add(new JLabel("  Max steps"));
        JSpinner steps = new JSpinner(new SpinnerNumberModel(control.maxSteps(), 1, 100, 1));
        steps.addChangeListener(e -> control.setMaxSteps((Integer) steps.getValue()));
        row.add(steps);
        JCheckBox ask = new JCheckBox("Ask before running tools");
        ask.addActionListener(e -> control.setToolApprover(ask.isSelected() ? this::askApproval : null));
        row.add(ask);
        return row;
    }

    private JComponent optimizerRow() {
        JPanel row = flow();
        row.add(bold(new JLabel(Role.OPTIMIZER.displayName())));
        JCheckBox on = new JCheckBox("On", control.isOptimizerEnabled());
        RoleControls controls = roleControls.get(Role.OPTIMIZER);
        on.addActionListener(e -> {
            control.setOptimizerEnabled(on.isSelected());
            controls.setActive(on.isSelected());
        });
        row.add(on);
        controls.addTo(row);
        JLabel hint = new JLabel("  rewrites each final answer in fewer, clearer words");
        hint.setForeground(Color.GRAY);
        row.add(hint);
        return row;
    }

    private JComponent filterPanel() {
        JPanel kinds = new JPanel(new GridLayout(0, 7, 6, 0));
        for (EventKind kind : EventKind.values()) {
            JCheckBox box = new JCheckBox(kind.label(), log.isKindShown(kind));
            if (kind.color() != null) {
                box.setForeground(kind.color());
            }
            box.setToolTipText("AgentListener." + kind.hook() + "(...)");
            box.addActionListener(e -> keepSelection(() -> log.setKindShown(kind, box.isSelected())));
            kindBoxes.put(kind, box);
            kinds.add(box);
        }

        JPanel extras = flow();
        extras.add(new JLabel("Agents:"));
        for (Role role : Role.values()) {
            JCheckBox box = new JCheckBox(role.displayName(), true);
            box.addActionListener(e -> keepSelection(() -> log.setRoleShown(role, box.isSelected())));
            extras.add(box);
        }
        JButton all = new JButton("Show all");
        all.addActionListener(e -> showKinds(kind -> true));
        JButton defaults = new JButton("Defaults");
        defaults.addActionListener(e -> showKinds(EventKind::shownByDefault));
        JButton clear = new JButton("Clear log");
        clear.addActionListener(e -> {
            log.clear();
            detail.setText("");
        });
        extras.add(new JLabel("     "));
        extras.add(all);
        extras.add(defaults);
        extras.add(clear);
        extras.add(followLatest);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder("Show in the event log"));
        panel.add(kinds, BorderLayout.CENTER);
        panel.add(extras, BorderLayout.SOUTH);
        return panel;
    }

    private void setUpTable() {
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        TableColumnModel columns = table.getColumnModel();
        int[] widths = {70, 155, 40, 120};  // the Summary column takes the rest
        for (int i = 0; i < widths.length; i++) {
            columns.getColumn(i).setPreferredWidth(widths[i]);
            columns.getColumn(i).setWidth(widths[i]);
            columns.getColumn(i).setMaxWidth(widths[i] + 80);
        }
        table.setDefaultRenderer(Object.class, new KindRenderer());
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showSelected();
            }
        });
        // Clicking an older row stops "Follow latest", so new events don't pull the view away.
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                if (row >= 0 && row < log.getRowCount() - 1) {
                    followLatest.setSelected(false);
                }
            }
        });
    }

    private void showSelected() {
        int index = table.getSelectedRow();
        if (index < 0) {
            return;
        }
        EventLog.Row row = log.rowAt(index);
        String header = row.time().format(EventLog.TIME) + "  ·  " + row.role().displayName()
                + (row.step() > 0 ? "  ·  step " + row.step() : "")
                + "  ·  " + row.kind().label() + "   (AgentListener." + row.kind().hook() + ")\n\n";
        detail.setText(header + row.detail());
        detail.setCaretPosition(0);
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
        keepSelection(() -> log.showOnly(kinds));
    }

    /** Changes the filter but keeps the selected event selected, if it is still shown. */
    private void keepSelection(Runnable filterChange) {
        int index = table.getSelectedRow();
        EventLog.Row selected = index >= 0 ? log.rowAt(index) : null;
        filterChange.run();
        int newIndex = selected == null ? -1 : log.indexOf(selected);
        if (newIndex >= 0) {
            selectRow(newIndex);
        } else {
            detail.setText("");
        }
    }

    private void selectRow(int index) {
        table.setRowSelectionInterval(index, index);
        table.scrollRectToVisible(table.getCellRect(index, 0, true));
    }

    /**
     * Provider, Model and Effort for one agent. Switching the provider refills the model and
     * effort lists with what that provider offers.
     */
    private final class RoleControls {

        final Role role;
        final JComboBox<Provider> provider = new JComboBox<>(Provider.values());
        final DefaultComboBoxModel<String> modelItems = new DefaultComboBoxModel<>();
        final JComboBox<String> model = new JComboBox<>(modelItems);
        final DefaultComboBoxModel<Effort> effortItems = new DefaultComboBoxModel<>();
        final JComboBox<Effort> effort = new JComboBox<>(effortItems);
        boolean active = true;
        boolean updating;

        RoleControls(Role role) {
            this.role = role;
            provider.setSelectedItem(control.provider(role));
            provider.setToolTipText(role == Role.AGENT
                    ? "Where this agent's model runs. Local (Ollama) is free. Switching starts a new conversation."
                    : "Where this agent's model runs. Local (Ollama) is free.");
            model.setEditable(true);
            model.setPrototypeDisplayValue("kimi-k3.1-pro-highspeed  ");
            model.setToolTipText("Pick a model or type any model id this provider knows");
            refresh();
            provider.addActionListener(e -> switchProvider());
            model.addActionListener(e -> {
                Object value = model.getSelectedItem();
                if (!updating && value != null && !value.toString().isBlank()) {
                    control.setModel(role, value.toString());
                }
            });
            effort.addActionListener(e -> {
                if (!updating && effort.getSelectedItem() != null) {
                    control.setEffort(role, (Effort) effort.getSelectedItem());
                }
            });
        }

        void addTo(JPanel row) {
            row.add(new JLabel("  Provider"));
            row.add(provider);
            row.add(new JLabel("  Model"));
            row.add(model);
            row.add(new JLabel("  Effort"));
            row.add(effort);
        }

        private void switchProvider() {
            Provider chosen = (Provider) provider.getSelectedItem();
            if (updating || chosen == null || chosen == control.provider(role)) {
                return;
            }
            try {
                control.setProvider(role, chosen);  // for the Agent, the listener event then shows the new conversation
            } catch (RuntimeException e) {
                updating = true;
                provider.setSelectedItem(control.provider(role));
                updating = false;
                showError(e.getMessage());
                return;
            }
            refresh();
        }

        /** Fills the lists from the agent's current provider (opening a conversation can change it). */
        void refresh() {
            updating = true;
            Provider current = control.provider(role);
            provider.setSelectedItem(current);
            modelItems.removeAllElements();
            current.models().forEach(modelItems::addElement);
            model.setSelectedItem(control.model(role));
            effortItems.removeAllElements();
            current.efforts().forEach(effortItems::addElement);
            effort.setSelectedItem(control.effort(role));
            effort.setToolTipText(current.hasEffort() ? "How hard the model thinks" : current.displayName() + " has no effort setting");
            updating = false;
            refreshEnabled();
        }

        /** Greys the controls out when the optimizer is off. */
        void setActive(boolean on) {
            active = on;
            refreshEnabled();
        }

        void refreshEnabled() {
            provider.setEnabled(active && !running);
            model.setEnabled(active);
            effort.setEnabled(active && control.provider(role).hasEffort());
        }
    }

    private final class KindRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int column) {
            Component cell = super.getTableCellRendererComponent(table, value, selected, focused, row, column);
            if (!selected) {
                Color color = log.rowAt(row).kind().color();
                cell.setForeground(color != null ? color : table.getForeground());
            }
            return cell;
        }
    }

    // ---- Small helpers ----------------------------------------------------------------------

    private static void useNimbus() {
        try {
            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(info.getName())) {
                    UIManager.setLookAndFeel(info.getClassName());
                    return;
                }
            }
        } catch (ReflectiveOperationException | UnsupportedLookAndFeelException e) {
            // Keep the default look.
        }
    }

    private static JTextArea textArea(boolean monospaced) {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setMargin(new Insets(6, 8, 6, 8));
        if (monospaced) {
            area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        }
        return area;
    }

    private static JLabel bold(JLabel label) {
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        return label;
    }

    private static JPanel flow() {
        return new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    }

    private static JComponent titled(String title, JTextArea area) {
        JScrollPane scroll = new JScrollPane(area);
        scroll.setBorder(BorderFactory.createTitledBorder(title));
        return scroll;
    }

    private static JSplitPane split(int orientation, Component first, Component second, double weight) {
        JSplitPane split = new JSplitPane(orientation, first, second);
        split.setResizeWeight(weight);
        split.setContinuousLayout(true);
        return split;
    }

    /** Lets a row of the top panel grow sideways but not taller than it needs. */
    private static JComponent row(JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        component.setMaximumSize(new Dimension(Integer.MAX_VALUE, component.getPreferredSize().height));
        return component;
    }
}
