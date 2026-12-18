package burp;

import static burp.Assessment.*;
import static burp.Ui.*;

import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.editor.*;

import java.awt.*;
import java.nio.file.Path;
import java.util.List;

import javax.swing.*;
import javax.swing.event.*;

final class NodeDetailsPanel extends JPanel {
    final LogicMapperTab tab;
    private final JLabel heading = new JLabel();
    private final JTabbedPane tabs = new JTabbedPane();
    private final JTextArea notes = new JTextArea();
    private final JList<Rule> rules =
            Ui.list(r -> r.progress() + " · " + r.category() + " · " + r.reference());
    private final JList<Evidence> evidence = Ui.list(Evidence::toString);
    private final JList<Finding> findings =
            Ui.list(f -> f.reference() + " · " + f.status() + " · " + f.title());
    private final JButton revisionButton = button("New revision", this::revision);
    private final JTextArea ruleText = read(""), evidenceText = read(""), context = read("");
    private final HttpRequestEditor request;
    private final HttpResponseEditor response;
    private RequestNode node;
    private boolean loading;
    private final JPanel body = new JPanel(new CardLayout());

    NodeDetailsPanel(LogicMapperTab tab) {
        super(new BorderLayout());
        this.tab = tab;
        request = tab.api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        response = tab.api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
        heading.putClientProperty("html.disable", true);
        heading.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        context.setRows(5);
        tabs.setTabLayoutPolicy(JTabbedPane.WRAP_TAB_LAYOUT);
        tabs.addTab("Request", request.uiComponent());
        tabs.addTab("Response", response.uiComponent());
        tabs.addTab("Context", new JScrollPane(context));
        notes.setLineWrap(true);
        notes.setWrapStyleWord(true);
        notes.setMargin(new Insets(8, 8, 8, 8));
        notes.getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void insertUpdate(DocumentEvent e) {
                                sync();
                            }

                            public void removeUpdate(DocumentEvent e) {
                                sync();
                            }

                            public void changedUpdate(DocumentEvent e) {
                                sync();
                            }

                            private void sync() {
                                if (!loading && node != null)
                                    tab.noteChanged(node, notes.getText());
                            }
                        });
        tabs.addTab("Notes", new JScrollPane(notes));
        rules.addListSelectionListener(
                e -> {
                    Rule r = rules.getSelectedValue();
                    ruleText.setText(
                            r == null
                                    ? "Add the rules in your assessment plan."
                                    : r.reference()
                                            + "  ·  "
                                            + r.confidence()
                                            + "\n"
                                            + r.progress()
                                            + "  /  "
                                            + "Initial: "
                                            + r.outcome()
                                            + "\nCurrent: "
                                            + tab.project.current(r)
                                            + "\nFindings: "
                                            + String.join(
                                                    ", ",
                                                    tab.project.forRule(r.id()).stream()
                                                            .map(Finding::reference)
                                                            .toList())
                                            + "\n\nExpected\n"
                                            + r.expected()
                                            + "\n\nObserved\n"
                                            + r.observed());
                    ruleText.setCaretPosition(0);
                });
        tabs.addTab(
                "Rules",
                panel(
                        new JScrollPane(ruleText),
                        panel(
                                new JScrollPane(rules),
                                row(
                                        button("+ Rule", () -> rule(null)),
                                        button("Edit", () -> with(rules, this::rule)),
                                        button(
                                                "Remove",
                                                () ->
                                                        with(
                                                                rules,
                                                                r -> {
                                                                    if (!tab.project
                                                                            .forRule(r.id())
                                                                            .isEmpty()) {
                                                                        error(
                                                                                this,
                                                                                "Unlink this rule"
                                                                                    + " from its"
                                                                                    + " findings"
                                                                                    + " first.");
                                                                        return;
                                                                    }
                                                                    int index =
                                                                            rules
                                                                                    .getSelectedIndex();
                                                                    if (yes(
                                                                            this,
                                                                            "Remove this"
                                                                                + " requirement?"))
                                                                        tab.change(
                                                                                "Remove rule · "
                                                                                        + r
                                                                                                .reference(),
                                                                                List.of(node.id),
                                                                                () ->
                                                                                        node.rules
                                                                                                .remove(
                                                                                                        index));
                                                                }))),
                                null),
                        null));
        evidence.addListSelectionListener(
                e -> {
                    Evidence v = evidence.getSelectedValue();
                    updateRevisionButton(v);
                    evidenceText.setText(
                            v == null
                                    ? ""
                                    : v
                                            + "\n\nID\n"
                                            + v.id()
                                            + "\n\nSnapshot SHA-256\n"
                                            + v.sha256()
                                            + Comparison.annotationText(tab.project, v));
                    evidenceText.setCaretPosition(0);
                });
        JPanel tools = new JPanel(new GridLayout(0, 2, 4, 4));
        tools.add(
                button(
                        "View",
                        () ->
                                with(
                                        evidence,
                                        e ->
                                                Ui.show(
                                                        this,
                                                        "Evidence",
                                                        EvidenceView.view(tab.api, e),
                                                        850,
                                                        620))));
        tools.add(button("Attach file", this::attach));
        tools.add(revisionButton);
        tools.add(
                button(
                        "Compare",
                        () ->
                                Comparison.choose(
                                        this,
                                        tab.project,
                                        tab.project.evidence().toList(),
                                        evidence.getSelectedValuesList(),
                                        List.of())));
        tools.add(button("Annotate", () -> with(evidence, e -> Comparison.annotate(this, tab, e))));
        tools.add(
                button(
                        "Verify SHA-256",
                        () ->
                                with(
                                        evidence,
                                        e ->
                                                tab.runIO(
                                                        () -> {
                                                            e.verify();
                                                            return true;
                                                        },
                                                        ok ->
                                                                JOptionPane.showMessageDialog(
                                                                        this,
                                                                        "Snapshot checksum"
                                                                                + " matches.")))));
        tabs.addTab(
                "Evidence",
                panel(
                        new JScrollPane(evidenceText),
                        panel(new JScrollPane(evidence), tools, null),
                        null));
        tabs.addTab(
                "Findings",
                panel(
                        new JScrollPane(findings),
                        row(
                                button("+ Finding", () -> tab.review.editFinding(null)),
                                button("Edit", () -> with(findings, tab.review::editFinding)),
                                button("Retest", () -> with(findings, tab.review::retest))),
                        null));
        JPanel title = new JPanel(new BorderLayout());
        title.add(heading);
        title.add(button("Edit step", () -> edit(node)), BorderLayout.EAST);
        body.add(panel(tabs, title, null), "step");
        body.add(
                new JLabel("Select a step to review its evidence", SwingConstants.CENTER), "empty");
        add(body);
    }

    void notes() {
        tabs.setSelectedIndex(3);
        notes.requestFocusInWindow();
    }

    void reveal(String type, String key) {
        switch (type) {
            case "Rule" -> {
                tabs.setSelectedIndex(4);
                selectId(rules, key, Rule::id);
            }
            case "Evidence" -> {
                tabs.setSelectedIndex(5);
                selectId(evidence, key, Evidence::id);
            }
            case "Finding", "Retest" -> {
                tabs.setSelectedIndex(6);
                selectId(findings, key, Finding::id);
            }
            case "Note" -> tabs.setSelectedIndex(3);
            default -> tabs.setSelectedIndex(2);
        }
    }

    void showRules() {
        tabs.setSelectedIndex(4);
    }

    private void updateRevisionButton(Evidence selected) {
        boolean mock = node != null && node.original() == null;
        revisionButton.setText(mock ? "New mock HTTP" : "New revision");
        revisionButton.setEnabled(mock || (selected != null && selected.http()));
    }

    void showNode(RequestNode n) {
        loading = true;
        try {
            RequestNode previous = node;
            boolean same = n != null && previous != null && n.id.equals(previous.id);
            Evidence selectedEvidence = same ? evidence.getSelectedValue() : null;
            Finding selectedFinding = same ? findings.getSelectedValue() : null;
            int ruleIndex = same ? rules.getSelectedIndex() : -1;
            node = n;
            ((CardLayout) body.getLayout()).show(body, n == null ? "empty" : "step");
            notes.setText(n == null ? "" : n.notes);
            fill(rules, n == null ? List.of() : n.rules);
            fill(evidence, n == null ? List.of() : n.evidence);
            fill(findings, n == null ? List.of() : tab.project.linked(n));
            if (ruleIndex >= 0 && !node.rules.isEmpty())
                rules.setSelectedIndex(Math.min(ruleIndex, node.rules.size() - 1));
            if (selectedEvidence != null) selectId(evidence, selectedEvidence.id(), Evidence::id);
            if (selectedFinding != null) selectId(findings, selectedFinding.id(), Finding::id);
            updateRevisionButton(evidence.getSelectedValue());
            if (n == null) {
                heading.setText("");
                context.setText("");
                return;
            }
            heading.setText(n.title);
            context.setText(
                    "Role\n"
                            + display(n.role)
                            + "\n\nIdentity alias\n"
                            + display(n.alias)
                            + "\n\nEnvironment\n"
                            + display(n.environment)
                            + "\n\nBusiness state\n"
                            + display(n.before)
                            + " → "
                            + display(n.after)
                            + "\n\nConfidence\n"
                            + n.confidence
                            + "\n\nEvidence\n"
                            + n.evidence.size()
                            + (n.evidence.size() == 1 ? " item" : " items"));
            context.setCaretPosition(0);
            Evidence original = n.original();
            if (!same && tabs.getSelectedIndex() <= 3)
                tabs.setSelectedIndex(original == null ? 2 : 0);
            tabs.setEnabledAt(0, original != null);
            tabs.setEnabledAt(1, original != null && original.response() != null);
            if (!tabs.isEnabledAt(tabs.getSelectedIndex())) tabs.setSelectedIndex(2);
            if (original != null) {
                try {
                    HttpRequestResponse pair = original.message();
                    request.setRequest(pair.request());
                    if (pair.response() != null) response.setResponse(pair.response());
                } catch (Exception ex) {
                    tabs.setEnabledAt(0, false);
                    tabs.setEnabledAt(1, false);
                    tabs.setSelectedIndex(5);
                    evidenceText.setText(
                            "Burp could not parse this snapshot. Use View to inspect the recorded"
                                    + " bytes.");
                }
            }
        } finally {
            loading = false;
        }
    }

    private static String display(String s) {
        return s.isBlank() ? "—" : s;
    }

    void edit(RequestNode n) {
        Form form = new Form();
        var title = form.line("Step name", n.title);
        var role =
                form.choice(
                        "Actor / role",
                        new String[] {
                            "",
                            "Employee",
                            "Manager",
                            "Administrator",
                            "External service",
                            "Background worker",
                            "Anonymous",
                            "Auditor"
                        },
                        n.role,
                        true);
        var alias = form.line("Identity alias", n.alias);
        var env = form.line("Environment", n.environment);
        var before = form.line("State before", n.before);
        var after = form.line("State after", n.after);
        var certainty = form.choice("Confidence", CONFIDENCE, n.confidence);
        var text = form.area("Private notes", n.notes);
        if (form.ok(this, "Step & security context")) {
            if (title.getText().isBlank()) {
                error(this, "Enter a step name.");
                return;
            }
            tab.change(
                    "Edit step · " + title.getText(),
                    List.of(n.id),
                    () -> {
                        n.title = title.getText();
                        n.role = value(role);
                        n.alias = alias.getText();
                        n.environment = env.getText();
                        n.before = before.getText();
                        n.after = after.getText();
                        n.confidence = value(certainty);
                        n.notes = text.getText();
                    });
        }
    }

    private void rule(Rule old) {
        Form f = new Form();
        Rule r =
                old == null
                        ? new Rule(
                                "", "Business logic", "", "", REVIEW[0], OUTCOME[0], "Documented")
                        : old;
        var ref = f.line("Rule ID / ASVS / WSTG", r.reference());
        var category = f.choice("Category", CATEGORIES, r.category(), true);
        var expected = f.area("Expected", r.expected());
        var observed = f.area("Observed", r.observed());
        var progress = f.choice("Review", REVIEW, r.progress());
        var outcome = f.choice("Result", OUTCOME, r.outcome());
        var confidence = f.choice("Confidence", CONFIDENCE, r.confidence());
        while (f.ok(this, "Security requirement")) {
            if (value(category).isBlank() || expected.getText().isBlank()) {
                error(this, "Category and expected behavior are required.");
                continue;
            }
            Rule next =
                    new Rule(
                            ref.getText(),
                            value(category),
                            expected.getText(),
                            observed.getText(),
                            value(progress),
                            value(outcome),
                            value(confidence),
                            r.id());
            int index = old == null ? node.rules.size() : rules.getSelectedIndex();
            tab.change(
                    "Update rule · " + next.reference(),
                    List.of(node.id),
                    () -> {
                        if (old == null) node.rules.add(next);
                        else node.rules.set(index, next);
                    });
            rules.setSelectedIndex(index);
            return;
        }
    }

    private void attach() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Attach local evidence · up to 8 MiB");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path p = chooser.getSelectedFile().toPath();
        tab.runIO(
                () ->
                        Evidence.create(
                                "Attachment",
                                p.getFileName().toString(),
                                "",
                                0,
                                false,
                                ProjectStore.read(p, 8 * 1024 * 1024),
                                null),
                this::append);
    }

    private void append(Evidence item) {
        tab.change(
                "Add " + item.kind() + " · " + node.title,
                List.of(node.id),
                () -> node.evidence.add(item));
        evidence.setSelectedValue(item, true);
    }

    private void revision() {
        Evidence selected = evidence.getSelectedValue();
        boolean mock = node.original() == null;
        if (!mock && (selected == null || !selected.http())) return;
        try {
            HttpRequestEditor req = tab.api.userInterface().createHttpRequestEditor();
            HttpResponseEditor res = tab.api.userInterface().createHttpResponseEditor();
            HttpRequestResponse source =
                    mock
                            ? HttpRequestResponse.httpRequestResponse(
                                    HttpRequest.httpRequestFromUrl("https://example.invalid/note"),
                                    null)
                            : selected.message();
            req.setRequest(source.request());
            if (source.response() != null) res.setResponse(source.response());
            JTabbedPane editor = new JTabbedPane();
            editor.addTab("Request", req.uiComponent());
            editor.addTab("Response", res.uiComponent());
            editor.setPreferredSize(new Dimension(620, 315));
            Form form = new Form();
            form.field("", editor);
            var note = form.line("Reason", "");
            while (form.ok(this, mock ? "Add mock HTTP evidence" : "Save separate revision")) {
                if (note.getText().isBlank()) {
                    error(this, "Describe this revision.");
                    continue;
                }
                var pair =
                        HttpRequestResponse.httpRequestResponse(
                                req.getRequest(),
                                source.response() == null && !res.isModified()
                                        ? null
                                        : res.getResponse());
                append(
                        Evidence.capture(
                                pair,
                                mock ? "Mock" : "Revision",
                                (mock ? "" : ("From " + selected.id() + " · ")) + note.getText()));
                return;
            }
        } catch (Exception ex) {
            error(this, "Cannot save an incomplete HTTP message.");
        }
    }
}
