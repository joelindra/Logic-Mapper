package burp;

import static burp.Assessment.*;

import static org.junit.jupiter.api.Assertions.*;

import burp.api.montoya.MontoyaApi;

import com.google.gson.JsonParser;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.zip.*;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.xml.parsers.DocumentBuilderFactory;

class UpgradeTest {
    @TempDir Path dir;

    @Test
    void schemaTwoUpgradeKeepsOriginalAndNeverInfersLinks() {
        Assessment a = AssessmentTest.fixture();
        var json = JsonParser.parseString(ProjectStore.JSON.toJson(a)).getAsJsonObject();
        json.addProperty("schema", 2);
        json.remove("events");
        json.remove("folded");
        json.remove("annotations");
        json.remove("retention");
        for (var node : json.getAsJsonArray("nodes")) {
            var obj = node.getAsJsonObject();
            obj.remove("group");
            for (var r : obj.getAsJsonArray("rules")) r.getAsJsonObject().remove("id");
        }
        var f = json.getAsJsonArray("findings").get(0).getAsJsonObject();
        f.remove("rules");
        for (var t : f.getAsJsonArray("retests")) {
            t.getAsJsonObject().remove("rules");
            t.getAsJsonObject().remove("outcome");
        }
        Assessment b = ProjectStore.parse(json.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(3, b.schema);
        assertEquals(3, b.rules().stream().map(Rule::id).distinct().count());
        assertEquals(a.nodes.get(0).original(), b.nodes.get(0).original());
        assertTrue(b.findings.get(0).rules().isEmpty());
        assertEquals(
                b.rules(),
                ProjectStore.parse(ProjectStore.JSON.toJson(b).getBytes(StandardCharsets.UTF_8))
                        .rules());
    }

    @Test
    void chronologyAndRuleEvidence() {
        var a = ExampleProject.create();
        Finding f = a.findings.get(0);
        var r = a.nodes.get(2).rules.get(0);
        assertEquals("Does not meet", r.outcome());
        assertEquals("Meets requirement", a.current(r));
        var old =
                new Retest(
                        "2026-12-04",
                        "v1",
                        "A",
                        "Open",
                        "Not fixed",
                        f.evidence(),
                        List.of(r.id()),
                        "Does not meet");
        var next = f.withRetest(old);
        assertEquals("Fixed", next.status());
        assertEquals(old, next.retests().get(0));
        assertThrows(IllegalArgumentException.class, () -> checkDate("2026-02-29", null));
        assertThrows(IllegalArgumentException.class, () -> checkDate("2026-01-01", "2026-01-02"));
        assertDoesNotThrow(() -> checkDate("2024-02-29", null));
        a.nodes.get(2).rules.remove(0);
        assertThrows(IllegalArgumentException.class, a::validate);
    }

    @Test
    void backupsSurviveCorruptMainAndRespectRetention() throws Exception {
        String password = "sample password";
        Path file = dir.resolve("demo.lmap");
        var store = ProjectStore.create(file, password.toCharArray());
        Assessment a = ExampleProject.create();
        a.retention = 2;
        store.save(a);
        store.named(a, "Sensitive label");
        for (int i = 1; i <= 4; i++) {
            a.build = "r" + i;
            store.save(a);
        }
        assertEquals(3, store.versions().size());
        var named =
                store.versions().stream()
                        .filter(ProjectStore.Version::named)
                        .findFirst()
                        .orElseThrow();
        assertFalse(
                new String(Files.readAllBytes(named.file()), StandardCharsets.ISO_8859_1)
                        .contains("Sensitive label"));
        assertEquals("Sensitive label", store.version(named, a.projectId).snapshotName);
        assertThrows(IllegalArgumentException.class, () -> store.version(named, "wrong"));
        assertTrue(
                Workspace.diff(store.version(named, a.projectId), a)
                        .contains("Engagement details changed"));
        Files.write(file, new byte[] {1, 2, 3});
        assertThrows(IOException.class, () -> ProjectStore.open(file, password.toCharArray()));
        var recovered = ProjectStore.open(named.file(), password.toCharArray());
        assertEquals(a.projectId, recovered.assessment().projectId);
        recovered.store().destroy();
        store.destroy();
    }

    @Test
    void evidenceAnnotationsAndComparison() throws Exception {
        var a = ExampleProject.create();
        var e = a.evidence().toList();
        var changes = Comparison.changes(e.get(0), e.get(1));
        assertEquals(1, changes.text().added().cardinality());
        assertEquals(1, changes.text().removed().cardinality());
        assertTrue(Comparison.delta("a\nb\nc", "a\nnew\nb\nc").removed().isEmpty());
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        var initial =
                Evidence.create(
                        "Attachment", "screen.png", "", 0, false, ReportBuilder.png(image), null);
        image.setRGB(1, 1, Color.GREEN.getRGB());
        var latest =
                Evidence.create(
                        "Attachment", "screen2.png", "", 0, false, ReportBuilder.png(image), null);
        var pixels = Comparison.changes(initial, latest).contrast();
        assertNotEquals(pixels.getRGB(1, 1), pixels.getRGB(0, 0));
        a.annotations.put(e.get(0).id(), new Annotation("QA", "marked note", true));
        a.annotations.put(e.get(1).id(), new Annotation("QA", "private note", false));
        assertTrue(Report.html(a, false).contains("marked note"));
        assertFalse(Report.html(a, false).contains("private note"));
        assertFalse(Report.html(a, true).contains("marked note"));
        assertEquals(
                1,
                Workspace.index(a).stream()
                        .filter(h -> h.matches(new String[] {"evidence", "marked note"}))
                        .count());
    }

    @Test
    void reportFormatsAndRedaction() throws Exception {
        Assessment a = ExampleProject.create();
        var options =
                new Report.Options(
                        false,
                        "Fictional & Co",
                        "Scope <test>",
                        "Reviewed manually",
                        true,
                        true,
                        true,
                        true,
                        ReportBuilder.png(new BufferedImage(45, 18, BufferedImage.TYPE_INT_RGB)));
        var doc = Report.build(a, options);
        assertTrue(doc.html().contains("Scope &lt;test&gt;"));
        byte[] pdf = ReportFiles.pdf(doc);
        try (var parsed = Loader.loadPDF(pdf)) {
            var text = new PDFTextStripper().getText(parsed);
            assertTrue(text.contains("F-01"));
            assertTrue(text.contains("Fictional & Co"));
            assertFalse(text.contains("initial.txt"));
            assertTrue(parsed.getNumberOfPages() > 1);
            if (Boolean.getBoolean("preview"))
                ImageIO.write(
                        new org.apache.pdfbox.rendering.PDFRenderer(parsed).renderImage(0),
                        "png",
                        Path.of("target/report-screen.png").toFile());
        }
        byte[] docx = ReportFiles.docx(doc);
        int parts = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                parts++;
                byte[] bytes = zip.readAllBytes();
                if (entry.getName().endsWith(".png"))
                    assertNotNull(ImageIO.read(new ByteArrayInputStream(bytes)));
                else {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    var parsed =
                            factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
                    if (entry.getName().equals("word/document.xml"))
                        assertTrue(parsed.getDocumentElement().getTextContent().contains("BR-04"));
                }
            }
        }
        assertEquals(6, parts);
        var anon =
                Report.build(
                        a,
                        new Report.Options(
                                true,
                                "secret",
                                "private",
                                "internal",
                                true,
                                true,
                                true,
                                true,
                                options.logo()));
        assertTrue(anon.blocks().stream().noneMatch(b -> b.image() != null));
        assertFalse(anon.html().contains("secret"));
        if (Boolean.getBoolean("preview")) {
            Files.write(Path.of("target/demo.pdf"), pdf);
            Files.write(Path.of("target/demo.docx"), docx);
            Files.writeString(Path.of("target/demo.html"), doc.html());
        }
    }

    static LogicMapperTab tab() {
        return new LogicMapperTab((MontoyaApi) WorkspaceTest.mock(MontoyaApi.class));
    }

    static void mouse(LogicMapperCanvas c, int type, int modifiers, int x, int y) {
        c.dispatchEvent(new MouseEvent(c, type, 0, modifiers, x, y, 1, false, MouseEvent.BUTTON1));
    }

    @Test
    void multiSelectLayoutHistoryBookmarksAndFocus() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    LogicMapperTab t = tab();
                    try {
                        Assessment a = ExampleProject.create();
                        t.install(a, null);
                        LogicMapperCanvas c = t.canvas;
                        WorkspaceTest.paint(t.getUiComponent(), 1260, 720);
                        RequestNode n = a.nodes.get(0), m = a.nodes.get(1);
                        n.bookmarked = true;
                        m.locked = true;
                        int mx = m.x;
                        mouse(c, MouseEvent.MOUSE_PRESSED, 0, 50, 75);
                        mouse(c, MouseEvent.MOUSE_RELEASED, 0, 50, 75);
                        mouse(c, MouseEvent.MOUSE_PRESSED, MouseEvent.SHIFT_DOWN_MASK, m.x + 5, 75);
                        mouse(c, MouseEvent.MOUSE_RELEASED, 0, m.x + 5, 75);
                        assertEquals(2, c.multi.size());
                        mouse(c, MouseEvent.MOUSE_PRESSED, 0, 50, 75);
                        mouse(c, MouseEvent.MOUSE_DRAGGED, 0, 72, 95);
                        mouse(c, MouseEvent.MOUSE_RELEASED, 0, 72, 95);
                        assertEquals(62, n.x);
                        assertEquals(mx, m.x);
                        t.undoThrough(0);
                        assertEquals(40, t.project.nodes.get(0).x);
                        c.arrange();
                        assertEquals(mx, t.project.nodes.get(1).x);
                        assertTrue(
                                Workspace.index(t.project).stream()
                                        .anyMatch(h -> h.type().equals("Bookmark")));
                        for (var node : t.project.nodes) node.group = "Documents";
                        t.project.folded.add("Documents");
                        t.refresh();
                        assertEquals(1, c.positions.size());
                        t.locate(t.project.nodes.get(1), "Step", "");
                        assertEquals(3, c.positions.size());
                        if (Boolean.getBoolean("preview"))
                            try {
                                ImageIO.write(
                                        WorkspaceTest.paint(t.getUiComponent(), 1280, 730),
                                        "png",
                                        Path.of("target/workspace.png").toFile());
                            } catch (Exception ex) {
                                throw new AssertionError(ex);
                            }
                    } finally {
                        t.shutdown();
                    }
                });
    }

    @Test
    void syntheticLargeMap() throws Exception {
        Assessment a = new Assessment();
        int size = 2000;
        for (int i = 0; i < size; i++) {
            RequestNode n = new RequestNode();
            n.title = "Fictional step " + i;
            n.role = "Role " + (i % 6);
            n.x = 40 + (i % 50) * 330;
            n.y = 60 + (i / 50) * 210;
            n.rules.add(
                    new Rule(
                            "R" + i,
                            "Audit",
                            "Policy",
                            "",
                            "Not reviewed",
                            "Undetermined",
                            "Documented"));
            n.evidence.add(
                    Evidence.create(
                            "Original",
                            "Synthetic",
                            "example.invalid",
                            443,
                            true,
                            new byte[512],
                            new byte[1024]));
            if (i > 0) a.nodes.get(i - 1).connect(n, "", "Observed");
            a.nodes.add(n);
        }
        SwingUtilities.invokeAndWait(
                () -> {
                    var t = tab();
                    try {
                        long start = System.nanoTime();
                        t.install(a, null);
                        long layout = System.nanoTime();
                        var image = WorkspaceTest.paint(t.getUiComponent(), 1280, 720);
                        long painted = System.nanoTime();
                        assertNotNull(image);
                        for (var n : a.nodes)
                            assertSame(n, t.canvas.hit(new Point(n.x + 10, n.y + 10)));
                        long hit = System.nanoTime();
                        var hits = Workspace.index(a);
                        long search = System.nanoTime();
                        assertEquals(size * 3, hits.size());
                        System.out.printf(
                                "Synthetic %d nodes, ms: layout %.1f, first paint %.1f, hits %.1f,"
                                    + " index %.1f%n",
                                size,
                                (layout - start) / 1e6,
                                (painted - layout) / 1e6,
                                (hit - painted) / 1e6,
                                (search - hit) / 1e6);
                    } finally {
                        t.shutdown();
                    }
                });
        var store = ProjectStore.create(dir.resolve("large.lmap"), "testpassphrase".toCharArray());
        long start = System.nanoTime();
        store.save(a);
        long saved = System.nanoTime();
        var loaded = ProjectStore.open(store.path, "testpassphrase".toCharArray());
        long opened = System.nanoTime();
        assertEquals(size, loaded.assessment().nodes.size());
        System.out.printf(
                "Synthetic %d nodes, ms: encrypted save %.1f, reopen with derivation %.1f%n",
                size, (saved - start) / 1e6, (opened - saved) / 1e6);
        store.destroy();
        loaded.store().destroy();
    }
}
