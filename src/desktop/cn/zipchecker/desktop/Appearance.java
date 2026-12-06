package cn.zipchecker.desktop;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

final class Appearance {
    static final Color BACKGROUND = new Color(0xF2F5FA);
    static final Color WHITE = Color.WHITE;
    static final Color TEXT = new Color(0x192740);
    static final Color MUTED = new Color(0x4E5E75);
    static final Color LINE = new Color(0xD8E0ED);
    static final Color ACCENT = new Color(0x234FB3);
    static final Color ACCENT_HOVER = new Color(0x163F9E);
    static final Color SOFT_BLUE = new Color(0xECF3FF);
    static final Color GREEN = new Color(0x136441);
    static final Color SOFT_GREEN = new Color(0xEAF7ED);
    static final Color RED = new Color(0x9A2B37);
    static final Color SOFT_RED = new Color(0xFDEEEF);
    static final Color AMBER = new Color(0x805000);
    static final Color SOFT_AMBER = new Color(0xFFF5DF);

    private Appearance() {
    }

    static Font font(int size, boolean bold) {
        return new Font("Microsoft YaHei UI", bold ? Font.BOLD : Font.PLAIN, size);
    }

    static JLabel label(String text, int size, boolean bold, Color color) {
        JLabel label = new JLabel(text);
        label.putClientProperty("html.disable", true);
        label.setFont(font(size, bold));
        label.setForeground(color);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    static JTextArea text(String text, int size, Color color) {
        JTextArea area = new JTextArea(text);
        area.setColumns(38);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setEditable(false);
        area.setFont(font(size, false));
        area.setForeground(color);
        area.setCaretPosition(0);
        area.setAlignmentX(Component.LEFT_ALIGNMENT);
        return area;
    }

    static JPanel column() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        return panel;
    }

    static JPanel transparent() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        return panel;
    }

    static JPanel inset(int top, int left, int bottom, int right) {
        JPanel panel = transparent();
        panel.setBorder(BorderFactory.createEmptyBorder(top, left, bottom, right));
        return panel;
    }

    static JPanel surface(Color fill, Color border, boolean dashed) {
        return new JPanel() {
            {
                setOpaque(false);
            }

            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                Graphics2D layer = (Graphics2D) graphics.create();
                layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                layer.setColor(fill);
                layer.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 16, 16);
                layer.setColor(border);
                if (dashed) {
                    layer.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND, 8, new float[]{5, 5}, 0));
                }
                layer.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 16, 16);
                layer.dispose();
            }
        };
    }

    static JButton button(String title, boolean primary, Runnable action) {
        JButton button = new JButton(title) {
            @Override
            protected void paintComponent(Graphics graphics) {
                Graphics2D layer = (Graphics2D) graphics.create();
                layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                Color fill = getModel().isRollover() ? SOFT_BLUE : WHITE;
                if (primary) {
                    fill = getModel().isRollover() ? ACCENT_HOVER : ACCENT;
                }
                if (!isEnabled()) {
                    fill = BACKGROUND;
                }
                layer.setColor(fill);
                layer.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 10, 10);
                layer.setColor(isFocusOwner() ? ACCENT : LINE);
                layer.setStroke(new BasicStroke(isFocusOwner() ? 2f : 1f));
                layer.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 10, 10);
                layer.dispose();
                super.paintComponent(graphics);
            }
        };
        button.setFont(font(13, true));
        button.setForeground(primary ? WHITE : ACCENT);
        button.setContentAreaFilled(false);
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setOpaque(false);
        button.setRolloverEnabled(true);
        button.setBorder(BorderFactory.createEmptyBorder(9, 15, 9, 15));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.addActionListener(event -> action.run());
        return button;
    }
}
