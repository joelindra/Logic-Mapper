package burp;

import static burp.Assessment.*;
import static burp.Ui.*;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Function;

import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.swing.*;
import javax.swing.text.*;

final class Comparison {
    static String annotationText(Assessment a, Evidence e) {
        Annotation item = a.annotations.get(e.id());
        return item == null
                ? ""
                : "\n\nReviewer · "
                        + item.reviewer()
                        + "\n"
                        + item.note()
                        + (item.include() ? "\nSelected for internal report" : "");
    }

    static void annotate(Component parent, LogicMapperTab tab, Evidence e) {
        Annotation old =
                tab.project.annotations.getOrDefault(
                        e.id(), new Annotation(tab.project.reviewer, "", false));
        Form f = new Form();
        var reviewer = f.line("Reviewer", old.reviewer());
        var notes = f.area("Observation", old.note());
        var mark = new JCheckBox("Include note in internal appendix", old.include());
        f.field("", mark);
        if (f.ok(parent, "Annotate evidence · " + e.id().substring(0, 8)))
            tab.change(
                    "Annotate evidence",
                    () ->
                            tab.project.annotations.put(
                                    e.id(),
                                    new Annotation(
                                            reviewer.getText(),
                                            notes.getText(),
                                            mark.isSelected())));
    }

    static BufferedImage image(byte[] data) throws IOException {
        try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 16000000)
                    throw new IOException("Image exceeds 16 megapixels");
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    static void choose(
            Component owner,
            Assessment project,
            List<Evidence> all,
            List<Evidence> initial,
            List<Evidence> latest) {
        if (all.size() < 2) {
            error(owner, "Choose a scope with at least two saved evidence records.");
            return;
        }
        Form form = new Form();
        var x = form.select("Before", all, Comparison::label, initial::contains);
        var y = form.select("After", all, Comparison::label, latest::contains);
        x.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        y.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        x.setSelectedValue(initial.isEmpty() ? all.get(0) : initial.get(0), true);
        y.setSelectedValue(latest.isEmpty() ? all.get(all.size() - 1) : latest.get(0), true);
        while (form.ok(owner, "Compare local evidence")) {
            Evidence a = x.getSelectedValue(), b = y.getSelectedValue();
            if (a == null || b == null || a.id().equals(b.id())) {
                error(owner, "Select two different records.");
                continue;
            }
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab(
                    "Metadata",
                    pair(
                            new JScrollPane(read(metadata(a) + annotationText(project, a))),
                            new JScrollPane(read(metadata(b) + annotationText(project, b)))));
            tabs.addTab("Changes", lazy(() -> changes(a, b)));
            tabs.setSelectedIndex(1);
            Ui.show(
                    owner,
                    "Before / after · " + a.id().substring(0, 8) + " → " + b.id().substring(0, 8),
                    tabs,
                    1040,
                    675);
            return;
        }
    }

    static String label(Evidence e) {
        return e.id().substring(0, 8) + " · " + e;
    }

    static String metadata(Evidence e) {
        return e + "\n\n" + e.host() + "\nID\n" + e.id() + "\n\nSHA-256\n" + e.sha256();
    }

    static JPanel lazy(Callable<?> loader) {
        return lazy(loader, value -> {
            if (value instanceof BufferedImage image)
                return new JScrollPane(new JLabel(new ImageIcon(image)));
            if (value instanceof Changes c) return c.render();
            return new JScrollPane(read(value.toString()));
        });
    }

    // Decode only the visible tab in the worker. Create and populate editors on the Swing thread.
    static <T> JPanel lazy(Callable<T> loader, Function<T, Component> render) {
        JPanel p = panel(new JLabel("Loading local evidence…", SwingConstants.CENTER), null, null);
        p.addHierarchyListener(
                event -> {
                    if (!p.isShowing() || p.getClientProperty("started") != null) return;
                    p.putClientProperty("started", true);
                    new SwingWorker<T, Void>() {
                        protected T doInBackground() throws Exception {
                            return loader.call();
                        }

                        protected void done() {
                            p.removeAll();
                            try {
                                p.add(render.apply(get()));
                            } catch (Exception ex) {
                                p.add(
                                        new JLabel(
                                                "Preview unavailable. Check evidence format or"
                                                    + " size."));
                            }
                            p.revalidate();
                            p.repaint();
                        }
                    }.execute();
                });
        return p;
    }

    private static Component pair(Component a, Component b) {
        JPanel panel = new JPanel(new GridLayout(1, 2, 6, 0));
        panel.add(a);
        panel.add(b);
        return panel;
    }

    static String text(byte[] bytes) {
        if (bytes == null) return "[No response]";
        return new String(bytes, 0, Math.min(bytes.length, 262144), StandardCharsets.UTF_8)
                + (bytes.length > 262144 ? "\n[Preview limited to 256 KiB]" : "");
    }

    static Object preview(Evidence e) throws IOException {
        byte[] data = e.bytes();
        if (!e.http()) {
            BufferedImage im = image(data);
            if (im != null) return im;
        }
        return text(data);
    }

    record Delta(String a, String b, BitSet removed, BitSet added) {
        Component render() {
            JTextArea l = marked(a, removed, new Color(222, 91, 64, 105)),
                    r = marked(b, added, new Color(15, 178, 124, 100));
            JScrollPane left = new JScrollPane(l), right = new JScrollPane(r);
            return panel(
                    pair(left, right),
                    row(
                            new JLabel("Before · " + removed.cardinality() + " changed lines"),
                            new JLabel("After · " + added.cardinality() + " changed lines")),
                    null);
        }
    }

    static JTextArea marked(String text, BitSet changed, Color color) {
        JTextArea a = read(text);
        a.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        var paint = new DefaultHighlighter.DefaultHighlightPainter(color);
        for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1))
            try {
                a.getHighlighter()
                        .addHighlight(a.getLineStartOffset(i), a.getLineEndOffset(i), paint);
            } catch (BadLocationException ignored) {
            }
        return a;
    }

    // Bound the alignment work even for very large multi-line captures.
    static Delta delta(String before, String after) {
        String[] a = before.split("\n", -1), b = after.split("\n", -1);
        BitSet left = new BitSet(), right = new BitSet();
        int i = 0, j = 0;
        while (i < a.length && j < b.length) {
            if (a[i].equals(b[j])) {
                i++;
                j++;
                continue;
            }
            int skip = 1;
            for (; skip <= 32; skip++) {
                if (i + skip < a.length && a[i + skip].equals(b[j])) {
                    left.set(i, i + skip);
                    i += skip;
                    break;
                }
                if (j + skip < b.length && b[j + skip].equals(a[i])) {
                    right.set(j, j + skip);
                    j += skip;
                    break;
                }
            }
            if (skip > 32) {
                left.set(i++);
                right.set(j++);
            }
        }
        left.set(i, a.length);
        right.set(j, b.length);
        return new Delta(before, after, left, right);
    }

    record Changes(
            BufferedImage a, BufferedImage b, BufferedImage contrast, Delta text, Delta response) {
        Component render() {
            JTabbedPane t = new JTabbedPane();
            if (a != null && b != null) {
                t.addTab(
                        "Screenshots",
                        pair(
                                new JScrollPane(new JLabel(new ImageIcon(a))),
                                new JScrollPane(new JLabel(new ImageIcon(b)))));
                t.addTab(
                        "Changed pixels",
                        contrast == null
                                ? new JLabel("Different image dimensions")
                                : new JScrollPane(new JLabel(new ImageIcon(contrast))));
            } else t.addTab("Text", text.render());
            if (response != null) t.addTab("Response", response.render());
            return t;
        }
    }

    static Changes changes(Evidence x, Evidence y) throws IOException {
        byte[] first = x.bytes(), second = y.bytes();
        BufferedImage a = x.http() ? null : image(first), b = y.http() ? null : image(second);
        if (a != null && b != null) {
            BufferedImage diff = null;
            if (a.getWidth() == b.getWidth() && a.getHeight() == b.getHeight()) {
                diff = new BufferedImage(a.getWidth(), a.getHeight(), BufferedImage.TYPE_INT_RGB);
                for (int j = 0; j < a.getHeight(); j++)
                    for (int i = 0; i < a.getWidth(); i++)
                        diff.setRGB(i, j, a.getRGB(i, j) == b.getRGB(i, j) ? 0x1c2b3c : 0xffae39);
            }
            return new Changes(a, b, diff, null, null);
        }
        return new Changes(
                null,
                null,
                null,
                delta(text(first), text(second)),
                x.response() == null && y.response() == null
                        ? null
                        : delta(responseText(x), responseText(y)));
    }

    static String responseText(Evidence e) {
        return text(e.response() == null ? null : Base64.getDecoder().decode(e.response()));
    }
}
