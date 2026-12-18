package burp;

import static burp.Assessment.*;
import static burp.Ui.*;

import java.awt.*;
import java.time.LocalDate;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.table.*;

final class ReviewPanel {
    private final LogicMapperTab tab;

    ReviewPanel(LogicMapperTab tab) {
        this.tab = tab;
    }

    private Component owner() {
        return tab.getUiComponent();
    }

    private String label(Evidence e) {
        for (RequestNode n : tab.project.nodes)
            if (n.evidence.contains(e))
                return n.title
                        + " · "
                        + e.kind()
                        + " · "
                        + e.id().substring(0, 8)
                        + " · "
                        + e.note();
        return e.toString();
    }

    private String step(RequestNode n) {
        return "#" + (tab.project.nodes.indexOf(n) + 1) + " · " + n.title + " · " + n.role;
    }

    void editFinding(Finding old) {
        Assessment a = tab.project;
        if (a.nodes.isEmpty()) {
            error(owner(), "Add a step first.");
            return;
        }
        RequestNode n = tab.selected();
        int count = 1;
        Set<String> used = new HashSet<>();
        for (Finding f : a.findings) used.add(f.reference());
        while (used.contains("F-" + count)) count++;
        Finding base =
                old != null
                        ? old
                        : new Finding(
                                id(),
                                "F-" + count,
                                "",
                                "",
                                SEVERITY[0],
                                "",
                                "",
                                "",
                                "",
                                "",
                                "",
                                "",
                                a.reviewer,
                                LocalDate.now().toString(),
                                a.build,
                                n == null ? List.of() : List.of(n.id),
                                n == null || n.original() == null
                                        ? List.of()
                                        : List.of(n.original().id()),
                                List.of());
        Form f = new Form();
        var ref = f.line("Finding ID", base.reference());
        var title = f.line("Title", base.title());
        var severity = f.choice("Severity", SEVERITY, base.severity());
        var classification = f.line("Classification", base.classification());
        var cvss = f.line("CVSS / vector", base.cvss());
        var component = f.line("Component", base.component());
        var date = f.line("Initial date", base.date());
        var build = f.line("Initial build", base.build());
        var reviewer = f.line("Reviewer", base.reviewer());
        var steps =
                f.select(
                        "Steps · Ctrl / Shift",
                        a.nodes,
                        this::step,
                        node -> base.steps().contains(node.id));
        Map<String, String> stepNames = new HashMap<>();
        for (RequestNode s : a.nodes) for (Rule rule : s.rules) stepNames.put(rule.id(), s.title);
        var links =
                f.select(
                        "Linked rules",
                        a.rules(),
                        r ->
                                stepNames.get(r.id())
                                        + " · "
                                        + r.reference()
                                        + " · "
                                        + r.category()
                                        + " · "
                                        + r.expected(),
                        r -> base.rules().contains(r.id()));
        var evidence =
                f.select(
                        "Initial evidence",
                        a.evidence().toList(),
                        this::label,
                        e -> base.evidence().contains(e.id()));
        var expected = f.area("Expected", base.expected());
        var observed = f.area("Observed", base.observed());
        var impact = f.area("Business impact", base.impact());
        var remedy = f.area("Remediation", base.remediation());
        var developer = f.area("Developer response", base.developer());
        while (f.ok(owner(), "Finding · select the steps that own the evidence")) {
            Finding next =
                    new Finding(
                            base.id(),
                            ref.getText().strip(),
                            title.getText().strip(),
                            classification.getText(),
                            value(severity),
                            cvss.getText(),
                            component.getText(),
                            impact.getText(),
                            expected.getText(),
                            observed.getText(),
                            remedy.getText(),
                            developer.getText(),
                            reviewer.getText(),
                            date.getText(),
                            build.getText(),
                            steps.getSelectedValuesList().stream().map(s -> s.id).toList(),
                            evidence.getSelectedValuesList().stream().map(Evidence::id).toList(),
                            base.retests(),
                            links.getSelectedValuesList().stream().map(Rule::id).toList());
            int index = old == null ? a.findings.size() : a.findings.indexOf(old);
            Assessment staged = a.copy();
            if (old == null) staged.findings.add(next);
            else staged.findings.set(index, next);
            try {
                staged.validate(false);
            } catch (IllegalArgumentException e) {
                error(owner(), e.getMessage());
                continue;
            }
            tab.change(
                    (old == null ? "Add finding · " : "Edit finding · ") + next.reference(),
                    () -> a.findings = staged.findings);
            return;
        }
    }

    void findings() {
        JList<Finding> items =
                list(
                        f ->
                                f.reference()
                                        + "  ·  "
                                        + f.severity()
                                        + "  ·  "
                                        + f.status()
                                        + "  ·  "
                                        + f.title());
        JTextArea details = read("");
        Runnable reload =
                () -> {
                    int index = Math.max(items.getSelectedIndex(), 0);
                    fill(items, tab.project.findings);
                    if (!tab.project.findings.isEmpty())
                        items.setSelectedIndex(Math.min(index, tab.project.findings.size() - 1));
                };
        items.addListSelectionListener(
                e -> {
                    Finding f = items.getSelectedValue();
                    details.setText(
                            f == null
                                    ? ""
                                    : f.title()
                                            + "\n"
                                            + f.classification()
                                            + "    "
                                            + f.cvss()
                                            + "\n\nLinked steps\n"
                                            + String.join(
                                                    "\n",
                                                    f.steps().stream()
                                                            .map(tab.project::node)
                                                            .map(this::step)
                                                            .toList())
                                            + "\n\nRules\n"
                                            + String.join(
                                                    "\n",
                                                    tab.project.rules().stream()
                                                            .filter(r -> f.rules().contains(r.id()))
                                                            .map(
                                                                    r ->
                                                                            r.reference()
                                                                                    + " · "
                                                                                    + r.outcome()
                                                                                    + " → "
                                                                                    + tab.project
                                                                                            .current(
                                                                                                    r))
                                                            .toList())
                                            + "\n\nExpected\n"
                                            + f.expected()
                                            + "\n\nObserved\n"
                                            + f.observed()
                                            + "\n\nImpact\n"
                                            + f.impact()
                                            + "\n\nRemediation\n"
                                            + f.remediation()
                                            + "\n\nDeveloper response\n"
                                            + f.developer()
                                            + "\n\nRetests recorded: "
                                            + f.retests().size());
                    details.setCaretPosition(0);
                });
        reload.run();
        JPanel actions =
                row(
                        button(
                                "+ Finding",
                                () -> {
                                    editFinding(null);
                                    reload.run();
                                }),
                        button(
                                "Edit",
                                () ->
                                        with(
                                                items,
                                                f -> {
                                                    editFinding(f);
                                                    reload.run();
                                                })),
                        button(
                                "Retest & history",
                                () ->
                                        with(
                                                items,
                                                f -> {
                                                    retest(f);
                                                    reload.run();
                                                })),
                        button(
                                "Show on map",
                                () ->
                                        with(
                                                items,
                                                f -> {
                                                    RequestNode n =
                                                            tab.project.node(f.steps().get(0));
                                                    tab.locate(n, "Finding", f.id());
                                                    SwingUtilities.getWindowAncestor(items)
                                                            .dispose();
                                                })),
                        button(
                                "Remove",
                                () ->
                                        with(
                                                items,
                                                f -> {
                                                    if (yes(
                                                            items,
                                                            "Remove this finding and its retest"
                                                                    + " history?")) {
                                                        tab.change(
                                                                "Remove finding · " + f.reference(),
                                                                () ->
                                                                        tab.project.findings.remove(
                                                                                f));
                                                        reload.run();
                                                    }
                                                })));
        Ui.show(
                owner(),
                "Engagement findings",
                panel(new JScrollPane(details), panel(new JScrollPane(items), actions, null), null),
                820,
                640);
    }

    void retest(Finding f) {
        retest(f, null);
    }

    void retest(Finding f, String selectedLabel) {
        Assessment a = tab.project;
        List<Evidence> all =
                a.nodes.stream()
                        .filter(n -> f.steps().contains(n.id))
                        .flatMap(n -> n.evidence.stream())
                        .toList();
        List<Evidence> initial = all.stream().filter(e -> f.evidence().contains(e.id())).toList();
        JList<Retest> history =
                list(t -> t.date() + " · " + t.build() + " · " + t.status() + " · " + t.reviewer());
        history.setVisibleRowCount(3);
        JTextArea notes = read("");
        notes.setRows(3);
        JPanel left = new JPanel(new BorderLayout()), right = new JPanel(new BorderLayout());
        JSplitPane pair = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        pair.setResizeWeight(.5);
        pair.setDividerLocation(470);
        preview(left, "Initial · " + f.date() + " · " + f.build(), initial);
        preview(right, "Retest", List.of());
        List<Retest> reverse = new ArrayList<>(f.retests());
        Collections.reverse(reverse);
        history.addListSelectionListener(
                e -> {
                    Retest t = history.getSelectedValue();
                    notes.setText(t == null ? "" : t.outcome() + " · " + t.notes());
                    notes.setCaretPosition(0);
                    preview(
                            right,
                            t == null ? "Retest" : "Retest · " + t.status(),
                            retestEvidence(all, t));
                });
        fill(history, reverse);
        if (selectedLabel != null)
            for (int i = 0; i < reverse.size(); i++) {
                Retest t = reverse.get(i);
                if (selectedLabel.equals(
                        f.reference()
                                + " · "
                                + t.date()
                                + " · "
                                + t.build()
                                + " · "
                                + t.status())) {
                    history.setSelectedIndex(i);
                    history.ensureIndexIsVisible(i);
                    break;
                }
            }
        JButton add =
                button(
                        "+ Record retest",
                        () -> {
                            if (all.isEmpty()) {
                                error(
                                        history,
                                        "Attach evidence to a linked step before recording a"
                                                + " retest.");
                                return;
                            }
                            Form form = new Form();
                            var date = form.line("Date", LocalDate.now().toString());
                            var build = form.line("Build", a.build);
                            var reviewer = form.line("Reviewer", a.reviewer);
                            var status = form.choice("Status", STATUS, "Pending Retest");
                            var reviewed =
                                    form.select(
                                            "Reassessed rules",
                                            a.rules().stream()
                                                    .filter(r -> f.rules().contains(r.id()))
                                                    .toList(),
                                            r -> r.reference() + " · " + r.expected(),
                                            r -> false);
                            var resultField = form.choice("Rule outcome", OUTCOME, OUTCOME[0]);
                            var text = form.area("Verification notes", "");
                            var evidence =
                                    form.select(
                                            "Evidence · Ctrl / Shift",
                                            all,
                                            this::label,
                                            e -> false);
                            while (form.ok(history, "Record retest")) {
                                if (evidence.isSelectionEmpty()
                                        || date.getText().isBlank()
                                        || text.getText().isBlank()) {
                                    error(
                                            history,
                                            "Select evidence and include the date and verification"
                                                    + " notes.");
                                    continue;
                                }
                                try {
                                    checkDate(date.getText(), f.date());
                                } catch (IllegalArgumentException ex) {
                                    error(history, ex.getMessage());
                                    continue;
                                }
                                if (reviewed.isSelectionEmpty()
                                        && !value(resultField).equals(OUTCOME[0])) {
                                    error(history, "Select the reassessed rules first.");
                                    continue;
                                }
                                Retest result =
                                        new Retest(
                                                date.getText(),
                                                build.getText(),
                                                reviewer.getText(),
                                                value(status),
                                                text.getText(),
                                                evidence.getSelectedValuesList().stream()
                                                        .map(Evidence::id)
                                                        .toList(),
                                                reviewed.getSelectedValuesList().stream()
                                                        .map(Rule::id)
                                                        .toList(),
                                                value(resultField));
                                tab.change(
                                        "Retest · " + f.reference() + " · " + result.status(),
                                        () ->
                                                a.findings.set(
                                                        a.findings.indexOf(f),
                                                        f.withRetest(result)));
                                SwingUtilities.getWindowAncestor(history).dispose();
                                return;
                            }
                        });
        JPanel title =
                row(
                        add,
                        button(
                                "Compare",
                                () ->
                                        Comparison.choose(
                                                history,
                                                a,
                                                all,
                                                initial,
                                                retestEvidence(all, history.getSelectedValue()))),
                        new JLabel("Initial  ·  " + f.evidence().size() + " evidence items"),
                        new JLabel("History  ·  " + f.retests().size() + " retests"));
        JPanel comparison =
                panel(pair, panel(new JScrollPane(history), title, new JScrollPane(notes)), null);
        Ui.show(owner(), "Retest · " + f.reference(), comparison, 1000, 720);
    }

    static List<Evidence> retestEvidence(List<Evidence> all, Retest selected) {
        if (selected == null) return List.of();
        return all.stream().filter(v -> selected.evidence().contains(v.id())).toList();
    }

    private void preview(JPanel host, String caption, List<Evidence> values) {
        host.removeAll();
        host.setMinimumSize(new Dimension(150, 150));
        if (values.isEmpty())
            host.add(
                    new JLabel(
                            caption.startsWith("Initial")
                                    ? "No initial evidence linked"
                                    : "No retest selected",
                            SwingConstants.CENTER));
        else {
            JList<Evidence> items = list(this::label);
            items.setVisibleRowCount(2);
            JPanel preview = new JPanel(new BorderLayout());
            items.addListSelectionListener(
                    e -> {
                        Evidence item = items.getSelectedValue();
                        preview.removeAll();
                        if (item != null) preview.add(EvidenceView.view(tab.api, item));
                        preview.revalidate();
                        preview.repaint();
                    });
            fill(items, values);
            JLabel title = new JLabel(caption);
            title.putClientProperty("html.disable", true);
            host.add(panel(preview, panel(new JScrollPane(items), title, null), null));
        }
        host.revalidate();
        host.repaint();
    }

    void coverage() {
        Assessment a = tab.project;
        Set<String> categories = new LinkedHashSet<>(Arrays.asList(CATEGORIES));
        for (RequestNode n : a.nodes) for (Rule r : n.rules) categories.add(r.category());
        List<String> names = new ArrayList<>(categories);
        String[] columns = new String[names.size() + 1];
        columns[0] = "Business step";
        for (int i = 0; i < names.size(); i++) {
            String label = names.get(i);
            columns[i + 1] = label.startsWith("<") ? " " + label : label;
        }
        DefaultTableModel data =
                new DefaultTableModel(columns, 0) {
                    @Override
                    public boolean isCellEditable(int row, int col) {
                        return false;
                    }
                };
        for (RequestNode n : a.nodes) {
            Object[] row = new Object[columns.length];
            row[0] = n.title;
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                List<Rule> rules = n.rules.stream().filter(r -> name.equals(r.category())).toList();
                Coverage score = Assessment.coverage(rules);
                row[i + 1] =
                        rules.isEmpty()
                                ? "—"
                                : score.planned() == 0
                                        ? "N/A"
                                        : score.label() + (score.inProgress() > 0 ? " •" : "");
            }
            data.addRow(row);
        }
        JTable table = new JTable(data);
        table.setRowHeight(34);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        for (int i = 0; i < columns.length; i++)
            table.getColumnModel().getColumn(i).setPreferredWidth(i == 0 ? 235 : 155);
        table.setDefaultRenderer(
                Object.class,
                new DefaultTableCellRenderer() {
                    @Override
                    public Component getTableCellRendererComponent(
                            JTable t, Object v, boolean selected, boolean focus, int r, int c) {
                        putClientProperty("html.disable", true);
                        super.getTableCellRendererComponent(t, v, selected, focus, r, c);
                        setHorizontalAlignment(c == 0 ? LEFT : CENTER);
                        if (!selected) {
                            setBackground(t.getBackground());
                            String s = v.toString();
                            if (c != 0 && s.contains("/")) {
                                String[] counts = s.split("/");
                                Color tint =
                                        counts[0].equals(counts[1])
                                                ? new Color(13, 169, 116)
                                                : s.endsWith("•") || !counts[0].equals("0")
                                                        ? new Color(235, 167, 37)
                                                        : Color.GRAY;
                                Color base = t.getBackground();
                                setBackground(
                                        new Color(
                                                (base.getRed() * 3 + tint.getRed()) / 4,
                                                (base.getGreen() * 3 + tint.getGreen()) / 4,
                                                (base.getBlue() * 3 + tint.getBlue()) / 4));
                            }
                        }
                        return this;
                    }
                });
        JButton focus =
                button(
                        "Show selected step",
                        () -> {
                            if (table.getSelectedRow() < 0) return;
                            RequestNode n = a.nodes.get(table.getSelectedRow());
                            tab.locate(n, "Rule", "");
                            SwingUtilities.getWindowAncestor(table).dispose();
                        });
        Ui.show(
                owner(),
                "Coverage · review progress only",
                panel(
                        new JScrollPane(table),
                        row(
                                focus,
                                new JLabel(
                                        "Reviewed "
                                                + a.coverage().label()
                                                + "   ·   • in review    — unplanned    N/A"
                                                + " excluded")),
                        new JLabel(
                                "  Review completion is independent of the recorded security"
                                        + " outcome.  ")),
                920,
                500);
    }
}
