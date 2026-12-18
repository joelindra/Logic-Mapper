package burp;

import static burp.Ui.*;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.HttpRequestResponse;

import java.awt.*;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

import javax.crypto.AEADBadTagException;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;

public class LogicMapperTab {
    final MontoyaApi api;
    Assessment project = new Assessment();
    String selection;
    boolean presentation, swim;
    final LogicMapperCanvas canvas;
    final NodeDetailsPanel details;
    final ReviewPanel review;
    private final JPanel main = new JPanel(new BorderLayout());
    private final JLabel info = new JLabel();
    private final JCheckBox lanes = new JCheckBox("Swimlanes"),
            autoLink = new JCheckBox("Auto-link", true);
    private final JButton privacy = button("Present", this::togglePresentation);
    private final JPanel editing;
    private final JSplitPane split;
    private int divider = -1;

    private record Edit(
            String label, Assessment all, Map<String, RequestNode> changed, String selected) {}

    final Workspace workspace;
    final JPanel navigation = new JPanel(new BorderLayout());
    final MiniMap mini;
    private int lastDivider;
    private boolean navigationWasVisible, inspectorWasVisible;
    private final Deque<Edit> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private final ExecutorService io =
            Executors.newSingleThreadExecutor(
                    r -> {
                        Thread t = new Thread(r, "LogicMapper-IO");
                        t.setDaemon(true);
                        return t;
                    });
    private final javax.swing.Timer autosave = new javax.swing.Timer(1600, e -> save(false));
    private ProjectStore store;
    private boolean modified, closed, busy, saving, saveFailed, switching;
    private long revision;
    private String lastNote;

    public LogicMapperTab(MontoyaApi api) {
        this.api = api;
        autosave.setRepeats(false);
        canvas = new LogicMapperCanvas(this);
        review = new ReviewPanel(this);
        details = new NodeDetailsPanel(this);
        JScrollPane scroll = new JScrollPane(canvas);
        mini = new MiniMap(canvas, scroll.getViewport());
        workspace = new Workspace(this);
        split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, scroll, details);
        split.setResizeWeight(.62);
        split.setOneTouchExpandable(true);
        split.setDividerLocation(720);
        details.setMinimumSize(new Dimension(250, 0));
        JButton file = new JButton("Project ▾");
        file.addActionListener(e -> fileMenu().show(file, 0, file.getHeight()));
        JButton layers = new JButton("Layers ▾");
        layers.addActionListener(
                e -> {
                    JPopupMenu menu = new JPopupMenu();
                    for (int i = 0; i < canvas.visible.length; i++) {
                        int j = i;
                        JCheckBoxMenuItem m =
                                new JCheckBoxMenuItem(
                                        LogicMapperCanvas.LAYERS[i], canvas.visible[i]);
                        m.addActionListener(
                                a -> {
                                    canvas.visible[j] = m.isSelected();
                                    canvas.repaint();
                                });
                        menu.add(m);
                    }
                    menu.show(layers, 0, layers.getHeight());
                });
        lanes.addActionListener(
                e -> {
                    swim = lanes.isSelected();
                    canvas.layoutMap();
                    if (selected() != null) canvas.focus(selected());
                });
        editing =
                row(
                        button(
                                "☰",
                                () -> {
                                    navigation.setVisible(!navigation.isVisible());
                                    main.revalidate();
                                }),
                        file,
                        button("Search", () -> workspace.search("All")),
                        button("Save", () -> save(true)),
                        button("+ Note", () -> note(null)),
                        autoLink,
                        button("Undo", () -> history(undo, redo)),
                        button("Redo", () -> history(redo, undo)),
                        button("Arrange", canvas::arrange),
                        button("Selection ▾", canvas::selectionMenu),
                        button("Inspector", this::toggleInspector));
        // Reserve space for three significant digits at the smallest supported Fit scale.
        JButton zoomLevel = button("0.000000%", () -> canvas.setZoom(1, null));
        zoomLevel.setToolTipText("Reset zoom to 100%");
        zoomLevel.setPreferredSize(zoomLevel.getPreferredSize());
        zoomLevel.setText(zoomLabel());
        canvas.addPropertyChangeListener("zoom", e -> zoomLevel.setText(zoomLabel()));
        JPanel view =
                row(
                        privacy,
                        button("Fit", canvas::fit),
                        button(
                                "Focus",
                                () -> {
                                    if (selected() != null) canvas.focus(selected());
                                }),
                        button(
                                "Minimap",
                                () -> {
                                    if (presentation) return;
                                    mini.setVisible(!navigation.isVisible() || !mini.isVisible());
                                    navigation.setVisible(true);
                                    main.revalidate();
                                }),
                        lanes,
                        layers,
                        button("−", () -> canvas.setZoom(canvas.getZoom() / 1.2, null)),
                        zoomLevel,
                        button("+", () -> canvas.setZoom(canvas.getZoom() * 1.2, null)));
        JPanel top = new JPanel(new BorderLayout());
        top.add(editing, BorderLayout.NORTH);
        top.add(view, BorderLayout.SOUTH);
        main.add(top, BorderLayout.NORTH);
        main.add(split, BorderLayout.CENTER);
        navigation.add(workspace.sidebar());
        navigation.add(mini, BorderLayout.SOUTH);
        main.add(navigation, BorderLayout.WEST);
        for (String shortcut : List.of("ctrl K", "meta K"))
            main.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                    .put(KeyStroke.getKeyStroke(shortcut), "find");
        main.getActionMap()
                .put(
                        "find",
                        new AbstractAction() {
                            public void actionPerformed(java.awt.event.ActionEvent e) {
                                if (!presentation) workspace.search("All");
                            }
                        });
        info.putClientProperty("html.disable", true);
        info.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 5));
        main.add(info, BorderLayout.SOUTH);
        main.addHierarchyListener(
                e -> {
                    if (main.isShowing() && divider == -1) {
                        divider = 0;
                        SwingUtilities.invokeLater(() -> split.setDividerLocation(.60));
                    }
                });
        refresh();
    }

    void manualLayout() {
        if (swim) lanes.doClick();
    }

    void toggleInspector() {
        if (split.getRightComponent() == null) {
            split.setRightComponent(details);
            split.setDividerSize(UIManager.getInt("SplitPane.dividerSize"));
            split.setDividerLocation(lastDivider > 0 ? lastDivider : split.getWidth() * 3 / 5);
        } else {
            lastDivider = split.getDividerLocation();
            split.setRightComponent(null);
            split.setDividerSize(0);
        }
    }

    private void showInspector() {
        if (split.getRightComponent() == null) toggleInspector();
        int width = split.getWidth();
        if (width > 0 && split.getDividerLocation() + split.getDividerSize() >= width - 8)
            split.setDividerLocation(.60);
    }

    void locate(RequestNode n, String type, String key) {
        if (n == null || presentation) return;
        canvas.multi.clear();
        canvas.expand(n);
        showInspector();
        select(n);
        details.reveal(type, key);
        canvas.focus(n);
    }

    private String zoomLabel() {
        double percent = canvas.getZoom() * 100;
        if (percent >= 10) return Math.round(percent) + "%";
        return BigDecimal.valueOf(percent).round(new MathContext(3)).stripTrailingZeros()
                        .toPlainString()
                + "%";
    }

    public Component getUiComponent() {
        return main;
    }

    private void action(JPopupMenu menu, String text, Runnable r) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> r.run());
        menu.add(item);
    }

    private JPopupMenu fileMenu() {
        JPopupMenu m = new JPopupMenu();
        action(m, "Engagement details…", () -> metadata(project, false));
        action(m, "New engagement…", () -> switchProject(() -> metadata(new Assessment(), true)));
        action(m, "Open encrypted project…", this::open);
        action(m, "Recover backup…", () -> switchProject(() -> chooseProject(true)));
        action(m, "Version history…", this::versions);
        action(m, "Save as encrypted project…", this::saveAs);
        action(m, "Import v1 JSON…", this::legacy);
        action(m, "Export JSON…", this::exportJson);
        action(m, "Open v2 / v3 JSON…", this::openJson);
        action(m, "Open fictional demo…", () -> switchProject(this::openDemo));
        m.addSeparator();
        action(
                m,
                "Clear map & findings",
                () -> {
                    if (yes(main, "Remove all steps, evidence and findings from this engagement?"))
                        change(
                                () -> {
                                    project.nodes.clear();
                                    project.findings.clear();
                                    project.annotations.clear();
                                    project.folded.clear();
                                    selection = null;
                                });
                });
        action(
                m,
                "Help",
                () ->
                        JOptionPane.showMessageDialog(
                                main,
                                "Send to Logic Mapper from Burp, or add a note.\n"
                                    + "Ctrl/Cmd + click then click a target to connect. Esc"
                                    + " cancels.\n"
                                    + "Double-click a step or line to edit. Shift + click a line to"
                                    + " remove it.\n"
                                    + "Dashed lines are assumptions. Swimlanes preserve your manual"
                                    + " layout.\n"
                                    + "Ctrl + wheel zooms. Space + drag pans. Ctrl/Cmd + K opens"
                                    + " search.\n"
                                    + "Shift + click steps or drag a selection box. Selection"
                                    + " groups, locks or bookmarks them.\n"
                                    + "Fit shows all steps. Arrange creates an undoable layout."
                                    + " Delete removes an unlinked step.\n"
                                    + "Save as .lmap to enable encrypted autosave and version"
                                    + " history. Save before unloading.\n"
                                    + "Present hides raw text in this tab only. Reports default to"
                                    + " anonymous summaries.",
                                "Logic Mapper v" + BurpExtender.VERSION,
                                JOptionPane.INFORMATION_MESSAGE));
        return m;
    }

    void openDemo() {
        install(ExampleProject.create(), null);
        if (!swim) lanes.doClick();
        select(project.nodes.get(1));
        details.showRules();
        canvas.fit();
    }

    private void metadata(Assessment a, boolean fresh) {
        Form f = new Form();
        var name = f.line("Engagement", a.name);
        var client = f.line("Client", a.client);
        var scope = f.area("Scope & limits", a.scope);
        var env = f.line("Environment", a.environment);
        var build = f.line("Build", a.build);
        var reviewer = f.line("Reviewer", a.reviewer);
        if (!f.ok(main, "Engagement details")) return;
        if (name.getText().isBlank()) {
            error(main, "Enter an engagement name.");
            return;
        }
        Runnable edit =
                () -> {
                    a.name = name.getText();
                    a.client = client.getText();
                    a.scope = scope.getText();
                    a.environment = env.getText();
                    a.build = build.getText();
                    a.reviewer = reviewer.getText();
                };
        if (fresh) {
            edit.run();
            install(a, null);
            dirty();
        } else change("Engagement details", edit);
    }

    private void togglePresentation() {
        presentation = !presentation;
        canvas.reset();
        select(null);
        editing.setVisible(!presentation);
        if (presentation) {
            navigationWasVisible = navigation.isVisible();
            inspectorWasVisible = split.getRightComponent() != null;
        }
        navigation.setVisible(!presentation && navigationWasVisible);
        canvas.multi.clear();
        if (presentation) {
            divider = split.getDividerLocation();
            split.setRightComponent(null);
            split.setDividerSize(0);
        } else if (inspectorWasVisible) {
            split.setRightComponent(details);
            split.setDividerSize(UIManager.getInt("SplitPane.dividerSize"));
            split.setDividerLocation(divider);
        }
        privacy.setText(presentation ? "Exit presentation" : "Present");
        status();
        main.revalidate();
        main.repaint();
    }

    RequestNode selected() {
        return project.node(selection);
    }

    void select(RequestNode n) {
        lastNote = null;
        selection = n == null ? null : n.id;
        details.showNode(n);
        canvas.repaint();
    }

    void refresh() {
        project.reindex();
        project.refreshCoverage();
        canvas.reset();
        canvas.layoutMap();
        select(selected());
        status();
    }

    private Edit captureEdit(String label, Collection<String> keys) {
        if (keys == null) return new Edit(label, project.copy(), null, selection);
        Map<String, RequestNode> copy = new HashMap<>();
        for (String key : keys) {
            RequestNode n = project.node(key);
            if (n != null) copy.put(key, n.copy());
        }
        return new Edit(label, null, copy, selection);
    }

    void checkpoint(String label, Collection<String> keys) {
        lastNote = null;
        undo.push(captureEdit(label, keys));
        if (undo.size() > 40) undo.removeLast();
        redo.clear();
        log(label);
    }

    void log(String label) {
        project.events.add(new Assessment.Event(java.time.Instant.now().toString(), label));
        if (project.events.size() > 1000) project.events.remove(0);
    }

    void change(Runnable update) {
        change("Edit assessment", null, update);
    }

    void change(String label, Runnable update) {
        change(label, null, update);
    }

    void change(String label, Collection<String> keys, Runnable update) {
        if (presentation || busy || closed) return;
        checkpoint(label, keys);
        update.run();
        markModified();
        refresh();
    }

    void noteChanged(RequestNode n, String value) {
        if (!n.id.equals(lastNote)) checkpoint("Edit notes · " + n.title, List.of(n.id));
        lastNote = n.id;
        boolean markerChanged = n.notes.isBlank() != value.isBlank();
        n.notes = value;
        dirty();
        if (markerChanged) canvas.repaintNote(n);
    }

    private void history(Deque<Edit> from, Deque<Edit> to) {
        if (from.isEmpty() || presentation) return;
        Edit e = from.pop();
        to.push(captureEdit(e.label, e.changed == null ? null : e.changed.keySet()));
        if (e.all != null) {
            e.all.events = new ArrayList<>(project.events);
            project = e.all;
        } else project.nodes.replaceAll(n -> e.changed.getOrDefault(n.id, n));
        selection = e.selected;
        log((from == undo ? "Undo · " : "Redo · ") + e.label);
        markModified();
        refresh();
    }

    List<String> historyLabels() {
        return undo.stream().map(Edit::label).toList();
    }

    void undoThrough(int index) {
        for (int i = 0; i <= index; i++) history(undo, redo);
    }

    void dirty() {
        boolean wasModified = modified;
        markModified();
        if (!wasModified) status();
    }

    private void markModified() {
        modified = true;
        revision++;
        scheduleSave();
    }

    private void scheduleSave() {
        if (modified && store != null && !closed && !saveFailed && !switching && !busy)
            autosave.restart();
    }

    void status() {
        String summary =
                project.nodes.size()
                        + (project.nodes.size() == 1 ? " step" : " steps")
                        + "    ·    Reviewed "
                        + project.coverage().label()
                        + "    ·    "
                        + project.findings.size()
                        + (project.findings.size() == 1 ? " finding" : " findings");
        String saved =
                store == null
                        ? "Save .lmap to enable autosave"
                        : saving
                                ? "Saving…"
                                : saveFailed
                                        ? "Save failed · autosave paused · Save or Save as"
                                        : modified ? "Unsaved changes" : "Saved · autosave on";
        info.setText(
                presentation
                        ? "Presentation    ·    " + summary
                        : project.name + "    /    " + summary + "    /    " + saved);
    }

    private void place(RequestNode n) {
        if (!project.nodes.isEmpty()) {
            RequestNode last = project.nodes.get(project.nodes.size() - 1);
            n.x = RequestNode.coordinate(last.x + LogicMapperCanvas.W + LogicMapperCanvas.GAP);
            n.y = last.y;
        }
        n.environment = project.environment;
        project.nodes.add(n);
        canvas.multi.clear();
        selection = n.id;
    }

    void note(Point p) {
        if (presentation || busy || closed) return;
        RequestNode n = new RequestNode();
        n.confidence = "Documented";
        change(
                "Add note",
                () -> {
                    place(n);
                    if (p != null && !swim) {
                        n.x = RequestNode.coordinate(Math.max(10L, (long) p.x - 110));
                        n.y = RequestNode.coordinate(Math.max(10L, (long) p.y - 60));
                    }
                });
        showInspector();
        canvas.focus(n);
        details.notes();
    }

    void delete(RequestNode n) {
        if (!project.linked(n).isEmpty()) {
            error(main, "Unlink this step from its findings first.");
            return;
        }
        if (!n.evidence.isEmpty() && !yes(main, "Remove this step and all its evidence?")) return;
        change("Remove step · " + n.title, () -> project.remove(n));
    }

    public void addRequest(HttpRequestResponse value) {
        addRequests(List.of(value));
    }

    public void addRequests(List<HttpRequestResponse> values) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> addRequests(values));
            return;
        }
        if (presentation || busy || closed) {
            error(main, "Finish the active operation or exit presentation first.");
            return;
        }
        if (values.isEmpty()) return;
        if (values.size() > 1) {
            runIO(() -> capture(values), this::append);
        } else {
            try {
                append(capture(values));
            } catch (Exception ex) {
                error(main, "Could not capture the selected message.");
            }
        }
    }

    static List<RequestNode> capture(List<HttpRequestResponse> values) {
        List<RequestNode> incoming = new ArrayList<>();
        for (HttpRequestResponse pair : values) {
            RequestNode n = new RequestNode();
            n.title = pair.request().method() + " " + pair.request().path().split("\\?", 2)[0];
            n.evidence.add(Evidence.capture(pair, "Original", "Captured from Burp"));
            incoming.add(n);
        }
        return incoming;
    }

    private void append(List<RequestNode> incoming) {
        change(
                "Add " + incoming.size() + " HTTP records",
                () -> {
                    for (RequestNode n : incoming) {
                        RequestNode prev =
                                project.nodes.isEmpty()
                                        ? null
                                        : project.nodes.get(project.nodes.size() - 1);
                        place(n);
                        if (autoLink.isSelected() && prev != null) prev.connect(n, "", "Assumed");
                    }
                });
        SwingUtilities.invokeLater(
                () -> {
                    if (selected() != null) canvas.focus(selected());
                });
    }

    // Swing modal dialogs keep dispatching timer events, even while a decision is pending.
    private void switchProject(Runnable transition) {
        switching = true;
        autosave.stop();
        try {
            if (!modified || yes(main, "Discard unsaved changes and switch engagements?"))
                transition.run();
        } finally {
            switching = false;
            scheduleSave();
        }
    }

    void install(Assessment a, ProjectStore next) {
        autosave.stop();
        if (store != null) io.execute(store::destroy);
        project = a;
        store = next;
        revision++;
        modified = false;
        saving = false;
        saveFailed = false;
        undo.clear();
        redo.clear();
        selection = null;
        swim = false;
        lanes.setSelected(false);
        Arrays.fill(canvas.visible, true);
        canvas.multi.clear();
        canvas.resetProjectZoom();
        refresh();
        if (project.nodes.isEmpty()) canvas.scrollRectToVisible(new Rectangle(0, 0, 1, 1));
        else canvas.fit();
    }

    Path choose(String title, String ext, boolean save) {
        JFileChooser c = new JFileChooser();
        c.setDialogTitle(title);
        c.setFileFilter(new FileNameExtensionFilter(ext.toUpperCase(Locale.ROOT) + " files", ext));
        int r = save ? c.showSaveDialog(main) : c.showOpenDialog(main);
        if (r != JFileChooser.APPROVE_OPTION) return null;
        Path path = c.getSelectedFile().toPath();
        if (save && !path.toString().toLowerCase(Locale.ROOT).endsWith("." + ext))
            path = Path.of(path + "." + ext);
        if (save && Files.exists(path) && !yes(main, "Replace the selected file?")) return null;
        return path;
    }

    private char[] pass(boolean confirm) {
        Form f = new Form();
        JPasswordField a = new JPasswordField(25), b = new JPasswordField(25);
        f.field("Passphrase", a);
        if (confirm) f.field("Repeat", b);
        if (!f.ok(main, confirm ? "Encrypt project · keep the passphrase safe" : "Unlock project"))
            return null;
        char[] p = a.getPassword(), second = b.getPassword();
        boolean valid = !confirm || (p.length >= 12 && Arrays.equals(p, second));
        Arrays.fill(second, '\0');
        a.setText("");
        b.setText("");
        if (valid) return p;
        Arrays.fill(p, '\0');
        error(main, "Use at least 12 characters and enter the same passphrase twice.");
        return null;
    }

    private void open() {
        switchProject(() -> chooseProject(false));
    }

    private void chooseProject(boolean recovery) {
        Path path = choose(recovery ? "Recover from .lmap.history" : "Open project", "lmap", false);
        if (path == null) return;
        char[] password = pass(false);
        if (password != null)
            runIO(
                    () -> ProjectStore.open(path, password),
                    result -> {
                        if (recovery || path.getParent().toString().endsWith(".lmap.history")) {
                            result.store().destroy();
                            install(result.assessment(), null);
                            project.snapshotName = "";
                            dirty();
                            JOptionPane.showMessageDialog(
                                    main, "Recovered in memory. Save a separate encrypted copy.");
                        } else install(result.assessment(), result.store());
                    });
    }

    void versions() {
        if (store == null) {
            JOptionPane.showMessageDialog(main, "Save an encrypted .lmap first.");
            return;
        }
        workspace.versions(store);
    }

    private void saveAs() {
        Path path = choose("Save encrypted engagement", "lmap", true);
        if (path == null) return;
        if (path.getParent().toString().endsWith(".lmap.history")) {
            error(main, "Choose a location outside the backup folder.");
            return;
        }
        char[] password = pass(true);
        if (password == null) return;
        Assessment snapshot = project.copy();
        runIO(
                () -> {
                    ProjectStore next = ProjectStore.create(path, password);
                    try {
                        next.save(snapshot);
                        return next;
                    } catch (Exception ex) {
                        next.destroy();
                        throw ex;
                    }
                },
                next -> {
                    if (store != null) io.execute(store::destroy);
                    store = next;
                    modified = false;
                    saveFailed = false;
                    status();
                });
    }

    private void save(boolean manual) {
        if (closed || busy || switching || (!manual && (saveFailed || !modified))) return;
        if (store == null) {
            if (manual) saveAs();
            return;
        }
        if (saving) {
            scheduleSave();
            return;
        }
        autosave.stop();
        saving = true;
        status();
        ProjectStore dest = store;
        long saved = revision;
        // A clean manual save only checks the file. It must not rotate automatic backups.
        Assessment snapshot = modified ? project.copy() : null;
        io.execute(
                () -> {
                    Exception failure = null;
                    try {
                        if (snapshot == null) dest.checkCurrent();
                        else dest.save(snapshot);
                    } catch (Exception e) {
                        failure = e;
                    }
                    Exception result = failure;
                    SwingUtilities.invokeLater(
                            () -> {
                                if (dest != store || closed) return;
                                saving = false;
                                saveFailed = result != null;
                                if (result != null) {
                                    modified = true;
                                    autosave.stop();
                                    problem(result);
                                } else if (revision == saved) modified = false;
                                status();
                            });
                });
    }

    private void legacy() {
        Path p = choose("Import v1 JSON", "json", false);
        if (p == null) return;
        runIO(
                () ->
                        ProjectStore.legacy(
                                new String(
                                        ProjectStore.read(p, ProjectStore.LIMIT),
                                        StandardCharsets.UTF_8)),
                a -> {
                    int choice =
                            JOptionPane.showOptionDialog(
                                    main,
                                    "Imported requests are reconstructed from v1 fields.",
                                    "Import validated map",
                                    JOptionPane.DEFAULT_OPTION,
                                    JOptionPane.QUESTION_MESSAGE,
                                    null,
                                    new Object[] {
                                        "Open as separate project", "Append to current", "Cancel"
                                    },
                                    "Cancel");
                    if (choice == 0)
                        switchProject(
                                () -> {
                                    install(a, null);
                                    dirty();
                                });
                    if (choice == 1)
                        change(
                                () -> {
                                    int y =
                                            project.nodes.stream()
                                                    .mapToInt(n -> n.y + 200)
                                                    .max()
                                                    .orElse(0);
                                    for (RequestNode n : a.nodes)
                                        n.y = RequestNode.coordinate(n.y + y);
                                    project.nodes.addAll(a.nodes);
                                });
                });
    }

    private void openJson() {
        switchProject(this::chooseJson);
    }

    private void chooseJson() {
        Path p = choose("Open full v2 / v3 JSON", "json", false);
        if (p == null) return;
        runIO(
                () -> ProjectStore.parse(ProjectStore.read(p, ProjectStore.LIMIT)),
                a -> {
                    install(a, null);
                    dirty();
                });
    }

    void report() {
        ReportBuilder.open(this);
    }

    private void exportJson() {
        int mode =
                JOptionPane.showOptionDialog(
                        main,
                        "Full project contains unencrypted HTTP messages, secrets, notes"
                                + " and attachments.",
                        "Export",
                        JOptionPane.DEFAULT_OPTION,
                        JOptionPane.WARNING_MESSAGE,
                        null,
                        new Object[] {"Anonymous summary", "Full private JSON", "Cancel"},
                        "Anonymous summary");
        if (mode != 0 && mode != 1) return;
        Path path = choose("Export", "json", true);
        if (path == null) return;
        Assessment a = project.copy();
        runIO(
                () -> {
                    String content = mode == 0 ? Report.summary(a) : ProjectStore.JSON.toJson(a);
                    byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
                    if (bytes.length > ProjectStore.LIMIT)
                        throw new java.io.IOException("Export exceeds 128 MiB");
                    ProjectStore.atomic(path, bytes);
                    return true;
                },
                ok -> JOptionPane.showMessageDialog(main, "Export complete."));
    }

    private void problem(Throwable cause) {
        String message =
                cause instanceof AEADBadTagException
                        ? "Incorrect passphrase or changed file."
                        : cause instanceof java.io.IOException
                                        || cause.getClass() == IllegalArgumentException.class
                                ? cause.getMessage()
                                : "Invalid data or operation failed ("
                                        + cause.getClass().getSimpleName()
                                        + ").";
        error(
                main,
                presentation ? "Save failed. Exit presentation and check your project." : message);
    }

    <T> void runIO(Callable<T> task, Consumer<T> success) {
        busy = true;
        autosave.stop();
        JDialog progress =
                new JDialog(
                        SwingUtilities.getWindowAncestor(main),
                        "Logic Mapper",
                        Dialog.ModalityType.APPLICATION_MODAL);
        progress.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        progress.add(new JLabel("   Processing local data…   ", SwingConstants.CENTER));
        progress.setSize(300, 96);
        progress.setLocationRelativeTo(main);
        Future<T> result = io.submit(task);
        io.execute(() -> SwingUtilities.invokeLater(progress::dispose));
        progress.setVisible(true);
        busy = false;
        try {
            if (!closed) success.accept(result.get());
        } catch (Exception e) {
            problem(e instanceof ExecutionException ? e.getCause() : e);
        }
        scheduleSave();
    }

    public void shutdown() {
        Runnable close =
                () -> {
                    if (closed) return;
                    closed = true;
                    autosave.stop();
                    ProjectStore dest = store;
                    if (dest != null) {
                        Assessment snapshot = project.copy();
                        boolean flush = modified && !saveFailed;
                        io.execute(
                                () -> {
                                    try {
                                        if (flush) dest.save(snapshot);
                                    } catch (Exception ex) {
                                        api.logging().logToError("Logic Mapper final save failed.");
                                    } finally {
                                        dest.destroy();
                                    }
                                });
                    }
                    io.shutdown();
                };
        // Burp may unload us off the EDT. Wait for both the snapshot and the queued file write
        // before returning, without depending on a completion event from the Swing thread.
        FutureTask<Void> prepare = new FutureTask<>(close, null);
        if (SwingUtilities.isEventDispatchThread()) prepare.run();
        else SwingUtilities.invokeLater(prepare);
        try {
            prepare.get(5, TimeUnit.SECONDS);
            if (!io.awaitTermination(10, TimeUnit.SECONDS))
                api.logging().logToError("Logic Mapper is still saving during unload.");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ex) {
            api.logging().logToError("Logic Mapper could not confirm shutdown.");
        }
    }
}
