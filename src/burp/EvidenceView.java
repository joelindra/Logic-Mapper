package burp;

import static burp.Ui.*;

import java.awt.*;

import javax.swing.*;

final class EvidenceView {
    static Component view(Evidence e) {
        JTabbedPane pane = new JTabbedPane();
        pane.addTab(
                e.http() ? "Request" : "Attachment", Comparison.lazy(() -> Comparison.preview(e)));
        if (e.response() != null)
            pane.addTab("Response", Comparison.lazy(() -> Comparison.responseText(e)));
        pane.addTab("Details", new JScrollPane(read(Comparison.metadata(e))));
        return pane;
    }
}
