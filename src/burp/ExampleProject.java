package burp;

import static burp.Assessment.*;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** A standalone walkthrough with invented records and no network data. */
final class ExampleProject {
    private static RequestNode step(
            Assessment a, String title, String role, String before, String after) {
        RequestNode n = new RequestNode();
        n.title = title;
        n.role = role;
        n.environment = a.environment;
        n.before = before;
        n.after = after;
        n.confidence = "Documented";
        n.x += a.nodes.size() * (LogicMapperCanvas.W + LogicMapperCanvas.GAP);
        a.nodes.add(n);
        return n;
    }

    private static Evidence text(String name, String content) {
        return Evidence.create(
                "Attachment", name, "", 0, false, content.getBytes(StandardCharsets.UTF_8), null);
    }

    static Assessment create() {
        Assessment a = new Assessment();
        a.name = "Demo · Document approval";
        a.client = "Example organization";
        a.environment = "Fictional training workspace";
        a.scope =
                "Approval records and audit reporting. All records in this example are synthetic.";
        a.build = "2.1";
        a.reviewer = "Reviewer A";
        RequestNode submit = step(a, "Submit document", "Employee", "Draft", "Pending");
        RequestNode approve = step(a, "Review document", "Manager", "Pending", "Approved");
        RequestNode archive = step(a, "Archive decision", "Auditor", "Approved", "Archived");
        submit.connect(approve, "Review", "Documented");
        approve.connect(archive, "Record", "Confirmed");
        submit.rules.add(
                new Rule(
                        "BR-01",
                        "Authentication",
                        "The submitter is identified.",
                        "The review record identifies the submitter.",
                        "Reviewed",
                        "Meets requirement",
                        "Confirmed"));
        approve.rules.add(
                new Rule(
                        "BR-02",
                        "Authorization",
                        "The reviewer is a separate approver.",
                        "Different submitter and reviewer aliases are recorded.",
                        "Reviewed",
                        "Meets requirement",
                        "Confirmed"));
        approve.rules.add(
                new Rule(
                        "BR-03",
                        "Business logic",
                        "An approved document has a decision date.",
                        "Date recorded in the example.",
                        "Reviewed",
                        "Meets requirement",
                        "Confirmed"));
        archive.rules.add(
                new Rule(
                        "BR-04",
                        "Audit",
                        "The exported decision lists the reviewer's role.",
                        "The original export did not include the role.",
                        "Reviewed",
                        "Does not meet",
                        "Confirmed"));
        archive.rules.add(
                new Rule(
                        "BR-05",
                        "Audit",
                        "Retention period is documented.",
                        "Awaiting policy confirmation.",
                        "In review",
                        "Undetermined",
                        "Assumed"));
        Evidence before =
                text("initial.txt", "Document D-04\nDecision: Approved\nReviewer: A-02\nRole: —");
        Evidence after =
                text(
                        "retest.txt",
                        "Document D-04\nDecision: Approved\nReviewer: A-02\nRole: Manager");
        archive.evidence.addAll(List.of(before, after));
        archive.notes =
                "Training example. Compare initial.txt and retest.txt in the finding history.";
        a.findings.add(
                new Finding(
                        id(),
                        "F-01",
                        "Approval export omitted reviewer role",
                        "Audit",
                        "Low",
                        "",
                        "Approval archive",
                        "Reviewers needed a separate record to interpret approval history.",
                        "BR-04 requires the role in the export.",
                        "The role column was empty in build 2.0.",
                        "Include the recorded role in the archive.",
                        "The export template was updated.",
                        a.reviewer,
                        "2026-12-01",
                        "2.0",
                        List.of(approve.id, archive.id),
                        List.of(before.id()),
                        List.of(
                                new Retest(
                                        "2026-12-14",
                                        "2.1",
                                        a.reviewer,
                                        "Fixed",
                                        "The revised report lists the reviewer role.",
                                        List.of(after.id()),
                                        List.of(archive.rules.get(0).id()),
                                        "Meets requirement")),
                        List.of(archive.rules.get(0).id())));
        a.validate();
        return a;
    }
}
