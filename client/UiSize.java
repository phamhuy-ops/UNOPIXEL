package client;

import java.awt.*;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.UIResource;

enum UiSize {
    SMALL("Nhỏ · 75%", 0.75),
    NORMAL("Chuẩn · 100%", 1.0),
    LARGE("Lớn · 125%", 1.25);

    private static final Preferences PREFS = Preferences.userNodeForPackage(UiSize.class);
    private final String label;
    private final double factor;

    UiSize(String label, double factor) {
        this.label = label;
        this.factor = factor;
    }

    static UiSize saved() {
        try {
            return valueOf(PREFS.get("uiSize", NORMAL.name()));
        } catch (IllegalArgumentException ex) {
            return NORMAL;
        }
    }

    void save() { PREFS.put("uiSize", name()); }
    static boolean automatic() { return PREFS.getBoolean("automaticUiSize", true); }
    static void setAutomatic(boolean enabled) { PREFS.putBoolean("automaticUiSize", enabled); }

    static UiSize forViewport(int width, int height) {
        if (width >= 1920 && height >= 1080) return LARGE;
        if (width >= 1280 && height >= 720) return NORMAL;
        return SMALL;
    }

    double factor() { return factor; }
    int pixels(int value) { return (int) Math.round(value * factor); }
    @Override public String toString() { return label; }

    void apply(JComponent component) {
        scalePadding(component);
        Font font = (Font) component.getClientProperty("unscaledFont");
        if (font == null && component.getFont() != null) {
            font = component.getFont();
            component.putClientProperty("unscaledFont", font);
        }
        for (Component child : component.getComponents()) {
            if (child instanceof JComponent swing) {
                scaleGridSpacing(component, swing);
                apply(swing);
            }
        }
        if (font != null) component.setFont(font.deriveFont((float) Math.max(11, pixels(font.getSize()))));
        if (component.isPreferredSizeSet()) {
            Dimension original = (Dimension) component.getClientProperty("unscaledPreferredSize");
            if (original == null) {
                original = component.getPreferredSize();
                component.putClientProperty("unscaledPreferredSize", original);
            }
            int width = pixels(original.width);
            int height = pixels(original.height);
            if (component instanceof JPanel panel && panel.getLayout() != null) {
                Dimension natural = panel.getLayout().preferredLayoutSize(panel);
                width = Math.max(width, natural.width);
                height = Math.max(height, natural.height);
            }
            if (component instanceof JSpinner spinner && Boolean.TRUE.equals(component.getClientProperty("fitPort"))) {
                var input = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
                Insets insets = input.getInsets();
                Insets outer = spinner.getInsets();
                int arrows = 0;
                for (Component child : spinner.getComponents()) {
                    if (child instanceof JButton button) arrows = Math.max(arrows, button.getPreferredSize().width);
                }
                width = Math.max(width, input.getFontMetrics(input.getFont()).stringWidth("65535")
                    + insets.left + insets.right + outer.left + outer.right + arrows + 2);
                height = Math.max(height, input.getPreferredSize().height + outer.top + outer.bottom);
            }
            component.setPreferredSize(new Dimension(width, height));
        }
        component.revalidate();
        component.repaint();
    }

    private void scalePadding(JComponent component) {
        Border border = component.getBorder();
        if (border == null || border instanceof UIResource) return;
        Border original = border == component.getClientProperty("scaledBorder")
            ? (Border) component.getClientProperty("unscaledBorder") : border;
        Border scaled = padding(original);
        component.putClientProperty("unscaledBorder", original);
        component.putClientProperty("scaledBorder", scaled);
        if (scaled != border) component.setBorder(scaled);
    }

    private Border padding(Border border) {
        if (border instanceof EmptyBorder empty && !(border instanceof UIResource)) {
            Insets insets = empty.getBorderInsets();
            return BorderFactory.createEmptyBorder(pixels(insets.top), pixels(insets.left),
                pixels(insets.bottom), pixels(insets.right));
        }
        if (border instanceof CompoundBorder compound && !(border instanceof UIResource)) {
            return BorderFactory.createCompoundBorder(padding(compound.getOutsideBorder()),
                padding(compound.getInsideBorder()));
        }
        return border;
    }

    private void scaleGridSpacing(Container parent, JComponent child) {
        if (!(parent.getLayout() instanceof GridBagLayout grid)) return;
        GridBagConstraints constraints = grid.getConstraints(child);
        Insets original = (Insets) child.getClientProperty("unscaledGridInsets");
        if (original == null) {
            original = constraints.insets;
            child.putClientProperty("unscaledGridInsets", original);
        }
        constraints.insets = new Insets(pixels(original.top), pixels(original.left),
            pixels(original.bottom), pixels(original.right));
        grid.setConstraints(child, constraints);
    }
}
