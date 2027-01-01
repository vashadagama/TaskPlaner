package app.ui;

import app.model.TaskStatus;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import javax.swing.plaf.ColorUIResource;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Тема оформления. Все цвета берутся из редактируемого файла
 * {@code desktop/src/main/resources/theme/palette.conf}; здесь только загрузка,
 * типографика и отрисовка стандартных Swing-компонентов.
 */
public final class OmarchyTheme {

    private static final String PALETTE_RESOURCE = "/theme/palette.conf";
    private static final Map<String, String> PALETTE = loadPalette();

    public static final Color BG = color("bg", 0x111315);
    public static final Color BG_DEEP = color("bg.deep", 0x0B0D0F);
    public static final Color SURFACE = color("surface", 0x16191D);
    public static final Color SURFACE_2 = color("surface.2", 0x1B1F24);
    public static final Color SURFACE_3 = color("surface.3", 0x252A31);
    public static final Color BORDER = color("border", 0x2E343C);
    public static final Color BORDER_SOFT = color("border.soft", 0x23282F);
    public static final Color TEXT = color("text", 0xE7E9EC);
    public static final Color TEXT_DIM = color("text.dim", 0x9AA3AE);
    public static final Color TEXT_FAINT = color("text.faint", 0x6C7581);
    public static final Color ACCENT = color("accent", 0x6D93D6);
    public static final Color ACCENT_SOFT = color("accent.soft", 0x202B3E);
    public static final Color GREEN = color("green", 0x61A97D);
    public static final Color GREEN_SOFT = color("green.soft", 0x1A2A21);
    public static final Color BLUE = color("blue", 0x6D93D6);
    public static final Color CYAN = color("cyan", 0x62A7C2);
    public static final Color RED = color("red", 0xD46A6A);
    public static final Color RED_SOFT = color("red.soft", 0x332020);
    public static final Color ORANGE = color("orange", 0xD49A63);
    public static final Color PURPLE = color("purple", 0x9D8DCE);

    public static final Color GRID = color("grid", 0x1A1E23);
    public static final Color START_GLOW = color("start.glow", 0x6D93D6);
    public static final Color START_FILL = color("start.fill", 0x181C22);
    public static final Color COMPLETION_ARROW = color("completion.arrow", 0x7FA4E0);
    public static final Color THIN_ARROW = color("arrow.thin", 0x5C6673);
    public static final Color FIELD_SELECTION = color("field.selection", 0x2B3A53);

    public record PaletteColor(String name, String hex) {
    }

    /** Палитра тегов из того же файла palette.conf (секция tag.*). */
    public static final List<PaletteColor> TAG_PALETTE = loadTagPalette();

    private static final String SANS_FAMILY = pickFamily("Inter", "Segoe UI", "Dialog");
    private static final String MONO_FAMILY = pickFamily("JetBrains Mono", "Cascadia Mono", "Consolas", "Monospaced");

    private OmarchyTheme() {
    }

    public enum ButtonKind {
        PRIMARY,
        SECONDARY,
        DANGER
    }

    private static Map<String, String> loadPalette() {
        Map<String, String> values = new LinkedHashMap<>();
        try (InputStream stream = OmarchyTheme.class.getResourceAsStream(PALETTE_RESOURCE)) {
            if (stream == null) {
                return values;
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) {
                        continue;
                    }
                    int eq = trimmed.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String key = trimmed.substring(0, eq).trim();
                    String value = trimmed.substring(eq + 1).trim();
                    values.put(key, value);
                }
            }
        } catch (Exception ignored) {
            // При отсутствии/ошибке файла используются встроенные fallback-значения.
        }
        return values;
    }

    private static Color color(String key, int fallbackRgb) {
        String raw = PALETTE.get(key);
        if (raw == null) {
            return new Color(fallbackRgb);
        }
        return parseHex(raw, new Color(fallbackRgb));
    }

    private static List<PaletteColor> loadTagPalette() {
        List<PaletteColor> result = new ArrayList<>();
        for (String key : PALETTE.keySet()) {
            if (key.startsWith("tag.") && key.endsWith(".name")) {
                String id = key.substring(4, key.length() - ".name".length());
                String name = PALETTE.get(key);
                String hex = PALETTE.get("tag." + id + ".color");
                if (name != null && hex != null && hex.matches("^#[0-9A-Fa-f]{6}$")) {
                    result.add(new PaletteColor(name, hex));
                }
            }
        }
        if (result.isEmpty()) {
            result.add(new PaletteColor("Янтарь", "#E7B96A"));
            result.add(new PaletteColor("Синий", "#7AA2F7"));
            result.add(new PaletteColor("Голубой", "#7DCFFF"));
            result.add(new PaletteColor("Бирюза", "#73DACA"));
            result.add(new PaletteColor("Зелёный", "#9ECE6A"));
            result.add(new PaletteColor("Лайм", "#B9F27C"));
            result.add(new PaletteColor("Жёлтый", "#E0AF68"));
            result.add(new PaletteColor("Оранжевый", "#FF9E64"));
            result.add(new PaletteColor("Коралл", "#F28779"));
            result.add(new PaletteColor("Красный", "#F7768E"));
            result.add(new PaletteColor("Розовый", "#F5A9C8"));
            result.add(new PaletteColor("Маджента", "#C678DD"));
            result.add(new PaletteColor("Сиреневый", "#BB9AF7"));
            result.add(new PaletteColor("Лаванда", "#A9B1D6"));
            result.add(new PaletteColor("Мята", "#7FDBCA"));
            result.add(new PaletteColor("Песок", "#D5C4A1"));
            result.add(new PaletteColor("Серый", "#98A3B2"));
            result.add(new PaletteColor("Белый", "#E8E3D5"));
        }
        return List.copyOf(result);
    }

    public static void install() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) {
            // Используем доступный L&F по умолчанию.
        }
        UIManager.put("Panel.background", new ColorUIResource(BG));
        UIManager.put("OptionPane.background", new ColorUIResource(SURFACE));
        UIManager.put("OptionPane.messageForeground", new ColorUIResource(TEXT));
        UIManager.put("Label.foreground", new ColorUIResource(TEXT));
        UIManager.put("Button.background", new ColorUIResource(SURFACE_2));
        UIManager.put("Button.foreground", new ColorUIResource(TEXT));
        UIManager.put("TextField.background", new ColorUIResource(SURFACE_2));
        UIManager.put("TextField.foreground", new ColorUIResource(TEXT));
        UIManager.put("TextField.caretForeground", new ColorUIResource(ACCENT));
        UIManager.put("TextArea.background", new ColorUIResource(SURFACE_2));
        UIManager.put("TextArea.foreground", new ColorUIResource(TEXT));
        UIManager.put("TextArea.caretForeground", new ColorUIResource(ACCENT));
        UIManager.put("ComboBox.background", new ColorUIResource(SURFACE_2));
        UIManager.put("ComboBox.foreground", new ColorUIResource(TEXT));
        UIManager.put("ComboBox.selectionBackground", new ColorUIResource(SURFACE_3));
        UIManager.put("ComboBox.selectionForeground", new ColorUIResource(TEXT));
        UIManager.put("Spinner.background", new ColorUIResource(SURFACE_2));
        UIManager.put("Spinner.foreground", new ColorUIResource(TEXT));
        UIManager.put("List.background", new ColorUIResource(SURFACE));
        UIManager.put("List.foreground", new ColorUIResource(TEXT));
        UIManager.put("ScrollPane.background", new ColorUIResource(BG));
        UIManager.put("Viewport.background", new ColorUIResource(BG));
        UIManager.put("ScrollBar.background", new ColorUIResource(BG));
        UIManager.put("ScrollBar.thumb", new ColorUIResource(SURFACE_3));
        UIManager.put("ScrollBar.track", new ColorUIResource(BG));
        UIManager.put("ToolTip.background", new ColorUIResource(SURFACE_2));
        UIManager.put("ToolTip.foreground", new ColorUIResource(TEXT));
        UIManager.put("ToolTip.font", sans(Font.PLAIN, 12));
        UIManager.put("Separator.foreground", new ColorUIResource(BORDER));
    }

    public static Font sans(int style, int size) {
        return new Font(SANS_FAMILY, style, size);
    }

    public static Font mono(int style, int size) {
        return new Font(MONO_FAMILY, style, size);
    }

    public static JButton button(String text, ButtonKind kind) {
        return new OmButton(text, kind, false);
    }

    public static JButton compactButton(String text, ButtonKind kind) {
        return new OmButton(text, kind, true);
    }

    public static JTextField textField(int columns) {
        JTextField field = new JTextField(columns);
        styleTextField(field);
        return field;
    }

    public static void styleTextField(JTextField field) {
        field.setBackground(SURFACE_2);
        field.setForeground(TEXT);
        field.setCaretColor(ACCENT);
        field.setSelectionColor(FIELD_SELECTION);
        field.setSelectedTextColor(TEXT);
        field.setFont(sans(Font.PLAIN, 13));
        field.setBorder(fieldBorder());
    }

    public static void styleTextArea(JTextArea area) {
        area.setBackground(SURFACE_2);
        area.setForeground(TEXT);
        area.setCaretColor(ACCENT);
        area.setSelectionColor(FIELD_SELECTION);
        area.setSelectedTextColor(TEXT);
        area.setFont(sans(Font.PLAIN, 13));
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(new EmptyBorder(8, 10, 8, 10));
    }

    public static <T> void styleCombo(JComboBox<T> combo) {
        combo.setBackground(SURFACE_2);
        combo.setForeground(TEXT);
        combo.setFont(sans(Font.PLAIN, 12));
        combo.setBorder(new LineBorder(BORDER, 1, true));
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                label.setBackground(isSelected ? SURFACE_3 : SURFACE_2);
                label.setForeground(TEXT);
                label.setFont(sans(Font.PLAIN, 12));
                label.setBorder(new EmptyBorder(6, 9, 6, 9));
                return label;
            }
        });
    }

    public static void styleSpinner(JSpinner spinner) {
        spinner.setBackground(SURFACE_2);
        spinner.setForeground(TEXT);
        spinner.setBorder(new LineBorder(BORDER, 1, true));
        if (spinner.getEditor() instanceof JSpinner.DefaultEditor editor) {
            styleTextField(editor.getTextField());
            editor.getTextField().setBorder(new EmptyBorder(6, 8, 6, 8));
            editor.getTextField().setFont(sans(Font.PLAIN, 13));
        }
    }

    public static void styleScrollPane(JScrollPane scrollPane) {
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.getViewport().setBackground(SURFACE);
        scrollPane.setBackground(SURFACE);
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);
        scrollPane.getHorizontalScrollBar().setUnitIncrement(16);
        scrollPane.getVerticalScrollBar().setPreferredSize(new Dimension(10, 0));
        scrollPane.getHorizontalScrollBar().setPreferredSize(new Dimension(0, 10));
        scrollPane.getVerticalScrollBar().setBackground(BG);
        scrollPane.getHorizontalScrollBar().setBackground(BG);
    }

    public static Border fieldBorder() {
        return new CompoundBorder(new LineBorder(BORDER, 1, true), new EmptyBorder(7, 9, 7, 9));
    }

    public static Color parseHex(String value, Color fallback) {
        if (value == null) {
            return fallback;
        }
        String text = value.trim();
        if (!text.matches("^#[0-9A-Fa-f]{6}$")) {
            return fallback;
        }
        try {
            return new Color(Integer.parseInt(text.substring(1), 16));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static Color alpha(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(),
                Math.max(0, Math.min(255, alpha)));
    }

    public static Color mix(Color a, Color b, float ratio) {
        float clamped = Math.max(0f, Math.min(1f, ratio));
        int red = Math.round(a.getRed() * (1f - clamped) + b.getRed() * clamped);
        int green = Math.round(a.getGreen() * (1f - clamped) + b.getGreen() * clamped);
        int blue = Math.round(a.getBlue() * (1f - clamped) + b.getBlue() * clamped);
        return new Color(red, green, blue);
    }

    public static Color statusColor(TaskStatus status) {
        return switch (status) {
            case TODO -> TEXT_DIM;
            case IN_PROGRESS -> CYAN;
            case DONE -> GREEN;
            case CANCELLED -> TEXT_FAINT;
        };
    }

    public static String statusLabel(TaskStatus status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case TODO -> "ОЖИДАЕТ";
            case IN_PROGRESS -> "В РАБОТЕ";
            case DONE -> "ГОТОВО";
            case CANCELLED -> "ОТМЕНЕНО";
        };
    }

    public static String toHex(Color color) {
        return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }

    public static String ellipsize(String text, FontMetrics metrics, int maxWidth) {
        if (text == null) {
            return "";
        }
        if (metrics.stringWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int ellipsisWidth = metrics.stringWidth(ellipsis);
        int end = text.length();
        while (end > 0 && metrics.stringWidth(text.substring(0, end)) + ellipsisWidth > maxWidth) {
            end--;
        }
        return text.substring(0, Math.max(0, end)) + ellipsis;
    }

    private static String pickFamily(String... candidates) {
        Set<String> available = new HashSet<>(Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()
        ));
        for (String candidate : candidates) {
            if (available.contains(candidate)) {
                return candidate;
            }
        }
        return candidates[candidates.length - 1];
    }

    private static final class OmButton extends JButton {

        private final ButtonKind kind;
        private final boolean compact;
        private boolean hover;

        private OmButton(String text, ButtonKind kind, boolean compact) {
            super(text);
            this.kind = kind;
            this.compact = compact;
            setFont(sans(Font.BOLD, compact ? 11 : 12));
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(compact ? 4 : 8, compact ? 10 : 14, compact ? 4 : 8, compact ? 10 : 14));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            return new Dimension(size.width, Math.max(size.height, compact ? 28 : 36));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int width = getWidth();
            int height = getHeight();
            Color fill = switch (kind) {
                case PRIMARY -> ACCENT;
                case SECONDARY -> SURFACE_2;
                case DANGER -> SURFACE_2;
            };
            if (!isEnabled()) {
                fill = mix(fill, BG, 0.55f);
            } else if (getModel().isPressed()) {
                fill = switch (kind) {
                    case PRIMARY -> mix(ACCENT, BG, 0.2f);
                    case SECONDARY -> SURFACE;
                    case DANGER -> mix(RED_SOFT, BG, 0.25f);
                };
            } else if (hover || getModel().isRollover()) {
                fill = switch (kind) {
                    case PRIMARY -> mix(ACCENT, TEXT, 0.16f);
                    case SECONDARY -> SURFACE_3;
                    case DANGER -> mix(RED_SOFT, RED, 0.18f);
                };
            }
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, width - 1, height - 1, 10, 10);
            if (kind != ButtonKind.PRIMARY) {
                g2.setColor(kind == ButtonKind.DANGER ? RED : BORDER);
                g2.drawRoundRect(0, 0, width - 1, height - 1, 10, 10);
            }
            String text = getText();
            FontMetrics metrics = g2.getFontMetrics(getFont());
            int textX = Math.max(4, (width - metrics.stringWidth(text)) / 2);
            int textY = (height - metrics.getHeight()) / 2 + metrics.getAscent();
            g2.setFont(getFont());
            if (!isEnabled()) {
                g2.setColor(TEXT_FAINT);
            } else if (kind == ButtonKind.PRIMARY) {
                g2.setColor(BG_DEEP);
            } else if (kind == ButtonKind.DANGER) {
                g2.setColor(RED);
            } else {
                g2.setColor(TEXT);
            }
            g2.drawString(text, textX, textY);
            g2.dispose();
        }
    }
}
