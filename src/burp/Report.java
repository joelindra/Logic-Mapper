package burp;

import static burp.Assessment.*;

import java.time.Instant;
import java.util.*;

final class Report {
    // Allowlist aggregates. Never copy user-supplied text or stable IDs to anonymous exports.
    record Summary(
            int steps,
            int findings,
            long reviewed,
            long planned,
            long inReview,
            Map<String, Long> severity,
            Map<String, Long> status,
            Map<String, Long> outcomes) {}

    static Summary counts(Assessment a) {
        Coverage c = a.coverage();
        Map<String, Long> severities = new LinkedHashMap<>(),
                states = new LinkedHashMap<>(),
                outcomes = new LinkedHashMap<>();
        for (String s : SEVERITY)
            severities.put(s, a.findings.stream().filter(f -> s.equals(f.severity())).count());
        for (String s : STATUS)
            states.put(s, a.findings.stream().filter(f -> s.equals(f.status())).count());
        for (String s : OUTCOME)
            outcomes.put(
                    s,
                    a.nodes.stream()
                            .flatMap(n -> n.rules.stream())
                            .filter(r -> REVIEW[2].equals(r.progress()) && s.equals(r.outcome()))
                            .count());
        return new Summary(
                a.nodes.size(),
                a.findings.size(),
                c.reviewed(),
                c.planned(),
                c.inProgress(),
                severities,
                states,
                outcomes);
    }

    static String summary(Assessment a) {
        return ProjectStore.JSON.toJson(counts(a));
    }

    record Options(
            boolean anonymous,
            String brand,
            String summary,
            String method,
            boolean diagram,
            boolean findings,
            boolean steps,
            boolean evidence,
            byte[] logo) {
        static Options defaults(boolean anonymous) {
            return new Options(anonymous, "Logic Mapper", "", "", true, true, true, true, null);
        }
    }

    record Block(String type, String label, String value, byte[] image) {}

    record Document(List<Block> blocks) {
        String html() {
            StringBuilder out =
                    new StringBuilder(
                            """
<!doctype html><html lang="en"><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Assessment report</title>
<style>
body{max-width:1000px;margin:4% auto;padding:0 24px;font:15px/1.55 system-ui;color:#172d43}
h3{color:#06716d;border-bottom:3px solid;padding-bottom:10px}
h2{margin-top:28px;border-bottom:1px solid #cad8e4;break-after:avoid}
div{display:grid;grid-template-columns:minmax(110px,26%) 1fr;border-bottom:1px solid #e5ecf1;padding:6px 0;break-inside:avoid}
b{font-weight:600;color:#406179}span{white-space:pre-wrap}*{overflow-wrap:anywhere}img{max-width:100%;max-height:630px}
@media print{body{font-size:10pt}}
</style><body>
""");
            for (Block b : blocks) {
                if (b.image != null) {
                    out.append("<img alt=\"")
                            .append(escape(b.label))
                            .append("\" src=\"data:image/png;base64,")
                            .append(Base64.getEncoder().encodeToString(b.image))
                            .append("\">");
                } else if (b.type.equals("row"))
                    out.append("<div><b>")
                            .append(escape(b.label))
                            .append("</b> <span>")
                            .append(escape(b.value))
                            .append("</span></div>");
                else
                    out.append("<" + b.type + ">")
                            .append(escape(b.value))
                            .append("</" + b.type + ">");
            }
            return out.append("</body></html>").toString();
        }
    }

    static String escape(String v) {
        return v.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private final List<Block> blocks = new ArrayList<>();

    private void row(String label, String value) {
        if (value != null && !value.isBlank()) blocks.add(new Block("row", label, value, null));
    }

    private void section(String title) {
        blocks.add(new Block("h2", "", title, null));
    }

    private void group(String title, Map<String, Long> values) {
        String text =
                String.join(
                        "   ·   ",
                        values.entrySet().stream()
                                .filter(e -> e.getValue() > 0)
                                .map(e -> e.getKey() + " " + e.getValue())
                                .toList());
        row(title, text.isEmpty() ? "None" : text);
    }

    static String html(Assessment a, boolean anonymous) {
        return build(a, Options.defaults(anonymous)).html();
    }

    static Document build(Assessment a, Options o) {
        return new Report().render(a, o);
    }

    private Document render(Assessment a, Options o) {
        boolean anon = o.anonymous;
        Summary s = counts(a);
        if (!anon && o.logo != null) blocks.add(new Block("img", "Logo", "", o.logo));
        blocks.add(new Block("h3", "", anon ? "Logic Mapper" : o.brand, null));
        blocks.add(new Block("h1", "", anon ? "Anonymous summary" : a.name, null));
        if (!anon) {
            row("Client", a.client);
            row("Scope & limitations", a.scope);
            row("Environment", a.environment);
            row("Build", a.build);
            row("Reviewer", a.reviewer);
            row(
                    "Generated",
                    Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
            row("Executive summary", o.summary);
            row("Methodology", o.method);
        }
        section("Assessment overview");
        row("Steps", String.valueOf(s.steps));
        row("Findings", String.valueOf(s.findings));
        row(
                "Requirements reviewed",
                s.reviewed + " of " + s.planned + " · " + s.inReview + " in review · N/A excluded");
        group("Severity", s.severity);
        group("Latest status", s.status);
        group("Initial reviewed outcomes", s.outcomes);
        if (anon) return new Document(List.copyOf(blocks));
        Map<String, String> refs = new HashMap<>();
        Map<String, Long> current = new LinkedHashMap<>();
        for (Rule r : a.rules()) {
            refs.put(
                    r.id(),
                    r.reference().isBlank() ? r.category() + " · " + r.id() : r.reference());
            if (REVIEW[2].equals(r.progress())) current.merge(a.current(r), 1L, Long::sum);
        }
        group("Current outcomes of reviewed requirements", current);
        if (o.diagram && !a.nodes.isEmpty()) {
            section("Business flow");
            for (int i = 0; i < a.nodes.size(); i += 12)
                blocks.add(
                        new Block(
                                "img",
                                "Steps " + (i + 1) + "–" + Math.min(a.nodes.size(), i + 12),
                                "",
                                ReportBuilder.flow(a, i)));
        }
        if (o.findings)
            for (Finding f : a.findings) {
                section(f.reference() + " · " + f.title());
                row("Status", f.status());
                row("Severity", f.severity());
                row("CVSS", f.cvss());
                row("Classification", f.classification());
                row("Component", f.component());
                row("Initial review", f.date() + " · " + f.build() + " · " + f.reviewer());
                row(
                        "Steps",
                        String.join(", ", f.steps().stream().map(k -> a.node(k).title).toList()));
                row("Rules", String.join(", ", f.rules().stream().map(refs::get).toList()));
                row("Expected", f.expected());
                row("Observed", f.observed());
                row("Business impact", f.impact());
                row("Remediation", f.remediation());
                row("Developer response", f.developer());
                if (o.evidence) row("Initial evidence", String.join("\n", f.evidence()));
                for (Retest t : f.retests()) {
                    row(
                            "Retest",
                            t.date()
                                    + " · "
                                    + t.build()
                                    + " · "
                                    + t.reviewer()
                                    + " · "
                                    + t.status());
                    row("Verification", t.notes());
                    if (!t.rules().isEmpty())
                        row(
                                "Reassessed rules",
                                String.join(", ", t.rules().stream().map(refs::get).toList())
                                        + " · "
                                        + t.outcome());
                    if (o.evidence) row("Evidence", String.join("\n", t.evidence()));
                }
            }
        int i = 0;
        if (o.steps)
            for (RequestNode n : a.nodes) {
                section("Step " + (++i) + " · " + n.title);
                row("Role", n.role);
                row("Environment", n.environment);
                row("Confidence", n.confidence);
                row("Before", n.before);
                row("After", n.after);
                for (Connection c : n.links)
                    row(
                            "Connection",
                            c.label() + " → " + a.node(c.target()).title + " · " + c.confidence());
                for (Rule r : n.rules) {
                    row(
                            "Requirement",
                            refs.get(r.id()) + " · " + r.category() + " · " + r.confidence());
                    row("Expected", r.expected());
                    row("Observed", r.observed());
                    row("Initial", r.progress() + " · " + r.outcome());
                    row("Current", a.current(r));
                }
            }
        if (o.evidence) {
            section("Evidence appendix");
            for (RequestNode n : a.nodes)
                for (Evidence e : n.evidence) {
                    row("Step", n.title);
                    row("Evidence", e.kind() + " · " + e.id() + " · " + e.time());
                    row("Snapshot SHA-256", e.sha256());
                    Annotation annotation = a.annotations.get(e.id());
                    if (annotation != null && annotation.include())
                        row("Reviewer note", annotation.reviewer() + " · " + annotation.note());
                }
        }
        return new Document(List.copyOf(blocks));
    }
}
