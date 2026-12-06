package cn.zipchecker.desktop;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.plaf.basic.BasicScrollBarUI;

final class WorkbenchStyle {
    static final Color CANVAS = new Color(0xEEF4F3);
    static final Color SURFACE = new Color(0xFFFFFF);
    static final Color INK = new Color(0x152C32);
    static final Color MUTED = new Color(0x50686C);
    static final Color SUBTLE = new Color(0xF5F8F7);
    static final Color BORDER = new Color(0xD7E4E1);
    static final Color ACCENT = new Color(0x087C68);
    static final Color ACCENT_DARK = new Color(0x056252);
    static final Color ACCENT_SOFT = new Color(0xE3F3ED);
    static final Color NIGHT = new Color(0x102D35);
    static final Color NIGHT_EDGE = new Color(0x3D6366);
    static final Color ON_NIGHT = new Color(0xF2FCF8);
    static final Color ON_NIGHT_MUTED = new Color(0xADD0CB);
    static final Color SUCCESS = new Color(0x217451);
    static final Color SUCCESS_SOFT = new Color(0xE1F3EB);
    static final Color WARNING = new Color(0x80571C);
    static final Color WARNING_SOFT = new Color(0xFFF0D9);
    static final Color DANGER = new Color(0xA13936);
    static final Color DANGER_SOFT = new Color(0xFCEAE7);
    private static final Color NIGHT_ACTIVE = new Color(0x24474B);
    private static final Color DISABLED = new Color(0xE6EDEB);

    enum ButtonKind { PRIMARY, SECONDARY, QUIET, ON_DARK }

    enum Symbol {
        ARCHIVE, SCAN, FILE, FOLDER, LIST, TEXT, CHECK, ALERT, INFO, CHEVRON, COPY,
        MINIMIZE, CLOSE, UPLOAD, ARROW_UP_RIGHT, PLUS, ARROW_RIGHT
    }

    private WorkbenchStyle() { }

    static Font font(int size, boolean bold) {
        return Appearance.font(size, bold);
    }

    static JLabel label(String value, int size, boolean bold, Color ink) {
        return Appearance.label(value, size, bold, ink);
    }

    static JTextArea text(String value, int size, Color ink) {
        return Appearance.text(value, size, ink);
    }

    static JPanel panel(Color fill, Color stroke, int radius) {
        return surface(fill, fill, stroke, radius, false);
    }

    static JPanel dashedPanel(Color fill, Color stroke, int radius) {
        return surface(fill, fill, stroke, radius, true);
    }

    static JPanel gradientPanel(Color start, Color end, Color stroke, int radius) {
        return surface(start, end, stroke, radius, false);
    }

    private static JPanel surface(Color start, Color end, Color stroke, int radius, boolean dashed) {
        JPanel panel = new JPanel() {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                Graphics2D layer = antialiased(graphics);
                Paint fill = start.equals(end) ? start
                        : new GradientPaint(0, 0, start, getWidth(), getHeight(), end);
                rounded(layer, getWidth(), getHeight(), radius, fill, stroke, dashed, 1f);
                layer.dispose();
            }
        };
        panel.setOpaque(false);
        return panel;
    }

    static JButton button(String title, ButtonKind kind, Runnable action) {
        JButton button = new JButton(title) {
            @Override
            protected void paintComponent(Graphics graphics) {
                Graphics2D layer = antialiased(graphics);
                boolean active = getModel().isPressed() || getModel().isRollover();
                Color fill = switch (kind) {
                    case PRIMARY -> isEnabled() ? active ? ACCENT_DARK : ACCENT : DISABLED;
                    case SECONDARY -> active && isEnabled() ? ACCENT_SOFT : SURFACE;
                    case QUIET -> active && isEnabled() ? ACCENT_SOFT : null;
                    case ON_DARK -> active && isEnabled() ? NIGHT_ACTIVE : null;
                };
                Color border = switch (kind) {
                    case PRIMARY, QUIET -> null;
                    case SECONDARY -> isEnabled() ? BORDER : DISABLED;
                    case ON_DARK -> NIGHT_EDGE;
                };
                if (isFocusOwner()) {
                    border = kind == ButtonKind.ON_DARK ? ON_NIGHT_MUTED : ACCENT;
                }
                rounded(layer, getWidth(), getHeight(), 9, fill, border, false, isFocusOwner() ? 1.8f : 1f);
                layer.dispose();
                super.paintComponent(graphics);
            }
        };
        button.setFont(font(13, true));
        button.setForeground(switch (kind) {
            case PRIMARY -> SURFACE;
            case SECONDARY, QUIET -> ACCENT_DARK;
            case ON_DARK -> ON_NIGHT;
        });
        button.setContentAreaFilled(false);
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setOpaque(false);
        button.setRolloverEnabled(true);
        button.setIconTextGap(7);
        button.setBorder(BorderFactory.createEmptyBorder(9, 13, 9, 13));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.addActionListener(event -> action.run());
        return button;
    }

    static JLabel glyph(Symbol symbol, int iconSize, int boxSize, Color ink, Color fill) {
        JLabel label = new ColorLabel(fill, Math.max(6, boxSize / 4));
        label.setIcon(icon(symbol, iconSize, ink));
        label.setHorizontalAlignment(JLabel.CENTER);
        int inset = Math.max(0, (boxSize - iconSize) / 2);
        label.setBorder(BorderFactory.createEmptyBorder(inset, inset, inset, inset));
        return label;
    }

    static JLabel pill(String title, Color ink, Color fill) {
        JLabel label = new ColorLabel(fill, 13);
        label.putClientProperty("html.disable", true);
        label.setText(title);
        label.setFont(font(11, true));
        label.setForeground(ink);
        label.setHorizontalAlignment(JLabel.CENTER);
        label.setBorder(BorderFactory.createEmptyBorder(4, 9, 4, 9));
        return label;
    }

    static void styleScrollbars(JScrollPane scroll) {
        styleScrollbar(scroll.getVerticalScrollBar());
        styleScrollbar(scroll.getHorizontalScrollBar());
    }

    private static void styleScrollbar(JScrollBar bar) {
        bar.setUI(new BasicScrollBarUI() {
            @Override
            protected JButton createDecreaseButton(int orientation) {
                return hiddenArrow();
            }

            @Override
            protected JButton createIncreaseButton(int orientation) {
                return hiddenArrow();
            }

            @Override
            protected void paintTrack(Graphics graphics, JComponent component, Rectangle bounds) { }

            @Override
            protected void paintThumb(Graphics graphics, JComponent component, Rectangle bounds) {
                if (bounds.isEmpty() || !component.isEnabled()) {
                    return;
                }
                Graphics2D layer = antialiased(graphics);
                layer.translate(bounds.x, bounds.y);
                layer.setColor(isDragging || isThumbRollover() ? new Color(0x779C93) : new Color(0xB2C8C2));
                layer.fillRoundRect(2, 2, Math.max(1, bounds.width - 4), Math.max(1, bounds.height - 4), 8, 8);
                layer.dispose();
            }
        });
        bar.setOpaque(false);
        bar.setPreferredSize(new Dimension(11, 11));
    }

    private static JButton hiddenArrow() {
        JButton button = new JButton();
        Dimension zero = new Dimension(0, 0);
        button.setPreferredSize(zero);
        button.setMinimumSize(zero);
        button.setMaximumSize(zero);
        button.setFocusable(false);
        return button;
    }

    static Icon icon(Symbol symbol, int size, Color ink) {
        return new Icon() {
            @Override
            public int getIconWidth() { return size; }

            @Override
            public int getIconHeight() { return size; }

            @Override
            public void paintIcon(Component component, Graphics graphics, int x, int y) {
                Graphics2D layer = antialiased(graphics);
                layer.translate(x, y);
                layer.scale(size / 24.0, size / 24.0);
                layer.setPaint(ink);
                layer.setStroke(new BasicStroke(1.65f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                drawSymbol(layer, symbol);
                layer.dispose();
            }
        };
    }

    private static void drawSymbol(Graphics2D layer, Symbol symbol) {
        switch (symbol) {
            case ARCHIVE -> {
                layer.drawRoundRect(3, 4, 18, 5, 2, 2);
                line(layer, 5, 9, 5, 20, 19, 20, 19, 9);
                line(layer, 10, 13, 14, 13);
            }
            case SCAN -> {
                line(layer, 4, 8, 4, 4, 8, 4);
                line(layer, 16, 4, 20, 4, 20, 8);
                line(layer, 20, 16, 20, 20, 16, 20);
                line(layer, 8, 20, 4, 20, 4, 16);
                line(layer, 8, 12, 11, 15, 16, 10);
            }
            case FILE -> {
                line(layer, 6, 3, 14, 3, 19, 8, 19, 21, 6, 21, 6, 3);
                line(layer, 14, 3, 14, 8, 19, 8);
            }
            case FOLDER -> line(layer, 3, 6, 9, 6, 11, 8, 21, 8, 21, 19, 3, 19, 3, 6);
            case LIST -> {
                for (int y = 6; y <= 18; y += 6) {
                    layer.fillOval(4, y - 1, 2, 2);
                    line(layer, 9, y, 20, y);
                }
            }
            case TEXT -> {
                line(layer, 4, 6, 20, 6);
                line(layer, 4, 12, 20, 12);
                line(layer, 4, 18, 14, 18);
            }
            case CHECK -> line(layer, 5, 12, 10, 17, 19, 8);
            case ALERT -> {
                line(layer, 12, 4, 21, 20, 3, 20, 12, 4);
                line(layer, 12, 10, 12, 14);
                layer.fillOval(11, 16, 2, 2);
            }
            case INFO -> {
                layer.drawOval(4, 4, 16, 16);
                layer.fillOval(11, 7, 2, 2);
                line(layer, 12, 11, 12, 16);
            }
            case CHEVRON -> line(layer, 9, 6, 15, 12, 9, 18);
            case COPY -> {
                layer.drawRoundRect(9, 8, 11, 13, 3, 3);
                line(layer, 5, 16, 5, 4, 16, 4);
            }
            case MINIMIZE -> line(layer, 5, 12, 19, 12);
            case CLOSE -> {
                line(layer, 7, 7, 17, 17);
                line(layer, 17, 7, 7, 17);
            }
            case UPLOAD -> {
                line(layer, 12, 16, 12, 4, 7, 9);
                line(layer, 12, 4, 17, 9);
                line(layer, 4, 15, 4, 20, 20, 20, 20, 15);
            }
            case ARROW_UP_RIGHT -> {
                line(layer, 6, 18, 18, 6);
                line(layer, 10, 6, 18, 6, 18, 14);
            }
            case PLUS -> {
                line(layer, 12, 5, 12, 19);
                line(layer, 5, 12, 19, 12);
            }
            case ARROW_RIGHT -> {
                line(layer, 4, 12, 20, 12);
                line(layer, 14, 6, 20, 12, 14, 18);
            }
        }
    }

    private static void line(Graphics2D layer, int... points) {
        Path2D path = new Path2D.Float();
        path.moveTo(points[0], points[1]);
        for (int index = 2; index < points.length; index += 2) {
            path.lineTo(points[index], points[index + 1]);
        }
        layer.draw(path);
    }

    private static Graphics2D antialiased(Graphics graphics) {
        Graphics2D layer = (Graphics2D) graphics.create();
        layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        layer.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return layer;
    }

    private static void rounded(Graphics2D layer, int width, int height, int radius, Paint fill,
                                Color stroke, boolean dashed, float weight) {
        float inset = stroke == null ? 0 : Math.max(.5f, weight / 2);
        RoundRectangle2D shape = new RoundRectangle2D.Float(inset, inset, width - 2 * inset,
                height - 2 * inset, 2 * radius, 2 * radius);
        if (fill != null) {
            layer.setPaint(fill);
            layer.fill(shape);
        }
        if (stroke != null) {
            layer.setPaint(stroke);
            layer.setStroke(dashed
                    ? new BasicStroke(weight, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 6, new float[]{4, 4}, 0)
                    : new BasicStroke(weight));
            layer.draw(shape);
        }
    }

    private static final class ColorLabel extends JLabel {
        private static final long serialVersionUID = 1L;
        private final Color fill;
        private final int radius;

        private ColorLabel(Color fill, int radius) {
            this.fill = fill;
            this.radius = radius;
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D layer = antialiased(graphics);
            rounded(layer, getWidth(), getHeight(), radius, fill, null, false, 1f);
            layer.dispose();
            super.paintComponent(graphics);
        }
    }
}
