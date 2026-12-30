package app.ui;

import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Supplier;

/**
 * Поле цвета с подсказкой формата #RRGGBB и кнопкой-образцом, открывающей палитру.
 * Ручной ввод hex сохранён для совместимости с существующими данными.
 */
public final class ColorPalettePicker extends JPanel {

    private static final int PALETTE_COLUMNS = 6;
    private static final int SWATCH_SIZE = 28;

    private final JTextField colorField;
    private final JButton swatchButton;
    private final JPopupMenu palettePopup;

    public ColorPalettePicker() {
        super(new BorderLayout(6, 0));
        setOpaque(false);
        setAlignmentX(Component.LEFT_ALIGNMENT);
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        setPreferredSize(new Dimension(260, 36));

        colorField = OmarchyTheme.textField(9);
        colorField.setFont(OmarchyTheme.mono(Font.PLAIN, 12));
        colorField.setToolTipText("Цвет в формате #RRGGBB или выберите оттенок из палитры");

        palettePopup = buildPalettePopup();

        swatchButton = new SwatchButton();
        swatchButton.setToolTipText("Открыть палитру цветов");
        swatchButton.addActionListener(e -> palettePopup.show(swatchButton, 0, swatchButton.getHeight() + 4));

        add(colorField, BorderLayout.CENTER);
        add(swatchButton, BorderLayout.EAST);

        colorField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refreshSwatch();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refreshSwatch();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refreshSwatch();
            }
        });

        refreshSwatch();
    }

    public String getColorHex() {
        return colorField.getText().trim();
    }

    public void setColorHex(String colorHex) {
        colorField.setText(colorHex == null ? "" : colorHex);
        colorField.setCaretPosition(0);
    }

    public JTextField getColorField() {
        return colorField;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        colorField.setEnabled(enabled);
        swatchButton.setEnabled(enabled);
    }

    private void refreshSwatch() {
        swatchButton.repaint();
        String hex = colorField.getText().trim();
        swatchButton.setToolTipText(hex.isEmpty()
                ? "Открыть палитру цветов"
                : "Палитра цветов · текущий " + hex);
    }

    private JPopupMenu buildPalettePopup() {
        JPopupMenu popup = new JPopupMenu();
        popup.setBorder(new LineBorder(OmarchyTheme.BORDER, 1));
        popup.setBackground(OmarchyTheme.SURFACE);

        JPanel grid = new JPanel(new GridLayout(3, PALETTE_COLUMNS, 6, 6));
        grid.setBackground(OmarchyTheme.SURFACE);
        grid.setBorder(new EmptyBorder(10, 10, 10, 10));

        for (OmarchyTheme.PaletteColor paletteColor : OmarchyTheme.TAG_PALETTE) {
            JButton button = new PaletteSwatchButton(paletteColor, this::getColorHex);
            button.setToolTipText("<html><b>" + paletteColor.name() + "</b><br>"
                    + paletteColor.hex() + "</html>");
            button.addActionListener(e -> {
                colorField.setText(paletteColor.hex());
                popup.setVisible(false);
            });
            grid.add(button);
        }

        popup.add(grid);
        return popup;
    }

    private Color currentColor() {
        return OmarchyTheme.parseHex(colorField.getText(), OmarchyTheme.ACCENT);
    }

    private final class SwatchButton extends JButton {

        private SwatchButton() {
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(44, 36));
            setMinimumSize(new Dimension(44, 36));
            setMaximumSize(new Dimension(44, 36));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int x = 2;
            int y = 4;
            int width = getWidth() - 5;
            int height = getHeight() - 8;
            RoundRectangle2D.Double shape = new RoundRectangle2D.Double(x, y, width, height, 10, 10);
            Color fill = currentColor();
            g2.setColor(getModel().isRollover() ? OmarchyTheme.mix(fill, OmarchyTheme.TEXT, 0.12f) : fill);
            g2.fill(shape);
            g2.setColor(getModel().isRollover() ? OmarchyTheme.TEXT : OmarchyTheme.BORDER);
            g2.draw(shape);

            double cx = getWidth() - 11;
            double cy = getHeight() / 2.0;
            Path2D chevron = new Path2D.Double();
            chevron.moveTo(cx - 3.5, cy - 2.0);
            chevron.lineTo(cx + 3.5, cy - 2.0);
            chevron.lineTo(cx, cy + 2.5);
            chevron.closePath();
            g2.setColor(OmarchyTheme.alpha(OmarchyTheme.BG_DEEP, 135));
            g2.fill(chevron);
            g2.dispose();
        }
    }

    private static final class PaletteSwatchButton extends JButton {

        private final OmarchyTheme.PaletteColor paletteColor;
        private final Supplier<String> currentHex;
        private boolean hover;

        private PaletteSwatchButton(OmarchyTheme.PaletteColor paletteColor, Supplier<String> currentHex) {
            this.paletteColor = paletteColor;
            this.currentHex = currentHex;
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(SWATCH_SIZE, SWATCH_SIZE));
            setMinimumSize(new Dimension(SWATCH_SIZE, SWATCH_SIZE));
            setMaximumSize(new Dimension(SWATCH_SIZE, SWATCH_SIZE));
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
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int inset = 2;
            int size = Math.min(getWidth(), getHeight()) - inset * 2;
            RoundRectangle2D.Double shape = new RoundRectangle2D.Double(inset, inset, size, size, 8, 8);
            Color color = OmarchyTheme.parseHex(paletteColor.hex(), OmarchyTheme.ACCENT);
            g2.setColor(color);
            g2.fill(shape);
            boolean selected = paletteColor.hex().equalsIgnoreCase(currentHex.get());
            g2.setColor(selected ? OmarchyTheme.TEXT : hover ? OmarchyTheme.ACCENT : OmarchyTheme.BORDER);
            g2.draw(shape);
            if (selected) {
                g2.setColor(OmarchyTheme.BG_DEEP);
                g2.fillOval(inset + size / 2 - 3, inset + size / 2 - 3, 6, 6);
            }
            g2.dispose();
        }
    }
}
