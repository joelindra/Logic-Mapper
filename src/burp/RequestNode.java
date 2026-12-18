package burp;

import java.util.ArrayList;
import java.util.List;

final class RequestNode {
    static int coordinate(long value) {
        return (int) Math.max(0, Math.min(9_999_999, value));
    }

    String id = Assessment.id(), title = "Custom note", notes = "";
    String role = "",
            alias = "",
            environment = "",
            before = "",
            after = "",
            confidence = "Observed";
    String group = "";
    boolean locked, bookmarked;
    int x = 40, y = 60;
    List<Assessment.Connection> links = new ArrayList<>();
    List<Assessment.Rule> rules = new ArrayList<>();
    transient String coverageLabel = "—";
    List<Evidence> evidence = new ArrayList<>();

    Evidence original() {
        return evidence.stream().filter(Evidence::original).findFirst().orElse(null);
    }

    void connect(RequestNode to, String label, String confidence) {
        if (to != this && links.stream().noneMatch(c -> c.target().equals(to.id)))
            links.add(new Assessment.Connection(to.id, label, confidence));
    }

    boolean sameAs(RequestNode n) {
        return title.equals(n.title)
                && notes.equals(n.notes)
                && group.equals(n.group)
                && locked == n.locked
                && bookmarked == n.bookmarked
                && role.equals(n.role)
                && alias.equals(n.alias)
                && environment.equals(n.environment)
                && before.equals(n.before)
                && after.equals(n.after)
                && confidence.equals(n.confidence)
                && x == n.x
                && y == n.y
                && links.equals(n.links)
                && rules.equals(n.rules)
                && evidence.equals(n.evidence);
    }

    RequestNode copy() {
        RequestNode n = new RequestNode();
        n.id = id;
        n.group = group;
        n.locked = locked;
        n.bookmarked = bookmarked;
        n.title = title;
        n.notes = notes;
        n.role = role;
        n.alias = alias;
        n.environment = environment;
        n.before = before;
        n.after = after;
        n.confidence = confidence;
        n.x = x;
        n.y = y;
        n.links.addAll(links);
        n.evidence.addAll(evidence);
        n.rules.addAll(rules);
        return n;
    }

    @Override
    public String toString() {
        return title;
    }
}
