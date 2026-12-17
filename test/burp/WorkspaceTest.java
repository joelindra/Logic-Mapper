package burp;

import static org.junit.jupiter.api.Assertions.*;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.HttpRequestResponse;

import org.junit.jupiter.api.Test;

import java.awt.*;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.nio.file.*;

import javax.imageio.ImageIO;
import javax.swing.*;

class WorkspaceTest {
    // Fake only UI interfaces. No Burp instance, network or real HTTP data is required.
    static Object mock(Class<?> type) {
        return Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[] {type},
                (p, m, args) -> {
                    Class<?> result = m.getReturnType();
                    if (m.getName().equals("path")) return "/review?private=1";
                    if (m.getName().equals("method")) return "GET";
                    if (m.getName().equals("host")) return "example.invalid";
                    if (m.getName().equals("port")) return 443;
                    if (m.getName().equals("getBytes")) return new byte[] {0, 1, 2, 3};
                    if (Component.class.isAssignableFrom(result)) return new JPanel();
                    if (result.isInterface()) return mock(result);
                    if (result == boolean.class) return false;
                    return null;
                });
    }

    @Test
    void capturePreservesBytesButNotQueryInTitle() {
        var pair = (HttpRequestResponse) mock(HttpRequestResponse.class);
        var steps = LogicMapperTab.capture(java.util.List.of(pair, pair));
        assertEquals(2, steps.size());
        assertNotEquals(steps.get(0).id, steps.get(1).id);
        assertEquals("GET /review", steps.get(0).title);
        assertArrayEquals(new byte[] {0, 1, 2, 3}, steps.get(0).original().bytes());
        steps.get(0).original().verify();
    }

    static JButton find(Container c, String label) {
        for (Component child : c.getComponents()) {
            if (child instanceof JButton b && label.equals(b.getText())) return b;
            if (child instanceof Container nested) {
                JButton match = find(nested, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void layout(Container parent) {
        parent.doLayout();
        for (Component c : parent.getComponents())
            if (c instanceof Container nested) layout(nested);
    }

    static BufferedImage paint(Component root, int w, int h) {
        root.setSize(w, h);
        layout((Container) root);
        BufferedImage snapshot = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = snapshot.createGraphics();
        root.printAll(g);
        g.dispose();
        return snapshot;
    }

    @Test
    void fictionalDemoFitsTheDocumentationPreview() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    try {
                        Component root = tab.getUiComponent();
                        paint(root, 1480, 760);
                        tab.openDemo();
                        assertEquals(3, tab.canvas.positions.size());
                        BufferedImage preview = paint(root, 1480, 760);
                        double zoom = tab.canvas.getZoom();
                        Rectangle view = tab.canvas.getVisibleRect();
                        for (Point p : tab.canvas.positions.values())
                            assertTrue(
                                    view.contains(
                                            p.x * zoom,
                                            p.y * zoom,
                                            LogicMapperCanvas.W * zoom,
                                            LogicMapperCanvas.H * zoom));
                        if (Boolean.getBoolean("preview"))
                            ImageIO.write(
                                    preview, "png", Path.of("target/demo-workspace.png").toFile());
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    } finally {
                        tab.shutdown();
                    }
                });
    }

    @Test
    void zoomLabelFollowsButtonsWheelLimitsAndReset() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    try {
                        JPanel root = (JPanel) tab.getUiComponent();
                        JButton level = find(root, "100%");
                        assertNotNull(level);
                        find(root, "+").doClick(0);
                        assertEquals("120%", level.getText());
                        level.doClick(0);
                        assertEquals("100%", level.getText());
                        assertEquals(1.0, tab.canvas.getZoom());
                        find(root, "−").doClick(0);
                        assertEquals("83%", level.getText());
                        level.doClick(0);
                        tab.canvas.dispatchEvent(
                                new MouseWheelEvent(
                                        tab.canvas,
                                        MouseWheelEvent.MOUSE_WHEEL,
                                        0,
                                        MouseWheelEvent.CTRL_DOWN_MASK,
                                        10,
                                        10,
                                        0,
                                        false,
                                        MouseWheelEvent.WHEEL_UNIT_SCROLL,
                                        1,
                                        -1));
                        assertEquals("112%", level.getText());
                        tab.canvas.setZoom(3, null);
                        assertEquals("250%", level.getText());
                        tab.canvas.setZoom(.1, null);
                        assertEquals("30%", level.getText());
                        tab.canvas.setZoom(.7, new Point());
                        assertEquals("70%", level.getText());
                        tab.canvas.resetProjectZoom();
                        assertEquals("100%", level.getText());
                    } finally {
                        tab.shutdown();
                    }
                });
    }

    @Test
    void unloadingBeforeTimerFiresPersistsLatestNotes(@org.junit.jupiter.api.io.TempDir Path dir)
            throws Exception {
        Path path = dir.resolve("pending.lmap");
        String password = "fictional example only";
        ProjectStore store = ProjectStore.create(path, password.toCharArray());
        Assessment a = ExampleProject.create();
        store.save(a);
        var current = new java.util.concurrent.atomic.AtomicReference<LogicMapperTab>();
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    current.set(tab);
                    tab.install(a, store);
                    tab.noteChanged(a.nodes.get(0), "Last edit before unload");
                });
        current.get().shutdown();
        var reopened = ProjectStore.open(path, password.toCharArray());
        assertEquals("Last edit before unload", reopened.assessment().nodes.get(0).notes);
        reopened.store().destroy();
    }

    @Test
    void consecutiveZoomEventsKeepCursorOverTheSamePointAndFocusNewSteps() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    try {
                        LogicMapperCanvas canvas = tab.canvas;
                        JViewport viewport = (JViewport) canvas.getParent();
                        viewport.setSize(400, 280);
                        viewport.doLayout();
                        viewport.setViewPosition(new Point(210, 110));
                        for (double scale : new double[] {1.2, 1.8, 1.0}) {
                            Point cursor = viewport.getViewPosition();
                            cursor.translate(90, 90);
                            canvas.setZoom(scale, cursor);
                            Point after = viewport.getViewPosition();
                            assertEquals(300 * scale, after.x + 90, 1);
                            assertEquals(200 * scale, after.y + 90, 1);
                        }
                        for (int i = 0; i < 6; i++) tab.note(null);
                        RequestNode last = tab.selected();
                        assertTrue(
                                viewport.getViewRect()
                                        .contains(
                                                new Rectangle(
                                                        last.x,
                                                        last.y,
                                                        LogicMapperCanvas.W,
                                                        LogicMapperCanvas.H)));
                    } finally {
                        tab.shutdown();
                    }
                });
    }

    @Test
    void reciprocalLinksAreSelectableInBothDirectionsAtMinimumZoom() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    try {
                        tab.note(null);
                        RequestNode first = tab.selected();
                        tab.note(null);
                        RequestNode second = tab.selected();
                        first.connect(second, "forward", "Observed");
                        second.connect(first, "back", "Observed");
                        tab.canvas.setZoom(.3, null);
                        int x = first.x + LogicMapperCanvas.W + LogicMapperCanvas.GAP / 2;
                        int y = first.y + LogicMapperCanvas.H / 2;
                        assertSame(first, tab.canvas.edge(new Point(x, y + 12)).from());
                        assertSame(second, tab.canvas.edge(new Point(x, y - 12)).from());
                    } finally {
                        tab.shutdown();
                    }
                });
    }

    private static JList<?> evidenceList(Container parent) {
        for (Component c : parent.getComponents()) {
            if (c instanceof JList<?> list
                    && list.getModel().getSize() > 0
                    && list.getModel().getElementAt(0) instanceof Evidence) return list;
            if (c instanceof Container child) {
                JList<?> match = evidenceList(child);
                if (match != null) return match;
            }
        }
        return null;
    }

    @Test
    void evidenceSelectionSurvivesRefreshAndUndo() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    try {
                        tab.project = ExampleProject.create();
                        tab.selection = tab.project.nodes.get(2).id;
                        tab.refresh();
                        JList<?> list = evidenceList(tab.details);
                        assertNotNull(list);
                        list.setSelectedIndex(1);
                        Object selected = list.getSelectedValue();
                        tab.change(() -> tab.selected().role = "Reviewer");
                        assertEquals(selected, list.getSelectedValue());
                        find((JPanel) tab.getUiComponent(), "Undo").doClick(0);
                        assertEquals(selected, list.getSelectedValue());
                        tab.select(tab.project.nodes.get(0));
                        assertTrue(list.isSelectionEmpty());
                    } finally {
                        tab.shutdown();
                    }
                });
    }

    @Test
    void narrowToolbarsKeepWrappedControlsVisible() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    JPanel row =
                            Ui.row(
                                    new JButton("Coverage"),
                                    new JButton("Findings"),
                                    new JButton("Report"));
                    JPanel panel = Ui.panel(new JPanel(), row, null);
                    paint(panel, 145, 250);
                    for (Component c : row.getComponents())
                        assertTrue(row.getHeight() >= c.getY() + c.getHeight());
                });
    }

    @Test
    void canvasUndoSwimlanesAndPresentation() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    try {
                        JPanel root = (JPanel) tab.getUiComponent();
                        tab.note(null);
                        assertEquals(1, tab.project.nodes.size());
                        find(root, "Undo").doClick();
                        assertTrue(tab.project.nodes.isEmpty());
                        find(root, "Redo").doClick();
                        assertEquals(1, tab.project.nodes.size());
                        tab.project = AssessmentTest.fixture();
                        tab.selection = tab.project.nodes.get(1).id;
                        tab.swim = true;
                        tab.refresh();
                        assertEquals(tab.project.nodes.get(1), tab.canvas.hit(new Point(410, 280)));
                        BufferedImage normal = paint(root, 1300, 720);
                        find(root, "Present").doClick();
                        assertTrue(tab.presentation);
                        assertFalse(SwingUtilities.isDescendingFrom(tab.details, root));
                        BufferedImage anon = paint(root, 1300, 720);
                        tab.project.nodes.get(0).title = "other sensitive title";
                        tab.project.nodes.get(1).alias = "private";
                        tab.project.nodes.get(1).notes = "other secret";
                        tab.project.nodes.get(0).role = "other private role";
                        tab.canvas.layoutMap();
                        BufferedImage changed = paint(root, 1300, 720);
                        assertArrayEquals(
                                anon.getRGB(0, 0, 1300, 720, null, 0, 1300),
                                changed.getRGB(0, 0, 1300, 720, null, 0, 1300));
                        find(root, "Exit presentation").doClick();
                        assertTrue(SwingUtilities.isDescendingFrom(tab.details, root));
                        tab.swim = false;
                        for (int i = 0; i < 10; i++) tab.note(null);
                        assertTrue(tab.canvas.getPreferredSize().width > 3000);
                        if (Boolean.getBoolean("preview")) {
                            try {
                                ImageIO.write(
                                        normal,
                                        "png",
                                        Path.of("target", "test-screen.png").toFile());
                            } catch (Exception e) {
                                throw new AssertionError(e);
                            }
                        }
                    } finally {
                        tab.shutdown();
                    }
                });
    }
}
