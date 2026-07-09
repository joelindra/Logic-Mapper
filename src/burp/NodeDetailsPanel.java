package burp;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.*;

public class NodeDetailsPanel extends JPanel {
    private RequestNode currentNode;

    private final CardLayout cardLayout;
    private final JPanel cardsPanel;

    // Components in details view
    private final JLabel titleLabel;
    private final HttpRequestEditor requestEditor;
    private final HttpResponseEditor responseEditor;
    private final JTextArea notesArea;
    private boolean isUpdating = false;

    public NodeDetailsPanel(MontoyaApi api, LogicMapperCanvas canvas) {
        setLayout(new BorderLayout());
        setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, new Color(200, 200, 200)));

        cardLayout = new CardLayout();
        cardsPanel = new JPanel(cardLayout);

        // Card 1: Placeholder
        JPanel placeholderPanel = new JPanel(new GridBagLayout());
        JTextPane placeholderLabel = new JTextPane();
        placeholderLabel.setText("Select a request node\nto view HTTP details and notes here.");
        placeholderLabel.setEditable(false);
        placeholderLabel.setFocusable(false);
        placeholderLabel.setOpaque(false);
        placeholderLabel.setFont(new Font("Arial", Font.PLAIN, 12));
        placeholderLabel.setForeground(new Color(120, 120, 120));

        SimpleAttributeSet center = new SimpleAttributeSet();
        StyleConstants.setAlignment(center, StyleConstants.ALIGN_CENTER);
        placeholderLabel.getStyledDocument().setParagraphAttributes(0, placeholderLabel.getText().length(), center, false);

        placeholderPanel.add(placeholderLabel);

        // Card 2: Details Panel
        JPanel detailsContentPanel = new JPanel(new BorderLayout(5, 5));
        detailsContentPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        titleLabel = new JLabel("Node Details");
        titleLabel.setFont(new Font("Arial", Font.BOLD, 14));
        titleLabel.setForeground(new Color(50, 50, 50));
        titleLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 10, 0));
        detailsContentPanel.add(titleLabel, BorderLayout.NORTH);

        JTabbedPane tabbedPane = new JTabbedPane();

        // Editors
        requestEditor = api.userInterface().createHttpRequestEditor();
        responseEditor = api.userInterface().createHttpResponseEditor();

        // Notes area
        notesArea = new JTextArea();
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        notesArea.setFont(new Font("Arial", Font.PLAIN, 12));
        JScrollPane notesScroll = new JScrollPane(notesArea);

        // Add DocumentListener to sync notes
        notesArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) { syncNotes(); }
            @Override
            public void removeUpdate(DocumentEvent e) { syncNotes(); }
            @Override
            public void changedUpdate(DocumentEvent e) { syncNotes(); }

            private void syncNotes() {
                if (currentNode != null && !isUpdating) {
                    currentNode.setNotes(notesArea.getText());
                    canvas.repaint();
                }
            }
        });

        tabbedPane.addTab("Request", requestEditor.uiComponent());
        tabbedPane.addTab("Response", responseEditor.uiComponent());
        tabbedPane.addTab("Notes", notesScroll);

        detailsContentPanel.add(tabbedPane, BorderLayout.CENTER);

        cardsPanel.add(placeholderPanel, "PLACEHOLDER");
        cardsPanel.add(detailsContentPanel, "DETAILS");

        add(cardsPanel, BorderLayout.CENTER);

        // Show placeholder initially
        cardLayout.show(cardsPanel, "PLACEHOLDER");
    }

    public void saveCurrentNodeEdits() {
        if (currentNode != null && !isUpdating) {
            try {
                // Retrieve the updated request and response from editors
                burp.api.montoya.http.message.requests.HttpRequest currentReq = requestEditor.getRequest();
                burp.api.montoya.http.message.responses.HttpResponse currentResp = responseEditor.getResponse();

                burp.api.montoya.http.message.HttpRequestResponse newMsg =
                    burp.api.montoya.http.message.HttpRequestResponse.httpRequestResponse(currentReq, currentResp);
                currentNode.setMessage(newMsg);
            } catch (Throwable ex) {
                // Safeguard against empty or incomplete requests
            }
        }
    }

    public void showNode(RequestNode node) {
        saveCurrentNodeEdits();
        this.currentNode = node;
        if (node == null) {
            cardLayout.show(cardsPanel, "PLACEHOLDER");
        } else {
            isUpdating = true;

            titleLabel.setText(node.getDisplayName());
            requestEditor.setRequest(node.getMessage().request());

            if (node.getMessage().response() != null) {
                responseEditor.setResponse(node.getMessage().response());
            } else {
                responseEditor.setResponse(null);
            }

            notesArea.setText(node.getNotes() != null ? node.getNotes() : "");

            isUpdating = false;

            cardLayout.show(cardsPanel, "DETAILS");
        }
    }
}
