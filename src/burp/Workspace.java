package burp;

import static burp.Assessment.*;
import static burp.Ui.*;

import java.awt.*;
import java.awt.event.*;
import java.time.*;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.event.*;

final class Workspace {
    final LogicMapperTab tab;

    Workspace(LogicMapperTab tab) {
        this.tab = tab;
    }

    Component owner() {
        return tab.getUiComponent();
    }

    private void header(JPanel list, String title) {
        JLabel label = new JLabel("  " + title);
        label.setFont(label.getFont().deriveFont(Font.BOLD, 11f));
        label.setForeground(
                UIManager.getColor("Panel.background").getRed() > 145
                        ? new Color(23, 97, 109)
                        : new Color(112, 205, 214));
        list.add(label);
    }

    private JButton link(String text, Runnable action) {
        JButton link = button(text, action);
        link.setHorizontalAlignment(SwingConstants.LEFT);
        link.setContentAreaFilled(false);
        link.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 8));
        link.setFocusable(true);
        link.addMouseListener(
                new MouseAdapter() {
                    public void mouseEntered(MouseEvent e) {
                        link.setContentAreaFilled(true);
                    }

                    public void mouseExited(MouseEvent e) {
                        link.setContentAreaFilled(false);
                    }
                });
        return link;
    }

    JComponent sidebar() {
        JPanel list = new JPanel(new GridLayout(0, 1, 2, 2));
        list.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        header(list, "WORKSPACE");
        list.add(link("Dashboard", this::dashboard));
        list.add(link("Flow map", tab.canvas::fit));
        for (String type : List.of("Step", "Rule", "Bookmark"))
            list.add(link(type + "s", () -> search(type)));
        header(list, "ASSESSMENT");
        list.add(link("Coverage", tab.review::coverage));
        list.add(link("Findings", tab.review::findings));
        list.add(link("Evidence", () -> search("Evidence")));
        list.add(link("Retests", () -> search("Retest")));
        list.add(link("Reports", tab::report));
        header(list, "HISTORY");
        list.add(link("Timeline", this::timeline));
        list.add(link("Versions", tab::versions));
        list.add(link("Undo history", this::edits));
        JScrollPane pane =
                new JScrollPane(
                        panel(list, null, null),
                        JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                        JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        pane.setPreferredSize(
                new Dimension(Math.max(158, list.getPreferredSize().width + 22), 420));
        pane.getVerticalScrollBar().setUnitIncrement(20);
        return pane;
    }

    record Hit(String type, RequestNode node, String key, String label, String body) {
        boolean matches(String[] terms) {
            String value =
                    (type + " " + (node == null ? "" : node.title) + " " + label + " " + body)
                            .toLowerCase(Locale.ROOT);
            for (String term : terms) if (!value.contains(term)) return false;
            return true;
        }
    }

    static List<Hit> index(Assessment a) {
        List<Hit> hits = new ArrayList<>();
        a.reindex();
        for (RequestNode n : a.nodes) {
            hits.add(
                    new Hit(
                            "Step",
                            n,
                            n.id,
                            n.title + " · " + n.role,
                            String.join(
                                    " ",
                                    n.id,
                                    n.alias,
                                    n.environment,
                                    n.before,
                                    n.after,
                                    n.group,
                                    n.confidence)));
            if (n.bookmarked) hits.add(new Hit("Bookmark", n, n.id, n.title, n.group));
            if (!n.notes.isBlank()) hits.add(new Hit("Note", n, n.id, n.title, n.notes));
            for (Rule r : n.rules)
                hits.add(
                        new Hit(
                                "Rule",
                                n,
                                r.id(),
                                r.reference() + " · " + r.category() + " · " + n.title,
                                String.join(
                                        " ",
                                        r.expected(),
                                        r.observed(),
                                        r.progress(),
                                        r.outcome(),
                                        r.id())));
            for (Evidence e : n.evidence)
                hits.add(
                        new Hit(
                                "Evidence",
                                n,
                                e.id(),
                                n.title + " · " + e,
                                e.id() + " " + e.sha256() + Comparison.annotationText(a, e)));
        }
        for (Finding f : a.findings) {
            RequestNode n = a.node(f.steps().get(0));
            hits.add(
                    new Hit(
                            "Finding",
                            n,
                            f.id(),
                            f.reference() + " · " + f.title() + " · " + f.status(),
                            String.join(
                                    " ",
                                    f.severity(),
                                    f.component(),
                                    f.classification(),
                                    f.expected(),
                                    f.observed(),
                                    f.impact(),
                                    f.remediation(),
                                    f.developer(),
                                    f.reviewer(),
                                    f.build(),
                                    f.date())));
            for (Retest t : f.retests())
                hits.add(
                        new Hit(
                                "Retest",
                                n,
                                f.id(),
                                f.reference()
                                        + " · "
                                        + t.date()
                                        + " · "
                                        + t.build()
                                        + " · "
                                        + t.status(),
                                t.notes() + " " + t.reviewer() + " " + f.title()));
        }
        return hits;
    }

    void search(String filter) {
        var all = index(tab.project);
        Map<String, Runnable> actions = new LinkedHashMap<>();
        actions.put("Dashboard", this::dashboard);
        actions.put("Fit to screen", tab.canvas::fit);
        actions.put(
                "Focus selected",
                () -> {
                    if (tab.selected() != null) tab.canvas.focus(tab.selected());
                });
        actions.put("Arrange steps", tab.canvas::arrange);
        actions.put("Review coverage", tab.review::coverage);
        actions.put("Reports", tab::report);
        actions.put("Timeline", this::timeline);
        actions.put("Version history", tab::versions);
        actions.put("Findings", tab.review::findings);
        actions.forEach((s, r) -> all.add(new Hit("Command", null, s, s, "")));
        JTextField query = new JTextField();
        var type =
                new JComboBox<>(
                        new String[] {
                            "All",
                            "Step",
                            "Rule",
                            "Evidence",
                            "Finding",
                            "Retest",
                            "Bookmark",
                            "Note",
                            "Command"
                        });
        type.setSelectedItem(filter);
        JList<Hit> items = list(h -> h.type + "    " + h.label);
        JLabel count = new JLabel();
        Runnable refresh =
                () -> {
                    String[] terms = query.getText().strip().toLowerCase(Locale.ROOT).split("\\s+");
                    List<Hit> visible =
                            all.stream()
                                    .filter(
                                            h ->
                                                    "All".equals(type.getSelectedItem())
                                                            || h.type.equals(
                                                                    type.getSelectedItem()))
                                    .filter(h -> h.matches(terms))
                                    .toList();
                    fill(items, visible);
                    count.setText(visible.size() + " matches");
                };
        Runnable jump =
                () ->
                        with(
                                items,
                                h -> {
                                    SwingUtilities.getWindowAncestor(items).dispose();
                                    if (h.node == null) {
                                        actions.get(h.key).run();
                                        return;
                                    }
                                    tab.locate(h.node, h.type, h.key);
                                    if (h.type.equals("Retest"))
                                        tab.project.findings.stream()
                                                .filter(f -> f.id().equals(h.key))
                                                .findFirst()
                                                .ifPresent(f -> tab.review.retest(f, h.label));
                                });
        javax.swing.Timer timer = new javax.swing.Timer(120, e -> refresh.run());
        timer.setRepeats(false);
        query.getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void changedUpdate(DocumentEvent e) {
                                timer.restart();
                            }

                            public void removeUpdate(DocumentEvent e) {
                                timer.restart();
                            }

                            public void insertUpdate(DocumentEvent e) {
                                timer.restart();
                            }
                        });
        type.addActionListener(e -> refresh.run());
        query.addActionListener(
                e -> {
                    timer.stop();
                    refresh.run();
                    jump.run();
                });
        items.addMouseListener(
                new MouseAdapter() {
                    public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() == 2) jump.run();
                    }
                });
        JPanel fields = new JPanel(new BorderLayout(6, 5));
        fields.add(query);
        fields.add(type, BorderLayout.WEST);
        refresh.run();
        SwingUtilities.invokeLater(query::requestFocusInWindow);
        Ui.show(
                owner(),
                "Search workspace · Ctrl + K",
                panel(new JScrollPane(items), fields, row(button("Open", jump), count)),
                730,
                450);
        timer.stop();
    }

    void dashboard() {
        Assessment a = tab.project;
        Report.Summary stats = Report.counts(a);
        JPanel cards = new JPanel(new GridLayout(1, 4, 8, 6));
        long fixed = stats.status().get("Fixed");
        String[] titles = {"Steps", "Requirements", "Findings", "Evidence"};
        long[] values = {stats.steps(), a.rules().size(), stats.findings(), a.evidence().count()};
        for (int i = 0; i < 4; i++) {
            JLabel n = new JLabel("" + values[i], SwingConstants.CENTER);
            n.setFont(n.getFont().deriveFont(Font.BOLD, 27f));
            n.setBorder(BorderFactory.createTitledBorder(titles[i]));
            cards.add(n);
        }
        JPanel content = new JPanel(new GridLayout(0, 1, 6, 6));
        content.add(cards);
        content.add(meter("Review coverage · N/A excluded", stats.reviewed(), stats.planned()));
        content.add(meter("Fixed findings", fixed, stats.findings()));
        JPanel columns = new JPanel(new GridLayout(1, 3, 8, 5));
        columns.add(summary("Severity", stats.severity()));
        columns.add(summary("Latest status", stats.status()));
        columns.add(summary("Initial reviews", stats.outcomes()));
        JPanel main =
                panel(
                        columns,
                        content,
                        row(
                                button("Coverage", tab.review::coverage),
                                button("Findings", tab.review::findings),
                                button("Timeline", this::timeline)));
        main.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        Ui.show(owner(), "Assessment · " + a.name, main, 820, 540);
    }

    private JPanel summary(String title, Map<String, Long> counts) {
        JPanel p = new JPanel(new GridLayout(0, 1));
        p.setBorder(BorderFactory.createTitledBorder(title));
        counts.forEach((k, v) -> p.add(new JLabel("  " + k + "   " + v)));
        return p;
    }

    private JPanel meter(String label, long n, long total) {
        JProgressBar bar = new JProgressBar();
        bar.setStringPainted(true);
        int pct = total == 0 ? 0 : (int) Math.round(100.0 * n / total);
        bar.setValue(pct);
        bar.setString(
                total == 0 ? "No applicable records" : n + " / " + total + "   ·   " + pct + "%");
        return panel(bar, new JLabel(label), null);
    }

    static List<String> events(Assessment a) {
        List<String> lines = new ArrayList<>();
        for (Assessment.Event event : a.events) lines.add(event.date() + "   " + event.label());
        for (Finding f : a.findings) {
            lines.add(
                    f.date()
                            + "   "
                            + f.reference()
                            + "   Initial · "
                            + f.title()
                            + " · "
                            + f.build());
            if (!f.developer().isBlank())
                lines.add("Undated   " + f.reference() + "   Developer · " + f.developer());
            for (Retest t : f.retests())
                lines.add(
                        t.date()
                                + "   "
                                + f.reference()
                                + "   Retest · "
                                + t.status()
                                + " · "
                                + t.build()
                                + " · "
                                + t.reviewer());
        }
        for (Evidence e : a.evidence().toList())
            lines.add(e.time() + "   " + e.kind() + " · " + e.note());
        lines.sort(
                Comparator.comparing((String text) -> text.startsWith("Undated") ? "" : text)
                        .reversed());
        return lines;
    }

    void timeline() {
        Ui.show(
                owner(),
                "Assessment timeline · newest first",
                new JScrollPane(read(String.join("\n\n", events(tab.project)))),
                820,
                550);
    }

    void edits() {
        var items = Ui.<String>list(s -> s);
        fill(items, tab.historyLabels());
        Ui.show(
                owner(),
                "Undo history · current session",
                panel(
                        new JScrollPane(items),
                        null,
                        row(
                                button(
                                        "Undo through selected edit",
                                        () ->
                                                with(
                                                        items,
                                                        v -> {
                                                            tab.undoThrough(
                                                                    items.getSelectedIndex());
                                                            SwingUtilities.getWindowAncestor(items)
                                                                    .dispose();
                                                        })))),
                600,
                390);
    }

    static String diff(Assessment old, Assessment now) {
        List<String> lines = new ArrayList<>();
        lines.add(
                "Steps   "
                        + old.nodes.size()
                        + " → "
                        + now.nodes.size()
                        + "     Findings   "
                        + old.findings.size()
                        + " → "
                        + now.findings.size()
                        + "     Reviewed   "
                        + old.coverage().label()
                        + " → "
                        + now.coverage().label());
        old.reindex();
        now.reindex();
        for (RequestNode n : now.nodes) {
            RequestNode prev = old.node(n.id);
            if (prev == null) lines.add("+ " + n.title);
            else if (!n.sameAs(prev)) lines.add("Changed step · " + n.title);
        }
        for (RequestNode n : old.nodes)
            if (now.node(n.id) == null) lines.add("Removed step · " + n.title);
        Map<String, Finding> map = new HashMap<>();
        old.findings.forEach(f -> map.put(f.id(), f));
        for (Finding f : now.findings) {
            Finding before = map.remove(f.id());
            if (!f.equals(before))
                lines.add(
                        f.reference()
                                + " · "
                                + (before == null ? "New" : before.status())
                                + " → "
                                + f.status());
        }
        map.values().forEach(f -> lines.add("Removed · " + f.reference()));
        if (!old.annotations.equals(now.annotations)) lines.add("Evidence annotations changed");
        if (old.retention != now.retention)
            lines.add("Automatic backups to keep · " + old.retention + " → " + now.retention);
        if (!List.of(old.name, old.scope, old.client, old.build, old.environment, old.reviewer)
                .equals(
                        List.of(
                                now.name,
                                now.scope,
                                now.client,
                                now.build,
                                now.environment,
                                now.reviewer))) lines.add("Engagement details changed");
        return String.join("\n", lines);
    }

    void versions(ProjectStore store) {
        JList<ProjectStore.Version> list =
                list(
                        v ->
                                Instant.ofEpochMilli(v.time())
                                                .atZone(ZoneId.systemDefault())
                                                .toLocalDateTime()
                                        + "   "
                                        + (v.named()
                                                ? "Named snapshot"
                                                : v.file()
                                                                .getFileName()
                                                                .toString()
                                                                .startsWith("auto-")
                                                        ? "Automatic backup"
                                                        : "Recovery candidate"));
        JTextArea details =
                read(
                        "Select a version and click Compare. Named snapshots are retained"
                            + " separately.");
        details.setRows(7);
        Runnable load = () -> tab.runIO(store::versions, v -> fill(list, v));
        load.run();
        JButton name =
                button(
                        "Snapshot",
                        () -> {
                            String title = JOptionPane.showInputDialog(list, "Snapshot name");
                            if (title == null || title.isBlank()) return;
                            Assessment a = tab.project.copy();
                            tab.runIO(
                                    () -> {
                                        store.named(a, title.strip());
                                        return store.versions();
                                    },
                                    v -> {
                                        fill(list, v);
                                        details.setText("Saved · " + title);
                                    });
                        });
        JButton compare =
                button(
                        "Compare with current",
                        () ->
                                with(
                                        list,
                                        v ->
                                                tab.runIO(
                                                        () ->
                                                                store.version(
                                                                        v, tab.project.projectId),
                                                        a -> {
                                                            details.setText(
                                                                    a.snapshotName
                                                                            + "\n"
                                                                            + "Snapshot → current\n"
                                                                            + diff(a, tab.project));
                                                            details.setCaretPosition(0);
                                                        })));
        JButton restore =
                button(
                        "Restore",
                        () ->
                                with(
                                        list,
                                        v ->
                                                tab.runIO(
                                                        () ->
                                                                store.version(
                                                                        v, tab.project.projectId),
                                                        a -> {
                                                            if (yes(
                                                                    list,
                                                                    "Save a safety snapshot and"
                                                                        + " restore this"
                                                                        + " version?")) {
                                                                Assessment current =
                                                                        tab.project.copy();
                                                                tab.runIO(
                                                                        () -> {
                                                                            store.named(
                                                                                    current,
                                                                                    "Before"
                                                                                        + " restore");
                                                                            return a;
                                                                        },
                                                                        copy -> {
                                                                            copy.snapshotName = "";
                                                                            tab.change(
                                                                                    "Restore"
                                                                                        + " version",
                                                                                    () -> {
                                                                                        tab.project =
                                                                                                copy;
                                                                                        tab.log(
                                                                                                "Restored"
                                                                                                    + " encrypted"
                                                                                                    + " version");
                                                                                        tab.canvas
                                                                                                .multi
                                                                                                .clear();
                                                                                        tab.selection =
                                                                                                null;
                                                                                    });
                                                                            SwingUtilities
                                                                                    .getWindowAncestor(
                                                                                            list)
                                                                                    .dispose();
                                                                        });
                                                            }
                                                        })));
        JSpinner retention = new JSpinner(new SpinnerNumberModel(tab.project.retention, 1, 30, 1));
        JButton keep =
                button(
                        "Set retention",
                        () -> {
                            try {
                                retention.commitEdit();
                            } catch (java.text.ParseException ex) {
                                error(retention, "Enter a number from 1 to 30.");
                                return;
                            }
                            int value = (Integer) retention.getValue();
                            if (tab.project.retention != value)
                                tab.change("Backup retention", () -> tab.project.retention = value);
                        });
        Ui.show(
                owner(),
                "Encrypted versions · named snapshots do not expire",
                panel(
                        new JScrollPane(list),
                        row(name, compare, restore, new JLabel("Keep automatic"), retention, keep),
                        new JScrollPane(details)),
                790,
                500);
    }
}
