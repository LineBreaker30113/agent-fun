package com.agentfun.ui;

import com.agentfun.api.AgentControl;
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
import javax.swing.JTextField;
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
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;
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
 * <p>Left: every event, filtered by the "Show" checkboxes, with the selected one in full below.
 * Right: the agent's final answer and the Conversation Optimizer's version of it.
 */
public final class AgentWindow {

    private final AgentControl control;
    private final JFrame frame = new JFrame("Agent Fun");
    private final EventLog log = new EventLog();
    private final JTable table = new JTable(log);
    private final JTextArea detail = textArea(true);
    private final JTextArea agentAnswer = textArea(false);
    private final JTextArea optimizedAnswer = textArea(false);
    private final JTextField taskField = new JTextField();
    private final JButton runButton = new JButton("Run");
    private final JButton stopButton = new JButton("Stop");
    private final JButton newChatButton = new JButton("New chat");
    private final JCheckBox followLatest = new JCheckBox("Follow latest", true);
    private final Map<EventKind, JCheckBox> kindBoxes = new EnumMap<>(EventKind.class);
    private final JLabel status = new JLabel(" ");
    private final Map<Role, long[]> tokens = new EnumMap<>(Role.class);
    private final JSplitPane center;
    private final JSplitPane events;
    private final JSplitPane answers;
    private final Map<Role, RoleControls> roleControls = new EnumMap<>(Role.class);
    private boolean running;

    private AgentWindow(AgentControl control) {
        this.control = control;
        for (Role role : Role.values()) {
            tokens.put(role, new long[4]);
            roleControls.put(role, new RoleControls(role));
        }

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(row(taskRow()));
        top.add(row(agentRow()));
        top.add(row(optimizerRow()));
        top.add(row(filterPanel()));

        setUpTable();
        events = split(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), titled("Selected event", detail), 0.62);
        answers = split(JSplitPane.VERTICAL_SPLIT, titled("Agent's answer", agentAnswer),
                titled("Optimized answer (Conversation Optimizer)", optimizedAnswer), 0.5);
        center = split(JSplitPane.HORIZONTAL_SPLIT, events, answers, 0.6);

        JPanel root = new JPanel(new BorderLayout(0, 6));
        root.setBorder(new EmptyBorder(8, 8, 6, 8));
        root.add(top, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(status, BorderLayout.SOUTH);

        frame.setContentPane(root);
        frame.setSize(1300, 840);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                control.close();
            }
        });
        setRunning(false);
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
            center.setDividerLocation(0.6);
            events.setDividerLocation(0.62);
            answers.setDividerLocation(0.5);
        });
    }

    public JFrame frame() {
        return frame;
    }

    /** Same as typing the task and pressing Run. Call on the Swing thread. */
    public void submit(String task) {
        taskField.setText(task);
        run();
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

    void showAnswer(Role role, String outcome, String text) {
        String shown = "done".equals(outcome) ? text : "[" + outcome + "]" + (text.isBlank() ? "" : "\n\n" + text);
        JTextArea area = role == Role.AGENT ? agentAnswer : optimizedAnswer;
        area.setText(shown);
        area.setCaretPosition(0);
    }

    // ---- Actions ----------------------------------------------------------------------------

    private void run() {
        String task = taskField.getText().strip();
        if (task.isEmpty() || running) {
            return;
        }
        CompletableFuture<Void> done;
        try {
            done = control.submit(task);
        } catch (RuntimeException e) {
            showError(e.getMessage());
            return;
        }
        taskField.setText("");
        agentAnswer.setText("");
        optimizedAnswer.setText("");
        setRunning(true);
        done.whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
            setRunning(false);
            if (error != null) {
                showError(String.valueOf(error));
            }
        }));
    }

    private void newChat() {
        try {
            control.newConversation();
            agentAnswer.setText("");
            optimizedAnswer.setText("");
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
        runButton.setEnabled(!running);
        newChatButton.setEnabled(!running);
        stopButton.setEnabled(running);
        roleControls.values().forEach(controls -> controls.provider.setEnabled(!running));  // can't switch mid-task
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

    private JComponent taskRow() {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.add(bold(new JLabel("Task ")), BorderLayout.WEST);
        row.add(taskField, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttons.add(runButton);
        buttons.add(stopButton);
        buttons.add(newChatButton);
        row.add(buttons, BorderLayout.EAST);

        taskField.setToolTipText("Type a task and press Enter");
        taskField.addActionListener(e -> run());
        runButton.addActionListener(e -> run());
        stopButton.addActionListener(e -> control.stop());
        newChatButton.setToolTipText("Forget the conversation so far");
        newChatButton.addActionListener(e -> newChat());
        return row;
    }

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
        panel.setBorder(BorderFactory.createTitledBorder("Show"));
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
            provider.setToolTipText("Where this agent's model runs. Local (Ollama) is free.");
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
                control.setProvider(role, chosen);
            } catch (RuntimeException e) {
                updating = true;
                provider.setSelectedItem(control.provider(role));
                updating = false;
                showError(e.getMessage());
                return;
            }
            refresh();
            if (role == Role.AGENT) {
                agentAnswer.setText("");
                optimizedAnswer.setText("");
            }
        }

        /** Fills the model and effort lists from the agent's current provider. */
        void refresh() {
            updating = true;
            Provider current = control.provider(role);
            modelItems.removeAllElements();
            current.models().forEach(modelItems::addElement);
            model.setSelectedItem(control.model(role));
            effortItems.removeAllElements();
            current.efforts().forEach(effortItems::addElement);
            effort.setSelectedItem(control.effort(role));
            effort.setToolTipText(current.hasEffort() ? "How hard the model thinks" : current.displayName() + " has no effort setting");
            updating = false;
            setActive(active);
        }

        /** Greys the controls out (used when the optimizer is off). */
        void setActive(boolean on) {
            active = on;
            provider.setEnabled(on && !running);
            model.setEnabled(on);
            effort.setEnabled(on && control.provider(role).hasEffort());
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
        area.setMargin(new java.awt.Insets(6, 8, 6, 8));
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
