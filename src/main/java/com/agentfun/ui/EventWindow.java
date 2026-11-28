package com.agentfun.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

/** A window of its own for one event (a step clicked on the User page): its full content. */
final class EventWindow {

    private static int opened;  // each new window opens a little lower and to the right

    private EventWindow() {
    }

    /** Opens the window. You can keep several open and keep using the main window. */
    static void open(JFrame owner, EventLog.Row row) {
        JDialog window = new JDialog(owner, title(row), false);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        JLabel heading = new JLabel("<html><font color='" + Theme.hex(row.kind().color()) + "'><b>"
                + Theme.escape(row.kind().label()) + "</b></font>&nbsp;&nbsp;"
                + Theme.escape(row.stepLabel()) + "</html>");
        heading.setFont(heading.getFont().deriveFont(heading.getFont().getSize2D() + 3f));
        JLabel meta = new JLabel(row.role().displayName() + (row.step() > 0 ? "  ·  step " + row.step() : "")
                + "  ·  " + row.time().format(EventLog.TIME) + "  ·  AgentListener." + row.kind().hook() + "(...)");
        meta.setForeground(Theme.COMMENT);
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(heading, BorderLayout.NORTH);
        top.add(meta, BorderLayout.SOUTH);

        JTextArea content = new JTextArea(row.content());
        content.setEditable(false);
        content.setLineWrap(true);
        content.setWrapStyleWord(false);
        content.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        content.setMargin(new java.awt.Insets(8, 10, 8, 10));
        content.setCaretPosition(0);
        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.SELECTION));

        JButton copy = new JButton("Copy");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(row.content()), null));
        JButton close = new JButton("Close");
        close.addActionListener(e -> window.dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(copy);
        buttons.add(close);

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(new EmptyBorder(12, 12, 12, 12));
        root.add(top, BorderLayout.NORTH);
        root.add(scroll, BorderLayout.CENTER);
        root.add(buttons, BorderLayout.SOUTH);
        window.setContentPane(root);
        window.setSize(760, 520);
        window.setLocationRelativeTo(owner);
        int offset = 24 * (opened++ % 6);
        window.setLocation(window.getX() + offset, window.getY() + offset);
        window.setVisible(true);
    }

    private static String title(EventLog.Row row) {
        return row.kind().label() + " · " + row.stepLabel() + " (" + row.time().format(EventLog.TIME) + ")";
    }
}
