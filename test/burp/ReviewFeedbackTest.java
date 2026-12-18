package burp;

import static burp.Assessment.*;
import static org.junit.jupiter.api.Assertions.*;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import burp.api.montoya.ui.editor.EditorOptions;

import org.junit.jupiter.api.Test;

import java.awt.*;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.swing.*;

class ReviewFeedbackTest {
    private static LogicMapperTab newTab() {
        return new LogicMapperTab((MontoyaApi) WorkspaceTest.mock(MontoyaApi.class));
    }

    @Test
    void coverageReflectsEditsUndoRedoAndProjectSwitches() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    var tab = newTab();
                    try {
                        var a = ExampleProject.create();
                        tab.install(a, null);
                        var n = a.nodes.get(2);
                        assertEquals("1/2", n.coverageLabel);
                        assertEquals(new Coverage(4, 5, 1), a.coverage());
                        tab.change("Remove rule", List.of(n.id), () -> n.rules.remove(1));
                        assertEquals("1/1", n.coverageLabel);
                        assertEquals(new Coverage(4, 4, 0), a.coverage());
                        tab.undoThrough(0);
                        assertEquals("1/2", a.node(n.id).coverageLabel);
                        assertEquals(new Coverage(4, 5, 1), a.coverage());
                        WorkspaceTest.find((Container) tab.getUiComponent(), "Redo").doClick(0);
                        assertEquals("1/1", a.node(n.id).coverageLabel);
                        assertEquals(new Coverage(4, 4, 0), a.coverage());
                        String json = ProjectStore.JSON.toJson(a);
                        assertFalse(json.contains("cachedCoverage"));
                        assertFalse(json.contains("coverageLabel"));
                        assertEquals(a.coverage(), a.copy().coverage());
                        tab.install(new Assessment(), null);
                        assertEquals("—", tab.project.coverage().label());
                    } finally {
                        tab.shutdown();
                    }
                });
    }

    private static class CountingRules extends AbstractList<Rule> {
        int reads;
        final Rule rule = new Rule("A", "Audit", "", "", "Reviewed", "Undetermined", "Observed");

        public int size() {
            return 50;
        }

        public Rule get(int index) {
            reads++;
            return rule;
        }
    }

    @Test
    void typingAndRepaintingDoNotRescanRules() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    var tab = newTab();
                    var manager = RepaintManager.currentManager(tab.canvas);
                    try {
                        var a = new Assessment();
                        var rules = new CountingRules();
                        RequestNode note = new RequestNode();
                        a.nodes.add(note);
                        for (int i = 0; i < 2000; i++) {
                            RequestNode n = new RequestNode();
                            n.x = 330 + i * 330;
                            n.rules = rules;
                            a.nodes.add(n);
                        }
                        tab.install(a, null);
                        tab.select(note);
                        tab.details.notes();
                        tab.canvas.setZoom(1, null);
                        var initial = a.coverage();
                        assertEquals(100_000, initial.reviewed());
                        assertEquals("50/50", a.nodes.get(1).coverageLabel);
                        rules.reads = 0;
                        List<Rectangle> regions = new ArrayList<>();
                        RepaintManager.setCurrentManager(
                                new RepaintManager() {
                                    public void addDirtyRegion(
                                            JComponent c, int x, int y, int w, int h) {
                                        if (c == tab.canvas) regions.add(new Rectangle(x, y, w, h));
                                    }
                                });
                        JTextArea notes = findNotes(tab.details);
                        assertNotNull(notes);
                        for (int i = 0; i < 100; i++) notes.append("a");
                        assertEquals("a".repeat(100), note.notes);
                        assertEquals(1, regions.size());
                        assertTrue(regions.get(0).contains(note.x, note.y));
                        assertTrue(regions.get(0).width < 300);
                        notes.setText("");
                        assertEquals(2, regions.size());
                        for (double scale : new double[] {1, 1.2, .8}) {
                            tab.canvas.setZoom(scale, null);
                            tab.status();
                            WorkspaceTest.paint(tab.canvas, 1050, 400);
                        }
                        assertSame(initial, a.coverage());
                        assertEquals(0, rules.reads);
                    } finally {
                        RepaintManager.setCurrentManager(manager);
                        tab.shutdown();
                    }
                });
    }

    private static JTextArea findNotes(Container parent) {
        for (Component c : parent.getComponents()) {
            if (c instanceof JTextArea area && area.isEditable()) return area;
            if (c instanceof Container child) {
                JTextArea match = findNotes(child);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(
                Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    // Attach one lazy tab at a time without creating a desktop window.
    private static Component load(JTabbedPane pane, int index) throws Exception {
        var result = new CompletableFuture<Component>();
        SwingUtilities.invokeAndWait(
                () -> {
                    pane.setSelectedIndex(index);
                    var panel = (JPanel) pane.getComponentAt(index);
                    panel.addContainerListener(
                            new ContainerAdapter() {
                                public void componentAdded(ContainerEvent event) {
                                    result.complete(event.getChild());
                                }
                            });
                    pane.addNotify();
                });
        try {
            return result.get(5, TimeUnit.SECONDS);
        } finally {
            SwingUtilities.invokeAndWait(pane::removeNotify);
        }
    }

    @Test
    void nativeEditorsReceiveSeparateSnapshotsOnSwingThread() throws Exception {
        var previous = ObjectFactoryLocator.FACTORY;
        var received = new ArrayList<byte[]>();
        var calls = new ArrayList<String>();
        InvocationHandler handler = new InvocationHandler() {
            public Object invoke(Object obj, java.lang.reflect.Method method, Object[] args) {
                String name = method.getName();
                if (!SwingUtilities.isEventDispatchThread()) calls.add("off EDT");
                if (name.equals("byteArray")) received.add((byte[]) args[0]);
                if (name.startsWith("createHttp")) {
                    calls.add(name + " " + List.of((EditorOptions[]) args[0]));
                }
                if (name.startsWith("set")) calls.add(name);
                if (name.equals("uiComponent")) return new JPanel();
                Class<?> result = method.getReturnType();
                return result.isInterface() ? proxy(result, this) : null;
            }
        };
        byte[] request = "GET / HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] response = "HTTP/1.1 204 No Content\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        var api = proxy(MontoyaApi.class, handler);
        var evidence =
                Evidence.create("Revision", "", "example.invalid", 443, true, request, response);
        var pane = new JTabbedPane[1];
        try {
            ObjectFactoryLocator.FACTORY = proxy(MontoyaObjectFactory.class, handler);
            SwingUtilities.invokeAndWait(() -> pane[0] = EvidenceView.view(api, evidence));
            assertTrue(calls.isEmpty());
            assertInstanceOf(JPanel.class, load(pane[0], 0));
            assertEquals(1, received.size());
            assertInstanceOf(JPanel.class, load(pane[0], 1));
            assertArrayEquals(request, received.get(0));
            assertArrayEquals(response, received.get(1));
            assertEquals(
                    List.of(
                            "createHttpRequestEditor [READ_ONLY]", "setRequest",
                            "createHttpResponseEditor [READ_ONLY]", "setResponse"),
                    calls);
        } finally {
            ObjectFactoryLocator.FACTORY = previous;
        }
    }

    @Test
    void attachmentTextStillLoadsWithoutMontoya() throws Exception {
        var item = ExampleProject.create().evidence().findFirst().orElseThrow();
        var pane = new JTabbedPane[1];
        SwingUtilities.invokeAndWait(
                () -> {
                    pane[0] = EvidenceView.view(null, item);
                    assertEquals("Attachment", pane[0].getTitleAt(0));
                    assertEquals("Details", pane[0].getTitleAt(1));
                });
        var scroll = assertInstanceOf(JScrollPane.class, load(pane[0], 0));
        SwingUtilities.invokeAndWait(
                () -> {
                    var text = assertInstanceOf(JTextArea.class, scroll.getViewport().getView());
                    assertEquals(Comparison.text(item.bytes()), text.getText());
                    assertFalse(text.isEditable());
                });
    }

    @Test
    void missingResponseAndUnavailableNativeEditorHaveSafeFallback() throws Exception {
        var previous = ObjectFactoryLocator.FACTORY;
        var item = Evidence.create("Original", "", "example.invalid", 443, true, new byte[] {65}, null);
        var pane = new JTabbedPane[1];
        try {
            ObjectFactoryLocator.FACTORY =
                    proxy(MontoyaObjectFactory.class, (p, method, args) -> {
                        throw new IllegalArgumentException("Unreadable message");
                    });
            SwingUtilities.invokeAndWait(
                    () -> {
                        pane[0] = EvidenceView.view(null, item);
                        assertEquals(2, pane[0].getTabCount());
                        assertEquals("Request", pane[0].getTitleAt(0));
                        assertEquals("Details", pane[0].getTitleAt(1));
                    });
            var fallback = assertInstanceOf(JPanel.class, load(pane[0], 0));
            SwingUtilities.invokeAndWait(
                    () -> {
                        var layout = (BorderLayout) fallback.getLayout();
                        var scroll = (JScrollPane) layout.getLayoutComponent(BorderLayout.CENTER);
                        var text = (JTextArea) scroll.getViewport().getView();
                        assertEquals("A", text.getText());
                        assertFalse(text.isEditable());
                    });
        } finally {
            ObjectFactoryLocator.FACTORY = previous;
        }
    }
}
