package burp;

import static burp.Ui.*;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

import javax.imageio.ImageIO;
import javax.swing.*;

final class ReportBuilder {
    static void open(LogicMapperTab tab) {
        Component owner = tab.getUiComponent();
        Form f = new Form();
        var format = f.choice("Export format", new String[] {"HTML", "PDF", "DOCX"}, "HTML");
        var template =
                f.choice(
                        "Template",
                        new String[] {
                            "Anonymous summary", "Internal review", "Executive", "Custom"
                        },
                        "Anonymous summary");
        var brand = f.line("Organization", "Logic Mapper");
        byte[][] logo = {null};
        JLabel logoName = new JLabel("None");
        logoName.putClientProperty("html.disable", true);
        var pick =
                button(
                        "Choose logo",
                        () -> {
                            JFileChooser c = new JFileChooser();
                            if (c.showOpenDialog(f) != JFileChooser.APPROVE_OPTION) return;
                            try {
                                BufferedImage image =
                                        Comparison.image(
                                                ProjectStore.read(
                                                        c.getSelectedFile().toPath(),
                                                        4 * 1024 * 1024));
                                if (image == null) throw new IOException();
                                double scale =
                                        Math.min(
                                                1,
                                                Math.min(
                                                        480. / image.getWidth(),
                                                        140. / image.getHeight()));
                                BufferedImage resized =
                                        new BufferedImage(
                                                Math.max(1, (int) (image.getWidth() * scale)),
                                                Math.max(1, (int) (image.getHeight() * scale)),
                                                BufferedImage.TYPE_INT_ARGB);
                                Graphics2D g = resized.createGraphics();
                                g.setRenderingHint(
                                        RenderingHints.KEY_INTERPOLATION,
                                        RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                                g.drawImage(
                                        image, 0, 0, resized.getWidth(), resized.getHeight(), null);
                                g.dispose();
                                logo[0] = png(resized);
                                logoName.setText("Selected");
                            } catch (Exception e) {
                                error(f, "Choose an image up to 4 MiB and 16 megapixels.");
                            }
                        });
        f.field(
                "Branding",
                row(
                        pick,
                        button(
                                "Clear",
                                () -> {
                                    logo[0] = null;
                                    logoName.setText("None");
                                }),
                        logoName));
        var summary = f.area("Executive summary", "");
        var method = f.area("Methodology", "");
        JCheckBox[] options = {
            new JCheckBox("Business diagram"),
            new JCheckBox("Findings & retests"),
            new JCheckBox("Steps & requirements"),
            new JCheckBox("Evidence metadata & marked notes")
        };
        JPanel sections = new JPanel(new GridLayout(0, 1));
        for (var box : options) sections.add(box);
        f.field("Sections", sections);
        Runnable apply =
                () -> {
                    int index = template.getSelectedIndex();
                    for (var box : options) {
                        box.setEnabled(index == 3);
                        if (index != 3) box.setSelected(index == 1);
                    }
                    for (JComponent field : new JComponent[] {brand, pick, summary, method})
                        field.setEnabled(index != 0);
                };
        template.addActionListener(e -> apply.run());
        apply.run();
        f.field(
                "Privacy",
                new JLabel("Internal text may contain client data. Review before sharing."));
        while (f.ok(owner, "Report builder · preview before export")) {
            var config =
                    new Report.Options(
                            template.getSelectedIndex() == 0,
                            brand.getText(),
                            summary.getText(),
                            method.getText(),
                            options[0].isSelected(),
                            options[1].isSelected(),
                            options[2].isSelected(),
                            options[3].isSelected(),
                            logo[0]);
            String ext = value(format).toLowerCase(Locale.ROOT);
            Assessment copy = tab.project.copy();
            boolean[] done = {false};
            tab.runIO(
                    () -> Report.build(copy, config),
                    doc -> {
                        JPanel preview = new JPanel();
                        preview.setLayout(new BoxLayout(preview, BoxLayout.Y_AXIS));
                        preview.setBackground(Color.WHITE);
                        preview.setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));
                        int[] page = {0};
                        int count = Math.max(1, (doc.blocks().size() + 23) / 24);
                        JLabel pageLabel = new JLabel();
                        JScrollPane wrap = new JScrollPane(preview);
                        Runnable display =
                                () -> {
                                    preview.removeAll();
                                    pageLabel.setText("Section " + (page[0] + 1) + " of " + count);
                                    for (var b :
                                            doc.blocks()
                                                    .subList(
                                                            page[0] * 24,
                                                            Math.min(
                                                                    (page[0] + 1) * 24,
                                                                    doc.blocks().size()))) {
                                        JComponent item;
                                        if (b.image() != null) {
                                            ImageIcon icon = new ImageIcon(b.image());
                                            if (icon.getIconWidth() > 620)
                                                icon =
                                                        new ImageIcon(
                                                                icon.getImage()
                                                                        .getScaledInstance(
                                                                                620,
                                                                                -1,
                                                                                Image
                                                                                        .SCALE_AREA_AVERAGING));
                                            item = new JLabel(icon);
                                        } else {
                                            JTextArea line =
                                                    read(
                                                            (b.label().isBlank()
                                                                            ? ""
                                                                            : b.label() + "    ")
                                                                    + b.value());
                                            line.setColumns(53);
                                            line.setBackground(Color.WHITE);
                                            line.setForeground(new Color(25, 55, 76));
                                            line.setFont(
                                                    new Font(
                                                            Font.SANS_SERIF,
                                                            b.type().equals("row")
                                                                    ? Font.PLAIN
                                                                    : Font.BOLD,
                                                            b.type().equals("row") ? 13 : 17));
                                            line.setSize(650, Short.MAX_VALUE);
                                            line.setMaximumSize(
                                                    new Dimension(
                                                            680,
                                                            line.getPreferredSize().height + 7));
                                            item = line;
                                        }
                                        item.setAlignmentX(0);
                                        preview.add(item);
                                    }
                                    preview.revalidate();
                                    preview.repaint();
                                    wrap.getViewport().setViewPosition(new Point());
                                };
                        display.run();
                        wrap.setPreferredSize(
                                new Dimension(
                                        720,
                                        Math.min(
                                                530,
                                                Toolkit.getDefaultToolkit().getScreenSize().height
                                                        - 230)));
                        wrap.getVerticalScrollBar().setUnitIncrement(22);
                        int mode =
                                JOptionPane.showOptionDialog(
                                        owner,
                                        panel(
                                                wrap,
                                                row(
                                                        button(
                                                                "Previous",
                                                                () -> {
                                                                    if (page[0] > 0) {
                                                                        page[0]--;
                                                                        display.run();
                                                                    }
                                                                }),
                                                        pageLabel,
                                                        button(
                                                                "Next",
                                                                () -> {
                                                                    if (page[0] + 1 < count) {
                                                                        page[0]++;
                                                                        display.run();
                                                                    }
                                                                })),
                                                null),
                                        "Content preview · " + ext.toUpperCase(Locale.ROOT),
                                        JOptionPane.DEFAULT_OPTION,
                                        JOptionPane.PLAIN_MESSAGE,
                                        null,
                                        new Object[] {"Export", "Back", "Cancel"},
                                        "Back");
                        if (mode == 1) return;
                        done[0] = true;
                        if (mode != 0) return;
                        Path path = tab.choose("Export report", ext, true);
                        if (path == null) return;
                        tab.runIO(
                                () -> {
                                    byte[] contents = encode(doc, ext);
                                    ProjectStore.atomic(path, contents);
                                    return true;
                                },
                                ok -> JOptionPane.showMessageDialog(owner, "Report saved."));
                    });
            if (done[0]) return;
        }
    }

    static byte[] encode(Report.Document doc, String ext) throws IOException {
        return switch (ext) {
            case "pdf" -> ReportFiles.pdf(doc);
            case "docx" -> ReportFiles.docx(doc);
            default -> doc.html().getBytes(StandardCharsets.UTF_8);
        };
    }

    static byte[] png(BufferedImage img) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    // Each row points to actual numbered destinations, including cross-page connections.
    static byte[] flow(Assessment a, int start) {
        int end = Math.min(a.nodes.size(), start + 12);
        BufferedImage img =
                new BufferedImage(1120, (end - start) * 84 + 24, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        Map<String, Integer> numbers = new HashMap<>();
        int idx = 1;
        for (RequestNode n : a.nodes) numbers.put(n.id, idx++);
        for (int i = start; i < end; i++) {
            RequestNode n = a.nodes.get(i);
            int y = (i - start) * 84 + 10;
            g.setColor(new Color(230, 243, 245));
            g.fillRoundRect(6, y, 640, 70, 12, 12);
            g.setColor(new Color(14, 67, 77));
            g.setFont(new Font("SansSerif", Font.BOLD, 22));
            g.drawString(shorten(g, "#" + (i + 1) + "   " + n.title, 606), 20, y + 28);
            g.setFont(new Font("SansSerif", Font.PLAIN, 19));
            g.drawString(shorten(g, n.role + "   " + n.before + " → " + n.after, 600), 20, y + 55);
            if (!n.links.isEmpty()) {
                g.drawLine(650, y + 34, 712, y + 34);
                g.drawLine(701, y + 26, 712, y + 34);
                g.drawLine(701, y + 42, 712, y + 34);
                String dest =
                        String.join(
                                ", ",
                                n.links.stream().map(c -> "#" + numbers.get(c.target())).toList());
                g.drawString(shorten(g, dest, 365), 730, y + 41);
            }
        }
        g.dispose();
        return png(img);
    }

    static String shorten(Graphics2D g, String s, int width) {
        if (g.getFontMetrics().stringWidth(s) <= width) return s;
        int n = Math.min(s.length(), 95);
        while (n > 0 && g.getFontMetrics().stringWidth(s.substring(0, n) + "…") > width) n--;
        return s.substring(0, n) + "…";
    }
}
