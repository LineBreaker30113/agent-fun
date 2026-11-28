package com.agentfun;

import com.agentfun.api.AgentControl;
import com.agentfun.api.Provider;
import com.agentfun.core.AgentSystem;
import com.agentfun.ui.AgentWindow;
import com.agentfun.ui.ConsoleUi;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Opens the real window, connected to {@link FakeAnthropicServer} instead of the API:
 * try the GUI with no key and no cost.
 *
 * <pre>
 *   ./mvnw -q test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.agentfun.GuiPreview
 * </pre>
 *
 * With {@code --screenshot file.png} it runs one task, saves a picture of the window and exits.
 * With {@code --console} it starts the terminal front end instead of the window.
 */
public final class GuiPreview {

    public static void main(String[] args) throws Exception {
        FakeAnthropicServer server = new FakeAnthropicServer();
        AgentControl control = AgentSystem.createWithServer(Provider.ANTHROPIC, server.baseUrl());
        if (args.length > 0 && args[0].equals("--console")) {
            ConsoleUi.run(control);
            server.close();
            return;
        }
        AgentWindow[] window = new AgentWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            window[0] = AgentWindow.create(control);
            window[0].frame().setTitle("Agent Fun (fake API: canned replies, no cost)");
            window[0].show();
        });
        if (args.length < 2 || !args[0].equals("--screenshot")) {
            return;  // the window stays open until you close it
        }

        // Two conversations: an earlier one, and a current one with a follow-up question.
        Thread.sleep(500);
        send(window[0], control, "Which files are in this project?");
        SwingUtilities.invokeAndWait(control::newConversation);
        Thread.sleep(300);
        send(window[0], control, "What time is it and what files are here?");
        send(window[0], control, "Thanks! Can you check both again?");
        Thread.sleep(800);
        File file = new File(args[1]);
        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = window[0].frame();
            BufferedImage image = new BufferedImage(frame.getWidth(), frame.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            frame.getRootPane().paint(g);
            g.dispose();
            try {
                ImageIO.write(image, "png", file);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        System.out.println("Saved " + file.getAbsolutePath());
        System.exit(0);
    }

    /** Types a message into the window, sends it, and waits until both agents are done. */
    private static void send(AgentWindow window, AgentControl control, String message) throws Exception {
        SwingUtilities.invokeAndWait(() -> window.submit(message));
        Thread.sleep(300);
        while (control.isRunning()) {
            Thread.sleep(100);
        }
        Thread.sleep(300);
    }
}
