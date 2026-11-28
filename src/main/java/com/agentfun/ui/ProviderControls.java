package com.agentfun.ui;

import com.agentfun.api.AgentControl;
import com.agentfun.api.Effort;
import com.agentfun.api.Provider;
import com.agentfun.api.Role;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Provider, Model and Effort for one agent. Switching the provider refills the model and
 * effort lists with what that provider offers. Swing thread only.
 */
final class ProviderControls {

    private final AgentControl control;
    private final Role role;
    private final Consumer<String> showError;
    private final BooleanSupplier running;
    private final JComboBox<Provider> provider = new JComboBox<>(Provider.values());
    private final DefaultComboBoxModel<String> modelItems = new DefaultComboBoxModel<>();
    private final JComboBox<String> model = new JComboBox<>(modelItems);
    private final DefaultComboBoxModel<Effort> effortItems = new DefaultComboBoxModel<>();
    private final JComboBox<Effort> effort = new JComboBox<>(effortItems);
    private boolean active = true;
    private boolean updating;

    ProviderControls(AgentControl control, Role role, Consumer<String> showError, BooleanSupplier running) {
        this.control = control;
        this.role = role;
        this.showError = showError;
        this.running = running;
        provider.setToolTipText(role == Role.AGENT
                ? "Where this agent's model runs. Local (Ollama) is free. Switching starts a new chat."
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
            control.setProvider(role, chosen);  // for the Agent, the listener event then shows the new chat
        } catch (RuntimeException e) {
            updating = true;
            provider.setSelectedItem(control.provider(role));
            updating = false;
            showError.accept(e.getMessage());
            return;
        }
        refresh();
    }

    /** Fills the lists from the agent's current provider (opening a chat can change it). */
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

    /** Greys the controls out (used when the optimizer is off). */
    void setActive(boolean on) {
        active = on;
        refreshEnabled();
    }

    /** The provider can't change while a task runs. */
    void refreshEnabled() {
        provider.setEnabled(active && !running.getAsBoolean());
        model.setEnabled(active);
        effort.setEnabled(active && control.provider(role).hasEffort());
    }
}
