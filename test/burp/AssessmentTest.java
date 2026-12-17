package burp;

import static burp.Assessment.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import javax.crypto.AEADBadTagException;

class AssessmentTest {
    @Test
    void walkthroughIsIsolatedAndContainsNoLiveMessage() {
        Assessment demo = ExampleProject.create();
        assertEquals(new Coverage(4, 5, 1), demo.coverage());
        assertTrue(demo.evidence().noneMatch(Evidence::http));
        assertNotEquals(demo.projectId, ExampleProject.create().projectId);
        assertEquals("Fixed", demo.findings.get(0).status());
        assertTrue(Report.html(demo, false).contains("BR-04"));
    }

    @TempDir Path dir;

    static Assessment fixture() {
        Assessment a = new Assessment();
        a.name = "Private client";
        a.scope = "<script>private text</script>";
        a.build = "2026";
        RequestNode n = new RequestNode();
        n.title = "Submit";
        n.role = "Employee";
        n.notes = "PRIVATE NOTE";
        n.alias = "user secret";
        n.rules.add(
                new Rule(
                        "BR-1",
                        "Authorization",
                        "Policy A",
                        "Checked",
                        "Reviewed",
                        "Does not meet",
                        "Confirmed"));
        n.rules.add(new Rule("BR-2", "Audit", "Policy B", "", "N/A", "Undetermined", "Documented"));
        Evidence original =
                Evidence.create(
                        "Original",
                        "Captured",
                        "example.invalid",
                        443,
                        true,
                        "HTTP SECRET".getBytes(StandardCharsets.UTF_8),
                        new byte[] {0, 1, -1});
        n.evidence.add(original);
        n.evidence.add(
                Evidence.create(
                        "Revision",
                        "Revision",
                        "example.invalid",
                        443,
                        true,
                        new byte[] {1, 2, 3},
                        null));
        RequestNode other = new RequestNode();
        other.role = "Manager";
        other.title = "Review";
        other.x = 368;
        other.rules.add(
                new Rule(
                        "BR-3",
                        "Audit",
                        "Audit events",
                        "",
                        "In review",
                        "Undetermined",
                        "Observed"));
        Evidence file =
                Evidence.create(
                        "Attachment", "private.png", "", 0, false, new byte[] {0, 4, 5}, null);
        other.evidence.add(file);
        n.connect(other, "Next", "Assumed");
        a.nodes.add(n);
        a.nodes.add(other);
        Finding f =
                new Finding(
                        id(),
                        "F-1",
                        "Policy finding",
                        "Internal",
                        "Medium",
                        "5.2",
                        "Documents",
                        "Impact",
                        "Expected",
                        "Observed",
                        "Remedy",
                        "Response",
                        "Reviewer",
                        "2026-12-01",
                        "v1",
                        List.of(n.id, other.id),
                        List.of(original.id()),
                        List.of());
        a.findings.add(
                f.withRetest(
                        new Retest(
                                "2026-12-14",
                                "v2",
                                "Reviewer",
                                "Fixed",
                                "Reviewed",
                                List.of(file.id()))));
        return a;
    }

    @Test
    void coverageTracksReviewAndExcludesNotApplicable() {
        Assessment a = fixture();
        assertEquals(new Coverage(1, 2, 1), a.coverage());
        assertTrue(Report.summary(a).contains("\"Does not meet\":1"));
        assertEquals("Fixed", a.findings.get(0).status());
        assertEquals("—", Assessment.coverage(a.nodes.get(0).rules.stream().skip(1)).label());
    }

    @Test
    void fullJsonMustCarryTheEntireGraph() {
        Assessment a = fixture();
        String raw = ProjectStore.JSON.toJson(a);
        Assessment roundtrip = ProjectStore.parse(raw.getBytes(StandardCharsets.UTF_8));
        assertEquals(raw, ProjectStore.JSON.toJson(roundtrip));
        var root = JsonParser.parseString(raw).getAsJsonObject();
        root.getAsJsonArray("nodes").get(0).getAsJsonObject().remove("evidence");
        assertThrows(
                IllegalArgumentException.class,
                () -> ProjectStore.parse(root.toString().getBytes(StandardCharsets.UTF_8)));
        assertThrows(
                IllegalArgumentException.class,
                () -> ProjectStore.parse(Report.summary(a).getBytes(StandardCharsets.UTF_8)));
        Assessment changed = a.copy();
        changed.nodes.get(0).evidence.remove(0);
        assertThrows(IllegalArgumentException.class, changed::validate);
    }

    @Test
    void overlayDoesNotMisrepresentMixedRetests() {
        Finding original = fixture().findings.get(0);
        Finding modified =
                original.withRetest(
                        new Retest("2026-12-15", "v3", "R", "Open", "Review", original.evidence()));
        assertEquals("Fixed", original.status());
        assertEquals("Open", modified.status());
        assertEquals(
                "2 findings · Mixed status",
                LogicMapperCanvas.overlay(List.of(original, modified), true, true));
        assertEquals(
                "Mixed status",
                LogicMapperCanvas.overlay(List.of(original, modified), false, true));
        assertEquals(
                "1 finding · Medium", LogicMapperCanvas.overlay(List.of(original), true, false));
        assertEquals("", LogicMapperCanvas.overlay(List.of(original), false, false));
    }

    @Test
    void encryptedRoundTripAndAuthentication() throws Exception {
        Assessment a = fixture();
        Path path = dir.resolve("test.lmap");
        String password = "example testing only";
        ProjectStore store = ProjectStore.create(path, password.toCharArray());
        store.save(a);
        byte[] first = Files.readAllBytes(path);
        store.save(a);
        store.destroy();
        byte[] next = Files.readAllBytes(path);
        assertFalse(Arrays.equals(first, next));
        assertFalse(new String(next, StandardCharsets.ISO_8859_1).contains(a.name));
        ProjectStore.Opened loaded = ProjectStore.open(path, password.toCharArray());
        assertEquals(ProjectStore.JSON.toJson(a), ProjectStore.JSON.toJson(loaded.assessment()));
        assertThrows(
                AEADBadTagException.class,
                () -> ProjectStore.open(path, "wrong password".toCharArray()));
        next[next.length - 1] ^= 1;
        Files.write(path, next);
        assertThrows(
                AEADBadTagException.class, () -> ProjectStore.open(path, password.toCharArray()));
    }

    @Test
    void externalChangesAndRemovalStopAutosave() throws Exception {
        Path path = dir.resolve("shared.lmap");
        String password = "example passphrase";
        ProjectStore first = ProjectStore.create(path, password.toCharArray());
        Assessment a = fixture();
        first.save(a);
        ProjectStore second = ProjectStore.open(path, password.toCharArray()).store();
        a.name = "Another editor";
        first.save(a);
        byte[] current = Files.readAllBytes(path);
        assertThrows(java.io.IOException.class, () -> second.save(fixture()));
        assertArrayEquals(current, Files.readAllBytes(path));
        Files.delete(path);
        assertThrows(java.io.IOException.class, () -> first.save(a));
        assertFalse(Files.exists(path));
        first.destroy();
        second.destroy();
    }

    @Test
    void retestPreviewUsesOnlyTheSelectedRecords() {
        Assessment a = ExampleProject.create();
        var all = a.evidence().toList();
        var finding = a.findings.get(0);
        assertTrue(ReviewPanel.retestEvidence(all, null).isEmpty());
        var selected = finding.retests().get(0);
        var preview = ReviewPanel.retestEvidence(all, selected);
        assertEquals(selected.evidence(), preview.stream().map(Evidence::id).toList());
        assertFalse(finding.evidence().contains(preview.get(0).id()));
    }

    @Test
    void badSnapshotDoesNotReplaceGoodProject() throws Exception {
        Path path = dir.resolve("test.lmap");
        ProjectStore store = ProjectStore.create(path, "password for test".toCharArray());
        Assessment a = fixture();
        store.save(a);
        byte[] first = Files.readAllBytes(path);
        Evidence e = a.nodes.get(0).original();
        Assessment bad =
                ProjectStore.JSON.fromJson(
                        ProjectStore.JSON.toJson(a).replace(e.sha256(), "abcd"), Assessment.class);
        assertThrows(IllegalArgumentException.class, () -> store.save(bad));
        assertArrayEquals(first, Files.readAllBytes(path));
    }

    @Test
    void foreignKeysAndHistory() {
        Assessment a = fixture();
        a.validate();
        Assessment b = a.copy();
        b.nodes.get(0).notes = "changed";
        b.nodes.get(0).links.clear();
        assertEquals(1, a.nodes.get(0).links.size());
        assertNotEquals(b.nodes.get(0).notes, a.nodes.get(0).notes);
        assertThrows(IllegalArgumentException.class, () -> a.remove(a.nodes.get(1)));
        b.nodes.get(1).evidence.clear();
        assertThrows(IllegalArgumentException.class, b::validate);
        a.findings.clear();
        a.remove(a.nodes.get(1));
        a.validate();
        assertTrue(a.nodes.get(0).links.isEmpty());
    }

    @Test
    void anonymousOutputExcludesFreeTextAndRawData() {
        Assessment a = fixture();
        Evidence original = a.nodes.get(0).original();
        for (String data : List.of(Report.summary(a), Report.html(a, true))) {
            for (String text :
                    List.of(
                            "user secret",
                            "Private client",
                            "Reviewer",
                            "Policy finding",
                            "PRIVATE NOTE",
                            "HTTP SECRET",
                            "private.png",
                            original.sha256(),
                            original.data(),
                            original.id(),
                            "BR-1",
                            "private text")) assertFalse(data.contains(text), text);
        }
        String internal = Report.html(a, false);
        assertTrue(internal.contains("&lt;script&gt;"));
        assertFalse(internal.contains("<script>"));
        assertTrue(internal.contains(original.sha256()));
        assertTrue(internal.contains("Policy finding"));
        assertTrue(internal.contains("Remedy"));
        assertFalse(internal.contains(original.data()));
        assertFalse(internal.contains("PRIVATE NOTE"));
        assertFalse(internal.contains("user secret"));
        assertFalse(JsonParser.parseString(Report.summary(a)).getAsJsonObject().has("schema"));
    }

    @Test
    void legacyGraphIsRekeyedAndPreservesNotesAndBinaryBody() throws Exception {
        String legacy =
                """
{"version":"1.0.0","nodes":[
{"id":"a","x":0,"y":1,"method":"POST","url":"https://example.invalid:8443/path?q=1",
 "headers":["Host: example.invalid"],"body":"AP8=","responseRaw":"AQI=","connections":["b"]},
{"id":"b","x":-1,"y":0,"method":"NOTE","displayName":"Custom Note","url":"http://logic.mapper/custom-note",
 "notes":"old note","headers":[],"body":"","connections":[]}]}
""";
        Assessment a = ProjectStore.legacy(legacy);
        RequestNode n = a.nodes.get(0), note = a.nodes.get(1);
        assertNotEquals("a", n.id);
        assertEquals(note.id, n.links.get(0).target());
        assertEquals("old note", note.notes);
        assertNull(note.original());
        assertEquals("Legacy", n.original().kind());
        assertEquals(8443, n.original().port());
        byte[] bytes = n.original().bytes();
        assertEquals(-1, bytes[bytes.length - 1]);
        assertNotEquals(n.id, ProjectStore.legacy(legacy).nodes.get(0).id);
        assertThrows(
                IllegalArgumentException.class,
                () -> ProjectStore.legacy(legacy.replace("[\"b\"]", "[\"c\"]")));
        assertThrows(
                IllegalArgumentException.class,
                () -> ProjectStore.legacy(legacy.replace("AP8=", "%bad")));
    }
}
