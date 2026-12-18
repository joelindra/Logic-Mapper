package burp;

import java.util.*;
import java.util.stream.Stream;

/** A single engagement. Only the Swing event thread mutates the active copy. */
final class Assessment {
    static String id() {
        return UUID.randomUUID().toString();
    }

    static final String[] CONFIDENCE = {
        "Observed", "Assumed", "Documented", "Confirmed", "Disputed"
    };
    static final String[] REVIEW = {"Not reviewed", "In review", "Reviewed", "N/A"};
    static final String[] OUTCOME = {
        "Undetermined", "Meets requirement", "Does not meet", "Inconclusive"
    };
    static final String[] SEVERITY = {
        "Unrated", "Informational", "Low", "Medium", "High", "Critical"
    };
    static final String[] STATUS = {
        "Open", "Partially Fixed", "Fixed", "Accepted Risk", "Unable to Verify", "Pending Retest"
    };
    static final String[] CATEGORIES = {
        "Authentication", "Authorization", "Business logic", "Audit"
    };
    int schema = 3, retention = 5;
    String snapshotName = "";
    Set<String> folded = new HashSet<>();
    Map<String, Annotation> annotations = new LinkedHashMap<>();

    record Annotation(String reviewer, String note, boolean include) {}

    record Event(String date, String label) {}

    List<Event> events = new ArrayList<>();
    transient Map<String, RequestNode> byId;
    transient Map<String, List<Finding>> byStep, byRule;
    private transient Coverage cachedCoverage;

    void reindex() {
        byId = new HashMap<>();
        byStep = new HashMap<>();
        byRule = new HashMap<>();
        for (Finding f : findings)
            for (String key : f.rules) byRule.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        for (RequestNode n : nodes) byId.put(n.id, n);
        for (Finding f : findings)
            for (String key : f.steps) byStep.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
    }

    static boolean dated(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return false;
        try {
            return java.time.LocalDate.parse(value).getYear() > 0;
        } catch (java.time.DateTimeException ex) {
            return false;
        }
    }

    static String order(String date) {
        return dated(date) ? date : "";
    }

    static void checkDate(String date, String initial) {
        require(dated(date), "Enter a valid calendar date (YYYY-MM-DD).");
        require(
                initial == null || (dated(initial) && date.compareTo(initial) >= 0),
                "Retest cannot precede the initial review.");
    }

    List<Rule> rules() {
        return nodes.stream().flatMap(n -> n.rules.stream()).toList();
    }

    List<Finding> forRule(String id) {
        if (byRule == null) reindex();
        return byRule.getOrDefault(id, List.of());
    }

    String current(Rule r) {
        String date = "", value = r.outcome;
        for (Finding f : forRule(r.id))
            for (Retest t : f.retests)
                if (t.rules.contains(r.id) && dated(t.date) && t.date.compareTo(date) >= 0) {
                    value =
                            t.date.equals(date) && !value.equals(t.outcome)
                                    ? "Conflicting reviews"
                                    : t.outcome;
                    date = t.date;
                }
        return value;
    }

    String projectId = id();
    String name = "New engagement",
            client = "",
            scope = "",
            environment = "",
            build = "",
            reviewer = "";
    List<RequestNode> nodes = new ArrayList<>();
    List<Finding> findings = new ArrayList<>();

    record Connection(String target, String label, String confidence) {}

    record Rule(
            String reference,
            String category,
            String expected,
            String observed,
            String progress,
            String outcome,
            String confidence,
            String id) {
        Rule(
                String ref,
                String cat,
                String exp,
                String obs,
                String progress,
                String outcome,
                String confidence) {
            this(ref, cat, exp, obs, progress, outcome, confidence, Assessment.id());
        }
    }

    record Retest(
            String date,
            String build,
            String reviewer,
            String status,
            String notes,
            List<String> evidence,
            List<String> rules,
            String outcome) {
        Retest(
                String date,
                String build,
                String reviewer,
                String status,
                String notes,
                List<String> evidence) {
            this(date, build, reviewer, status, notes, evidence, List.of(), OUTCOME[0]);
        }

        Retest {
            rules = rules == null ? List.of() : List.copyOf(rules);
            outcome = outcome == null ? OUTCOME[0] : outcome;
            evidence = List.copyOf(evidence);
        }
    }

    record Finding(
            String id,
            String reference,
            String title,
            String classification,
            String severity,
            String cvss,
            String component,
            String impact,
            String expected,
            String observed,
            String remediation,
            String developer,
            String reviewer,
            String date,
            String build,
            List<String> steps,
            List<String> evidence,
            List<Retest> retests,
            List<String> rules) {
        Finding(
                String id,
                String reference,
                String title,
                String classification,
                String severity,
                String cvss,
                String component,
                String impact,
                String expected,
                String observed,
                String remediation,
                String developer,
                String reviewer,
                String date,
                String build,
                List<String> steps,
                List<String> evidence,
                List<Retest> retests) {
            this(
                    id,
                    reference,
                    title,
                    classification,
                    severity,
                    cvss,
                    component,
                    impact,
                    expected,
                    observed,
                    remediation,
                    developer,
                    reviewer,
                    date,
                    build,
                    steps,
                    evidence,
                    retests,
                    List.of());
        }

        Finding {
            rules = rules == null ? List.of() : List.copyOf(rules);
            steps = List.copyOf(steps);
            evidence = List.copyOf(evidence);
            retests = retests.stream().sorted(Comparator.comparing(t -> order(t.date))).toList();
        }

        String status() {
            if (retests.isEmpty()) return STATUS[0];
            Retest latest = retests.get(retests.size() - 1);
            return dated(latest.date()) ? latest.status() : "Unable to Verify";
        }

        Finding withRetest(Retest retest) {
            List<Retest> history = new ArrayList<>(retests);
            history.add(retest);
            return new Finding(
                    id,
                    reference,
                    title,
                    classification,
                    severity,
                    cvss,
                    component,
                    impact,
                    expected,
                    observed,
                    remediation,
                    developer,
                    reviewer,
                    date,
                    build,
                    steps,
                    evidence,
                    history,
                    rules);
        }

        @Override
        public String toString() {
            return reference + " · " + title;
        }
    }

    Assessment copy() {
        Assessment a = new Assessment();
        a.projectId = projectId;
        a.retention = retention;
        a.snapshotName = snapshotName;
        a.folded.addAll(folded);
        a.annotations.putAll(annotations);
        a.events.addAll(events);
        a.name = name;
        a.client = client;
        a.scope = scope;
        a.environment = environment;
        a.build = build;
        a.reviewer = reviewer;
        for (RequestNode node : nodes) a.nodes.add(node.copy());
        a.findings.addAll(findings);
        return a;
    }

    RequestNode node(String key) {
        if (key == null) return null;
        if (byId == null || byId.size() != nodes.size()) reindex();
        return byId.get(key);
    }

    Stream<Evidence> evidence() {
        return nodes.stream().flatMap(n -> n.evidence.stream());
    }

    List<Finding> linked(RequestNode n) {
        if (byStep == null) reindex();
        return byStep.getOrDefault(n.id, List.of());
    }

    void remove(RequestNode node) {
        reindex();
        if (!linked(node).isEmpty())
            throw new IllegalArgumentException("Unlink the step from findings first.");
        node.evidence.forEach(e -> annotations.remove(e.id()));
        nodes.remove(node);
        cachedCoverage = null;
        byStep = null;
        byId = null;
        byRule = null;
        for (RequestNode n : nodes) n.links.removeIf(c -> c.target.equals(node.id));
    }

    record Coverage(long reviewed, long planned, long inProgress) {
        String label() {
            return planned == 0 ? "—" : reviewed + "/" + planned;
        }
    }

    static Coverage coverage(Stream<Rule> stream) {
        return coverage(stream::iterator);
    }

    static Coverage coverage(Iterable<Rule> rules) {
        long reviewed = 0, planned = 0, inProgress = 0;
        for (Rule rule : rules) {
            String progress = rule.progress;
            if (REVIEW[3].equals(progress)) continue;
            planned++;
            if (REVIEW[2].equals(progress)) reviewed++;
            else if (REVIEW[1].equals(progress)) inProgress++;
        }
        return new Coverage(reviewed, planned, inProgress);
    }

    // Structural and rule edits finish in refresh(). Layout, zoom and notes leave counts intact.
    void refreshCoverage() {
        long reviewed = 0, planned = 0, inProgress = 0;
        for (RequestNode node : nodes) {
            Coverage step = coverage(node.rules);
            node.coverageLabel = step.label();
            reviewed += step.reviewed;
            planned += step.planned;
            inProgress += step.inProgress;
        }
        cachedCoverage = new Coverage(reviewed, planned, inProgress);
    }

    Coverage coverage() {
        if (cachedCoverage == null) refreshCoverage();
        return cachedCoverage;
    }

    // A map import is staged before being committed. Never merge clients by accident.
    void validate() {
        validate(true);
    }

    // Existing immutable snapshots have already been verified on load.
    void validate(boolean verifyBytes) {
        require(
                schema == 3 && projectId != null && !projectId.isBlank(),
                "Unsupported project format");
        require(
                name != null
                        && !name.isBlank()
                        && client != null
                        && scope != null
                        && build != null
                        && environment != null
                        && reviewer != null,
                "Invalid project metadata");
        require(
                retention >= 1
                        && retention <= 30
                        && folded != null
                        && annotations != null
                        && events != null
                        && snapshotName != null,
                "Invalid project settings");
        Map<String, String> ruleOwners = new HashMap<>();
        Set<String> ids = new HashSet<>(), refs = new HashSet<>();
        Map<String, String> owners = new HashMap<>();
        for (RequestNode n : nodes) {
            require(
                    n.id != null && !n.id.isBlank() && ids.add(n.id),
                    "Duplicate or missing node ID");
            require(
                    n.x == RequestNode.coordinate(n.x) && n.y == RequestNode.coordinate(n.y),
                    "Invalid position");
            require(
                    n.title != null
                            && n.notes != null
                            && n.role != null
                            && n.alias != null
                            && n.environment != null
                            && n.before != null
                            && n.after != null
                            && valid(CONFIDENCE, n.confidence),
                    "Invalid step");
            require(n.group != null, "Missing group");
            for (Rule r : n.rules) {
                require(
                        r.id != null && !r.id.isBlank() && ruleOwners.put(r.id, n.id) == null,
                        "Duplicate or missing requirement ID");
                require(
                        r.reference != null
                                && r.category != null
                                && !r.category.isBlank()
                                && r.expected != null
                                && r.observed != null
                                && valid(REVIEW, r.progress)
                                && valid(OUTCOME, r.outcome)
                                && valid(CONFIDENCE, r.confidence),
                        "Invalid requirement");
            }
            int http = 0;
            for (Evidence e : n.evidence) {
                if (verifyBytes) e.verify();
                require(owners.put(e.id(), n.id) == null, "Duplicate evidence ID");
                if (e.http()) {
                    require((http++ == 0) == e.original(), "Invalid original or revision order");
                }
            }
        }
        for (RequestNode n : nodes) {
            Set<String> targets = new HashSet<>();
            for (Connection c : n.links)
                require(
                        ids.contains(c.target)
                                && !n.id.equals(c.target)
                                && targets.add(c.target)
                                && c.label != null
                                && valid(CONFIDENCE, c.confidence),
                        "Invalid connection");
        }
        for (var entry : annotations.entrySet()) {
            Annotation v = entry.getValue();
            require(
                    owners.containsKey(entry.getKey())
                            && v != null
                            && v.note() != null
                            && v.reviewer() != null,
                    "Invalid evidence annotation");
        }
        for (Event e : events)
            require(e != null && e.label != null && e.date != null, "Invalid activity");
        Set<String> keys = new HashSet<>();
        for (Finding f : findings) {
            require(
                    f.id != null
                            && keys.add(f.id)
                            && !f.reference.isBlank()
                            && refs.add(f.reference)
                            && !f.title.isBlank()
                            && valid(SEVERITY, f.severity)
                            && !f.steps.isEmpty()
                            && ids.containsAll(f.steps),
                    "Check finding ID, title and linked steps");
            require(
                    new HashSet<>(f.steps).size() == f.steps.size()
                            && new HashSet<>(f.rules).size() == f.rules.size(),
                    "Duplicate finding links");
            try {
                checkDate(f.date, null);
                for (Retest t : f.retests) checkDate(t.date, f.date);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(
                        "Check dates for " + f.reference + ". " + ex.getMessage(), ex);
            }
            List.of(
                    f.classification,
                    f.cvss,
                    f.component,
                    f.impact,
                    f.expected,
                    f.observed,
                    f.remediation,
                    f.developer,
                    f.reviewer,
                    f.build);
            require(
                    f.evidence.stream().allMatch(k -> f.steps.contains(owners.getOrDefault(k, ""))),
                    "Link each original evidence item to a selected step");
            require(
                    f.rules.stream()
                            .allMatch(k -> f.steps.contains(ruleOwners.getOrDefault(k, ""))),
                    "Each linked rule must belong to a selected step.");
            for (Retest t : f.retests) {
                require(
                        f.rules.containsAll(t.rules) && valid(OUTCOME, t.outcome),
                        "A retest still references this rule.");
                require(
                        valid(STATUS, t.status)
                                && t.notes != null
                                && t.build != null
                                && t.reviewer != null
                                && !t.evidence.isEmpty()
                                && t.evidence.stream()
                                        .allMatch(
                                                k -> f.steps.contains(owners.getOrDefault(k, ""))),
                        "Retest evidence must belong to a linked step");
            }
        }
    }

    static boolean valid(String[] values, String value) {
        return Arrays.asList(values).contains(value);
    }

    static void require(boolean ok, String error) {
        if (!ok) throw new IllegalArgumentException(error);
    }
}
