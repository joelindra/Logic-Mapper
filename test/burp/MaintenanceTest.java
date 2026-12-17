package burp;

import static burp.WorkspaceTest.*;
import static org.junit.jupiter.api.Assertions.*;

import burp.api.montoya.MontoyaApi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.*;

class MaintenanceTest {
    @TempDir Path dir;

    private static final String PASSWORD = "fictional local test";

    private static void onUi(Consumer<LogicMapperTab> scenario) throws Exception {
        SwingUtilities.invokeAndWait(
                () -> {
                    var tab = new LogicMapperTab((MontoyaApi) mock(MontoyaApi.class));
                    try {
                        scenario.accept(tab);
                    } finally {
                        tab.shutdown();
                    }
                });
    }

    @Test
    void cleanSaveKeepsFileAndLastDistinctBackup() throws Exception {
        Path path = dir.resolve("notes.lmap");
        ProjectStore store = ProjectStore.create(path, PASSWORD.toCharArray());
        Assessment a = new Assessment();
        a.retention = 1;
        a.name = "Before";
        store.save(a);
        a.name = "After";
        store.save(a);
        byte[] current = Files.readAllBytes(path);
        onUi(tab -> {
            tab.install(a, store);
            find((Container) tab.getUiComponent(), "Save").doClick(0);
        });
        assertArrayEquals(current, Files.readAllBytes(path));
        var reopened = ProjectStore.open(path, PASSWORD.toCharArray());
        ProjectStore next = reopened.store();
        try {
            // A queued shutdown write can also send identical content to the storage layer.
            next.save(reopened.assessment());
            assertEquals(1, next.versions().size());
            var backup = next.versions().get(0);
            assertEquals("Before", next.version(backup, a.projectId).name);
            Files.writeString(path, "external change");
            assertThrows(IOException.class, next::checkCurrent);
            assertThrows(IOException.class, () -> next.save(a));
            assertEquals("external change", Files.readString(path));
            assertEquals(List.of(backup), next.versions());
        } finally {
            next.destroy();
        }
    }

    @Test
    void importValidatesBothDatesAndAcceptsSameDay() {
        String json = ProjectStore.JSON.toJson(ExampleProject.create());
        for (String invalid : List.of("2026-11-30", "2026-13-01", "", "2026-12-1")) {
            byte[] input = json.replace("2026-12-14", invalid).getBytes(StandardCharsets.UTF_8);
            var error = assertThrows(IllegalArgumentException.class, () -> ProjectStore.parse(input));
            assertTrue(error.getMessage().contains("F-01"));
        }
        byte[] badInitial = json.replace("2026-12-01", "2026-02-29").getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> ProjectStore.parse(badInitial));
        byte[] sameDay = json.replace("2026-12-14", "2026-12-01").getBytes(StandardCharsets.UTF_8);
        assertEquals("Fixed", ProjectStore.parse(sameDay).findings.get(0).status());
    }

    @Test
    void newNoteReplacesPriorMultiSelection() throws Exception {
        onUi(tab -> {
            tab.note(null);
            tab.note(null);
            var c = tab.canvas;
            UpgradeTest.mouse(c, MouseEvent.MOUSE_PRESSED, MouseEvent.SHIFT_DOWN_MASK, 50, 75);
            UpgradeTest.mouse(c, MouseEvent.MOUSE_RELEASED, 0, 50, 75);
            assertEquals(2, c.picked().size());
            find((Container) tab.getUiComponent(), "+ Note").doClick(0);
            assertEquals(List.of(tab.project.nodes.get(2)), c.picked());
            assertSame(tab.selected(), c.picked().get(0));
        });
    }

    @Test
    void cornerNotesSaveAndReopen() throws Exception {
        var a = new Assessment();
        onUi(tab -> {
            tab.install(a, null);
            tab.note(new Point(10_000_140, 10_000_140));
            tab.note(new Point(0, 0));
            a.validate();
        });
        Path path = dir.resolve("edge.lmap");
        ProjectStore store = ProjectStore.create(path, PASSWORD.toCharArray());
        try {
            store.save(a);
        } finally {
            store.destroy();
        }
        var reopened = ProjectStore.open(path, PASSWORD.toCharArray());
        try {
            var nodes = reopened.assessment().nodes;
            assertEquals(9_999_999, nodes.get(0).x);
            assertEquals(9_999_999, nodes.get(0).y);
            assertEquals(10, nodes.get(1).x);
            assertEquals(10, nodes.get(1).y);
        } finally {
            reopened.store().destroy();
        }
    }

    @Test
    void fitShowsFractionalPercentAndResetStillWorks() throws Exception {
        onUi(tab -> {
            var root = (Container) tab.getUiComponent();
            JButton level = find(root, "100%");
            JViewport viewport = (JViewport) tab.canvas.getParent();
            viewport.setSize(720, 450);
            Assessment a = new Assessment();
            RequestNode far = new RequestNode();
            far.x = 655_000;
            a.nodes.addAll(List.of(new RequestNode(), far));
            tab.install(a, null);
            String before = level.getText();
            assertTrue(before.startsWith("0."));
            find(root, "+").doClick(0);
            assertNotEquals(before, level.getText());
            find(root, "−").doClick(0);
            assertEquals(before, level.getText());
            level.doClick(0);
            assertEquals("100%", level.getText());
        });
    }

    @Test
    void newNoteReopensInspectorAndRespectsPresentation() throws Exception {
        onUi(tab -> {
            var root = (Container) tab.getUiComponent();
            paint(root, 1220, 700);
            tab.toggleInspector();
            assertFalse(SwingUtilities.isDescendingFrom(tab.details, root));
            find(root, "+ Note").doClick(0);
            paint(root, 1220, 700);
            assertTrue(SwingUtilities.isDescendingFrom(tab.details, root));
            assertTrue(tab.details.getWidth() > 0);
            find(root, "Present").doClick(0);
            tab.note(null);
            assertFalse(SwingUtilities.isDescendingFrom(tab.details, root));
            assertEquals(1, tab.project.nodes.size());
        });
    }

    @Test
    void compareShowsBothRetentionValuesOnlyWhenChanged() {
        var before = new Assessment();
        var after = before.copy();
        assertFalse(Workspace.diff(before, after).contains("Automatic backups"));
        after.retention = 1;
        assertTrue(Workspace.diff(before, after).contains("Automatic backups to keep · 5 → 1"));
        assertTrue(Workspace.diff(after, before).contains("Automatic backups to keep · 1 → 5"));
    }
}
