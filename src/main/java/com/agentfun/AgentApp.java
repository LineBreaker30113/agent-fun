package com.agentfun;

import com.agentfun.api.AgentControl;
import com.agentfun.api.Provider;
import com.agentfun.api.Role;
import com.agentfun.core.AgentSystem;
import com.agentfun.core.ApiKeyFile;
import com.agentfun.ui.AgentWindow;
import com.agentfun.ui.ConsoleUi;

import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Starts the app: picks a provider, builds the two agents, attaches your hooks and opens a
 * front end. This is the only class that sees both sides of the barrier.
 *
 * <pre>
 *   mvn compile exec:java                                          the window
 *   mvn compile exec:java -Dexec.args=--console                    the terminal
 *   mvn compile exec:java -Dexec.args=--provider=anthropic         start on another provider
 * </pre>
 *
 * Without --provider it starts on Kimi when its key file exists, otherwise on the free local
 * model. Each agent's provider can be changed in the window.
 */
public final class AgentApp {

    public static void main(String[] args) {
        List<String> arguments = List.of(args);
        boolean console = arguments.contains("--console") || GraphicsEnvironment.isHeadless();

        Provider provider;
        try {
            provider = chooseProvider(arguments);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(2);
            return;
        }

        AgentControl control;
        try {
            control = AgentSystem.create(provider);
        } catch (IOException e) {
            String message = e.getMessage() + "\n\nOr start on another provider, e.g. --provider=local (free).";
            if (console) {
                System.err.println(message);
            } else {
                showKeyProblem(message);
            }
            System.exit(1);
            return;
        }

        for (Role role : Role.values()) {
            control.addListener(role, new AgentHooks(role));
        }

        if (console) {
            ConsoleUi.run(control);
        } else {
            AgentWindow.open(control);
        }
    }

    private static Provider chooseProvider(List<String> arguments) {
        for (String argument : arguments) {
            if (argument.startsWith("--provider=")) {
                String name = argument.substring("--provider=".length()).toUpperCase(Locale.ROOT);
                try {
                    return Provider.valueOf(name);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Unknown provider '" + name.toLowerCase(Locale.ROOT)
                            + "'. Use --provider=anthropic, --provider=kimi or --provider=local.");
                }
            }
        }
        return ApiKeyFile.exists(Provider.KIMI) ? Provider.KIMI : Provider.LOCAL;
    }

    /** Shows the problem in a text box, so the commands in it can be copied. */
    private static void showKeyProblem(String message) {
        JTextArea text = new JTextArea(message);
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        JOptionPane.showMessageDialog(null, new JScrollPane(text), "Agent Fun: API key", JOptionPane.ERROR_MESSAGE);
    }
}
