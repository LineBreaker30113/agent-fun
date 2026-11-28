package com.agentfun;

import com.agentfun.api.AgentControl;
import com.agentfun.api.Provider;
import com.agentfun.core.AgentSystem;
import com.agentfun.ui.AgentWindow;
import com.agentfun.ui.ConsoleUi;

import javax.imageio.ImageIO;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JTabbedPane;
import javax.swing.JToggleButton;
import javax.swing.RootPaneContainer;
import javax.swing.SwingUtilities;
import javax.swing.event.HyperlinkEvent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opens the real window, connected to {@link FakeAnthropicServer} instead of the API:
 * try the GUI with no key and no cost.
 *
 * <pre>
 *   mvn -q test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.agentfun.GuiPreview
 * </pre>
 *
 * With {@code --screenshot prefix} it holds two chats, saves pictures of both pages, of the User
 * page while the agent works, of a step's window, and of the User page after a restart (chats
 * saved under target/preview-conversations), and exits. With {@code --console} it starts the
 * terminal front end instead of the window.
 */
public final class GuiPreview {

    public static void main(String[] args) throws Exception {
        FakeAnthropicServer server = new FakeAnthropicServer();
        boolean screenshots = args.length >= 2 && args[0].equals("--screenshot");
        // Screenshots save chats under target/ (to show them again after a restart); otherwise nothing is saved.
        Path folder = screenshots ? emptyFolder(Path.of("target", "preview-conversations")) : null;
        AgentControl control = AgentSystem.createWithServer(Provider.ANTHROPIC, server.baseUrl(), folder);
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
        if (!screenshots) {
            return;  // the window stays open until you close it
        }

        // Two chats: an earlier one, and a current one with a follow-up question.
        Thread.sleep(500);
        send(window[0], control, "Which files are in this project?");
        SwingUtilities.invokeAndWait(control::newConversation);
        Thread.sleep(300);
        send(window[0], control, "What time is it and what files are here?");
        send(window[0], control, "Thanks! Can you check both again?");
        Thread.sleep(800);
        JFrame frame = window[0].frame();
        JTabbedPane pages = (JTabbedPane) frame.getContentPane();
        save(frame, new File(args[1] + "-user.png"));

        // While the agent works: slow replies, so the latest step shows under the chat.
        server.setDelayMillis(1200);
        SwingUtilities.invokeAndWait(() -> window[0].submit("And one more time, please."));
        Thread.sleep(3300);
        save(frame, new File(args[1] + "-user-working.png"));
        SwingUtilities.invokeAndWait(() -> printLastSteps((Container) pages.getComponentAt(0), "While working", 4));
        while (control.isRunning()) {
            Thread.sleep(100);
        }
        server.setDelayMillis(0);
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> printLastSteps((Container) pages.getComponentAt(0), "When done", 4));

        // A step's tooltip, then a click on it, which opens its own window.
        SwingUtilities.invokeAndWait(() -> hoverAndClickFirstStep((Container) pages.getComponentAt(0)));
        Thread.sleep(800);
        for (Window open : Window.getWindows()) {
            if (open instanceof JDialog dialog && dialog.isVisible()) {
                save(dialog, new File(args[1] + "-step-window.png"));
                SwingUtilities.invokeAndWait(dialog::dispose);
            }
        }

        // The Agent page, with the last tool call and tool result expanded.
        SwingUtilities.invokeAndWait(() -> {
            pages.setSelectedIndex(1);
            JEditorPane timeline = find((Container) pages.getComponentAt(1), JEditorPane.class).get(0);
            for (String id : lastToolEvents(timeline.getText(), 2)) {
                timeline.fireHyperlinkUpdate(new HyperlinkEvent(timeline, HyperlinkEvent.EventType.ACTIVATED, null, "event:" + id));
            }
        });
        Thread.sleep(800);
        save(frame, new File(args[1] + "-agent.png"));

        // The header's User view button: the checkboxes switch to what counts as a step on the User page.
        SwingUtilities.invokeAndWait(() -> {
            for (JToggleButton button : find((Container) pages.getComponentAt(1), JToggleButton.class)) {
                if (button.getText().equals("User view")) {
                    button.doClick();
                }
            }
        });
        Thread.sleep(400);
        save(frame, new File(args[1] + "-agent-user-view.png"));

        // A restart: a new window on the same saved chats. Opening the earlier chat must bring its steps back.
        String chatId = control.currentConversation().id();
        SwingUtilities.invokeAndWait(frame::dispose);
        control.close();
        AgentControl restarted = AgentSystem.createWithServer(Provider.ANTHROPIC, server.baseUrl(), folder);
        AgentWindow[] second = new AgentWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            second[0] = AgentWindow.create(restarted);
            second[0].frame().setTitle("Agent Fun (after a restart)");
            second[0].show();
        });
        Thread.sleep(800);
        SwingUtilities.invokeAndWait(() -> restarted.openConversation(chatId));
        Thread.sleep(1200);
        SwingUtilities.invokeAndWait(() -> {
            Container userPage = (Container) ((JTabbedPane) second[0].frame().getContentPane()).getComponentAt(0);
            for (JList<?> list : find(userPage, JList.class)) {
                System.out.println("After restart, a list on the User page has " + list.getModel().getSize() + " lines");
            }
        });
        save(second[0].frame(), new File(args[1] + "-after-restart.png"));
        System.exit(0);
    }

    private static Path emptyFolder(Path folder) throws Exception {
        if (Files.isDirectory(folder)) {
            try (var files = Files.list(folder)) {
                for (Path file : files.toList()) {
                    Files.delete(file);
                }
            }
        }
        return folder;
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

    /** Prints the headings of the Steps column's last few steps ("In progress: …" for those not finished). */
    private static void printLastSteps(Container userPage, String when, int count) {
        for (JList<?> list : find(userPage, JList.class)) {
            List<String> headings = new ArrayList<>();
            for (int i = 0; i < list.getModel().getSize(); i++) {
                Rectangle cell = list.getCellBounds(i, i);
                MouseEvent at = new MouseEvent(list, MouseEvent.MOUSE_MOVED, 0, 0, cell.x + 20, cell.y + cell.height / 2, 0, false);
                String tip = list.getToolTipText(at);
                if (tip != null && tip.contains("Click to open")) {
                    headings.add(tip.substring(0, tip.indexOf("</b>")).replaceAll("<[^>]+>", ""));
                }
            }
            if (!headings.isEmpty()) {
                System.out.println(when + ", the last steps: " + headings.subList(Math.max(0, headings.size() - count), headings.size()));
            }
        }
    }

    /** Finds the Steps list (the list whose items have step tooltips), prints a tooltip, clicks the step. */
    private static void hoverAndClickFirstStep(Container userPage) {
        for (JList<?> list : find(userPage, JList.class)) {
            for (int i = 0; i < list.getModel().getSize(); i++) {
                Rectangle cell = list.getCellBounds(i, i);
                int x = cell.x + 20;
                int y = cell.y + cell.height / 2;
                long now = System.currentTimeMillis();
                String tip = list.getToolTipText(new MouseEvent(list, MouseEvent.MOUSE_MOVED, now, 0, x, y, 0, false));
                if (tip != null && tip.contains("Click to open")) {
                    System.out.println("Tooltip: " + tip.replaceAll("<[^>]+>", " ").replace("&nbsp;", " ").replaceAll("\\s+", " ").strip());
                    list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_CLICKED, now, 0, x, y, 1, false));
                    return;
                }
            }
        }
        System.out.println("No step with a tooltip found");
    }

    private static void save(Window window, File file) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BufferedImage image = new BufferedImage(window.getWidth(), window.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            ((RootPaneContainer) window).getRootPane().paint(g);
            g.dispose();
            try {
                ImageIO.write(image, "png", file);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        System.out.println("Saved " + file.getAbsolutePath());
    }

    /** The ids of the last few "Tool call" / "Tool result" headers in the timeline's HTML. */
    private static List<String> lastToolEvents(String html, int count) {
        List<String> ids = new ArrayList<>();
        Matcher link = Pattern.compile("event:(\\d+)").matcher(html);
        while (link.find()) {
            String after = html.substring(link.end(), Math.min(html.length(), link.end() + 300));
            if (after.contains("Tool call") || after.contains("Tool result")) {
                ids.add(link.group(1));
            }
        }
        return ids.subList(Math.max(0, ids.size() - count), ids.size());
    }

    private static <T extends Component> List<T> find(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof Container container) {
                found.addAll(find(container, type));
            }
        }
        return found;
    }
}
