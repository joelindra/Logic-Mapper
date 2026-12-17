package burp;

import java.awt.*;
import java.awt.event.*;

import javax.swing.*;

final class MiniMap extends JComponent {
    final LogicMapperCanvas canvas;
    final JViewport viewport;

    MiniMap(LogicMapperCanvas canvas, JViewport viewport) {
        this.canvas = canvas;
        this.viewport = viewport;
        setPreferredSize(new Dimension(146, 116));
        setToolTipText("Click or drag to navigate");
        viewport.addChangeListener(e -> repaint());
        MouseAdapter handler =
                new MouseAdapter() {
                    public void mousePressed(MouseEvent e) {
                        moveTo(e);
                    }

                    public void mouseDragged(MouseEvent e) {
                        moveTo(e);
                    }
                };
        addMouseListener(handler);
        addMouseMotionListener(handler);
    }

    double scale() {
        return Math.min(
                (getWidth() - 12.) / Math.max(1, canvas.getWidth()),
                (getHeight() - 12.) / Math.max(1, canvas.getHeight()));
    }

    void moveTo(MouseEvent e) {
        double s = scale();
        if (s <= 0) return;
        canvas.center((e.getX() - 6) / s, (e.getY() - 6) / s);
    }

    protected void paintComponent(Graphics g) {
        double scale = scale();
        if (scale <= 0) return;
        g.setColor(UIManager.getColor("Panel.background"));
        g.fillRect(0, 0, getWidth(), getHeight());
        Graphics2D p = (Graphics2D) g.create();
        p.translate(6, 6);
        double s = scale * canvas.getZoom();
        p.setColor(UIManager.getColor("Label.foreground"));
        for (Point at : canvas.positions.values())
            p.fillRect(
                    (int) (s * at.x),
                    (int) (s * at.y),
                    Math.max(2, (int) (s * LogicMapperCanvas.W)),
                    Math.max(2, (int) (s * LogicMapperCanvas.H)));
        Rectangle view = viewport.getViewRect();
        p.setColor(new Color(47, 139, 221));
        p.setStroke(new BasicStroke(2));
        p.drawRect(
                (int) (view.x * scale),
                (int) (view.y * scale),
                Math.max(3, (int) (view.width * scale)),
                Math.max(3, (int) (view.height * scale)));
        p.dispose();
    }
}
