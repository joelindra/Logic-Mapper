package burp;

import static burp.Ui.*;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.EditorOptions;

import java.awt.*;
import java.util.Base64;

import javax.swing.*;

final class EvidenceView {
    static JTabbedPane view(MontoyaApi api, Evidence e) {
        JTabbedPane pane = new JTabbedPane();
        if (e.http()) {
            pane.addTab("Request", Comparison.lazy(e::bytes, data -> request(api, e, data)));
            if (e.response() != null)
                pane.addTab(
                        "Response",
                        Comparison.lazy(
                                () -> Base64.getDecoder().decode(e.response()),
                                data -> response(api, data)));
        } else {
            pane.addTab("Attachment", Comparison.lazy(() -> Comparison.preview(e)));
        }
        pane.addTab("Details", new JScrollPane(read(Comparison.metadata(e))));
        return pane;
    }

    private static Component request(MontoyaApi api, Evidence e, byte[] data) {
        try {
            var service = HttpService.httpService(e.host(), e.port(), e.tls());
            var message = HttpRequest.httpRequest(service, ByteArray.byteArray(data));
            var editor = api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
            editor.setRequest(message);
            return editor.uiComponent();
        } catch (RuntimeException ex) {
            return fallback(data);
        }
    }

    private static Component response(MontoyaApi api, byte[] data) {
        try {
            var message = HttpResponse.httpResponse(ByteArray.byteArray(data));
            var editor = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
            editor.setResponse(message);
            return editor.uiComponent();
        } catch (RuntimeException ex) {
            return fallback(data);
        }
    }

    private static Component fallback(byte[] data) {
        return panel(
                new JScrollPane(read(Comparison.text(data))),
                new JLabel("Native editor unavailable. Showing a read-only text preview."),
                null);
    }
}
