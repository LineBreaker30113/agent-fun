package com.agentfun.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.intellijthemes.FlatDraculaIJTheme;

import javax.swing.JEditorPane;
import javax.swing.text.DefaultCaret;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import java.awt.Color;

/** The look: FlatLaf's Dracula theme, and the Dracula colors (draculatheme.com) used in the views. */
final class Theme {

    static final Color BACKGROUND = new Color(0x282A36);
    static final Color DARKER = new Color(0x21222C);
    static final Color SELECTION = new Color(0x44475A);
    static final Color FOREGROUND = new Color(0xF8F8F2);
    static final Color COMMENT = new Color(0x6272A4);
    static final Color CYAN = new Color(0x8BE9FD);
    static final Color GREEN = new Color(0x50FA7B);
    static final Color ORANGE = new Color(0xFFB86C);
    static final Color PINK = new Color(0xFF79C6);
    static final Color PURPLE = new Color(0xBD93F9);
    static final Color RED = new Color(0xFF5555);
    static final Color YELLOW = new Color(0xF1FA8C);

    /** Steps column backgrounds: a step in progress, and a finished one. */
    static final Color GOLD = new Color(0xFFC933);
    static final Color NEON_GREEN = new Color(0x50FA7B);

    private Theme() {
    }

    /** Call before building any component. Falls back to FlatLaf Dark if Dracula can't load. */
    static void install() {
        if (!FlatDraculaIJTheme.setup()) {
            FlatDarkLaf.setup();
        }
    }

    static String hex(Color color) {
        return String.format("#%06x", color.getRGB() & 0xFFFFFF);
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * A read-only HTML view with its own style rules (added to its document, so views don't
     * share them). It never scrolls by itself; the owner decides where to scroll.
     */
    static JEditorPane htmlView(String css) {
        JEditorPane view = new JEditorPane();
        view.setEditorKit(new HTMLEditorKit());
        view.setEditable(false);
        view.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        view.setBackground(BACKGROUND);
        view.setForeground(FOREGROUND);
        ((DefaultCaret) view.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        ((HTMLDocument) view.getDocument()).getStyleSheet().addRule(
                "body { font-family: SansSerif; color: " + hex(FOREGROUND) + "; background-color: " + hex(BACKGROUND) + "; }\n"
                        + "a { text-decoration: none; }\n"
                        + "code { font-family: Monospaced; background-color: " + hex(DARKER) + "; }\n"
                        + css);
        return view;
    }

    /** Escapes text and shows **bold** and `code` the way chat answers use them. */
    static String chatText(String text) {
        return escape(text)
                .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                .replaceAll("`([^`]+)`", "<code>$1</code>")
                .replace("\n", "<br>");
    }
}
