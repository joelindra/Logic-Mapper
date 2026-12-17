package burp;

import java.awt.*;
import java.util.List;
import java.util.function.*;

import javax.swing.*;

final class Ui {
    static JButton button(String caption, Runnable click) {
        JButton b = new JButton(caption);
        b.setMargin(new Insets(4, 9, 4, 9));
        b.addActionListener(e -> click.run());
        return b;
    }

    static JPanel row(Component... children) {
        JPanel p =
                new JPanel(
                        new FlowLayout(FlowLayout.LEFT, 5, 4) {
                            @Override
                            public Dimension preferredLayoutSize(Container parent) {
                                Dimension size = super.preferredLayoutSize(parent);
                                if (parent.getWidth() <= 0 || size.width <= parent.getWidth())
                                    return size;
                                Insets insets = parent.getInsets();
                                int available =
                                        parent.getWidth()
                                                - insets.left
                                                - insets.right
                                                - 2 * getHgap();
                                int used = 0,
                                        height = 0,
                                        total = insets.top + insets.bottom + 2 * getVgap();
                                for (Component child : parent.getComponents()) {
                                    if (!child.isVisible()) continue;
                                    Dimension d = child.getPreferredSize();
                                    if (used > 0 && used + getHgap() + d.width > available) {
                                        total += height + getVgap();
                                        used = height = 0;
                                    }
                                    used += (used == 0 ? 0 : getHgap()) + d.width;
                                    height = Math.max(height, d.height);
                                }
                                return new Dimension(size.width, total + height);
                            }
                        });
        for (Component c : children) p.add(c);
        return p;
    }

    static JPanel panel(Component center, Component top, Component bottom) {
        JPanel p = new JPanel(new BorderLayout(4, 4));
        if (top != null) p.add(top, BorderLayout.NORTH);
        p.add(center, BorderLayout.CENTER);
        if (bottom != null) p.add(bottom, BorderLayout.SOUTH);
        return p;
    }

    static void error(Component parent, String msg) {
        JOptionPane.showMessageDialog(parent, msg, "Logic Mapper", JOptionPane.ERROR_MESSAGE);
    }

    static boolean yes(Component parent, String question) {
        return JOptionPane.showConfirmDialog(
                        parent,
                        question,
                        "Logic Mapper",
                        JOptionPane.YES_NO_OPTION,
                        JOptionPane.WARNING_MESSAGE)
                == JOptionPane.YES_OPTION;
    }

    static void show(Component parent, String title, Component content, int w, int h) {
        JDialog d =
                new JDialog(
                        SwingUtilities.getWindowAncestor(parent),
                        title,
                        Dialog.ModalityType.APPLICATION_MODAL);
        d.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        d.add(content);
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        d.setSize(Math.min(w, screen.width - 60), Math.min(h, screen.height - 90));
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    static <T> JList<T> list(Function<T, String> label) {
        JList<T> items = new JList<>(new DefaultListModel<>());
        items.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        items.setVisibleRowCount(5);
        items.setCellRenderer(
                new DefaultListCellRenderer() {
                    @Override
                    public Component getListCellRendererComponent(
                            JList<?> list, Object value, int i, boolean selected, boolean focused) {
                        super.getListCellRendererComponent(list, "", i, selected, focused);
                        putClientProperty("html.disable", true);
                        @SuppressWarnings("unchecked")
                        T element = (T) value;
                        setText(label.apply(element));
                        setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
                        return this;
                    }
                });
        return items;
    }

    static <T> void fill(JList<T> list, List<T> items) {
        DefaultListModel<T> model = (DefaultListModel<T>) list.getModel();
        model.clear();
        model.addAll(items);
        if (!items.isEmpty()) list.setSelectedIndex(0);
    }

    static <T> void selectId(JList<T> list, String id, Function<T, String> key) {
        ListModel<T> model = list.getModel();
        for (int i = 0; i < model.getSize(); i++) {
            if (id.equals(key.apply(model.getElementAt(i)))) {
                list.setSelectedIndex(i);
                list.ensureIndexIsVisible(i);
                return;
            }
        }
    }

    static <T> void with(JList<T> list, Consumer<T> action) {
        if (list.getSelectedValue() != null) action.accept(list.getSelectedValue());
        else error(list, "Select an item first.");
    }

    static JTextArea read(String text) {
        JTextArea a = new JTextArea(text);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        a.setEditable(false);
        a.setMargin(new Insets(8, 8, 8, 8));
        a.setCaretPosition(0);
        return a;
    }

    static class Form extends JPanel {
        Form() {
            super(new GridBagLayout());
            setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        }

        void field(String label, Component c) {
            GridBagConstraints gc = new GridBagConstraints();
            gc.anchor = GridBagConstraints.NORTHWEST;
            gc.insets = new Insets(4, 4, 4, 4);
            gc.gridx = 0;
            gc.gridy = getComponentCount() / 2;
            JLabel l = new JLabel(label);
            l.setLabelFor(c);
            add(l, gc);
            gc.gridx = 1;
            gc.fill = GridBagConstraints.HORIZONTAL;
            gc.weightx = 1;
            add(c, gc);
        }

        JTextField line(String label, String value) {
            JTextField f = new JTextField(value, 22);
            field(label, f);
            return f;
        }

        JTextArea area(String label, String text) {
            JTextArea a = new JTextArea(text, 3, 22);
            a.setLineWrap(true);
            a.setWrapStyleWord(true);
            field(label, new JScrollPane(a));
            return a;
        }

        JComboBox<String> choice(String label, String[] choices, String value, boolean edit) {
            JComboBox<String> c = new JComboBox<>(choices);
            c.setEditable(edit);
            c.setSelectedItem(value);
            field(label, c);
            return c;
        }

        JComboBox<String> choice(String label, String[] choices, String value) {
            return choice(label, choices, value, false);
        }

        <T> JList<T> select(
                String title, List<T> items, Function<T, String> label, Predicate<T> picked) {
            JList<T> l = Ui.list(label);
            l.setVisibleRowCount(4);
            fill(l, items);
            l.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            l.clearSelection();
            for (int i = 0; i < items.size(); i++)
                if (picked.test(items.get(i))) l.addSelectionInterval(i, i);
            JScrollPane pane = new JScrollPane(l);
            pane.setPreferredSize(new Dimension(360, 110));
            field(title, pane);
            return l;
        }

        boolean ok(Component parent, String title) {
            JScrollPane scroll = new JScrollPane(panel(this, null, null));
            scroll.getVerticalScrollBar().setUnitIncrement(20);
            Dimension size = getPreferredSize(),
                    screen = Toolkit.getDefaultToolkit().getScreenSize();
            scroll.setPreferredSize(
                    new Dimension(
                            Math.min(650, Math.min(screen.width - 120, size.width + 50)),
                            Math.min(screen.height - 220, Math.min(640, size.height + 24))));
            return JOptionPane.showConfirmDialog(
                            parent,
                            scroll,
                            title,
                            JOptionPane.OK_CANCEL_OPTION,
                            JOptionPane.PLAIN_MESSAGE)
                    == JOptionPane.OK_OPTION;
        }
    }

    static String value(JComboBox<String> field) {
        return String.valueOf(
                        field.isEditable() ? field.getEditor().getItem() : field.getSelectedItem())
                .strip();
    }
}
