package burp;

import static burp.Ui.*;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.*;
import java.util.List;

import javax.swing.*;

final class LogicMapperCanvas extends JPanel {
    static final int W = 238, H = 130, GAP = 90, LANE = 206;
    static final String[] LAYERS = {
        "Business flow", "Actor & role", "Requirements", "Coverage", "Findings", "Retest"
    };
    final boolean[] visible = {true, true, true, true, true, true};
    final LogicMapperTab tab;
    private double zoom = 1;
    final Set<String> multi = new LinkedHashSet<>();
    final Map<RequestNode, Point> origins = new LinkedHashMap<>();
    private boolean space, snap;
    private Point panStart, panView, marquee;
    private Rectangle box;
    private Rectangle bounds;
    private final Map<String, RequestNode> representatives = new HashMap<>();
    private final Map<Long, List<RequestNode>> tiles = new HashMap<>();

    static long tile(int x, int y) {
        return ((long) (x / 256) << 32) | (y / 256 & 0xffffffffL);
    }

    void center(double x, double y) {
        if (!(getParent() instanceof JViewport v)) return;
        v.doLayout();
        Dimension size = v.getExtentSize();
        v.setViewPosition(
                new Point(
                        Math.max(0, Math.min(getWidth() - size.width, (int) x - size.width / 2)),
                        Math.max(
                                0,
                                Math.min(getHeight() - size.height, (int) y - size.height / 2))));
    }

    void fit() {
        if (bounds == null || !(getParent() instanceof JViewport v)) return;
        Dimension size = v.getExtentSize();
        if (size.width < 50 || size.height < 50) return;
        zoomTo(Math.min((size.width - 36.) / bounds.width, (size.height - 36.) / bounds.height));
        center(bounds.getCenterX() * zoom, bounds.getCenterY() * zoom);
    }

    private void zoomTo(double value) {
        double old = zoom;
        zoom = Math.min(2.5, value);
        firePropertyChange("zoom", old, zoom);
        layoutMap();
    }

    void expand(RequestNode n) {
        if (!n.group.isBlank() && tab.project.folded.contains(n.group))
            tab.change("Expand group", () -> tab.project.folded.remove(n.group));
    }

    List<RequestNode> picked() {
        return tab.project.nodes.stream()
                .filter(n -> multi.isEmpty() ? n.id.equals(tab.selection) : multi.contains(n.id))
                .toList();
    }

    void selectionMenu() {
        JPopupMenu menu = new JPopupMenu();
        List<RequestNode> nodes = picked();
        item(
                menu,
                "Select all visible",
                () -> {
                    multi.clear();
                    multi.addAll(positions.keySet());
                    repaint();
                });
        JCheckBoxMenuItem grid = new JCheckBoxMenuItem("Snap to grid", snap);
        grid.addActionListener(e -> snap = grid.isSelected());
        menu.add(grid);
        if (!nodes.isEmpty()) {
            menu.addSeparator();
            List<String> keys = nodes.stream().map(n -> n.id).toList();
            item(
                    menu,
                    "Group " + keys.size() + " steps…",
                    () -> {
                        String name =
                                JOptionPane.showInputDialog(this, "Group name", nodes.get(0).group);
                        if (name != null && !name.isBlank())
                            tab.change(
                                    "Group steps",
                                    keys,
                                    () -> nodes.forEach(n -> n.group = name.strip()));
                    });
            item(
                    menu,
                    "Ungroup",
                    () -> tab.change("Ungroup", keys, () -> nodes.forEach(n -> n.group = "")));
            boolean lock = nodes.stream().anyMatch(n -> !n.locked);
            item(
                    menu,
                    lock ? "Lock position" : "Unlock position",
                    () ->
                            tab.change(
                                    "Position lock",
                                    keys,
                                    () -> nodes.forEach(n -> n.locked = lock)));
            boolean mark = nodes.stream().anyMatch(n -> !n.bookmarked);
            item(
                    menu,
                    mark ? "Bookmark" : "Remove bookmark",
                    () ->
                            tab.change(
                                    "Bookmark",
                                    keys,
                                    () -> nodes.forEach(n -> n.bookmarked = mark)));
        }
        for (String group :
                tab.project.nodes.stream()
                        .map(n -> n.group)
                        .filter(g -> !g.isBlank())
                        .distinct()
                        .sorted()
                        .toList()) {
            boolean fold = !tab.project.folded.contains(group);
            item(
                    menu,
                    (fold ? "Collapse · " : "Expand · ") + group,
                    () ->
                            tab.change(
                                    "Toggle group",
                                    () -> {
                                        if (fold) tab.project.folded.add(group);
                                        else tab.project.folded.remove(group);
                                        multi.clear();
                                        tab.selection = null;
                                    }));
        }
        Rectangle rect = getVisibleRect();
        menu.show(this, rect.x + 10, rect.y + 10);
    }

    void arrange() {
        if (tab.presentation) return;
        if (tab.swim) tab.manualLayout();
        List<RequestNode> nodes = tab.project.nodes.stream().filter(n -> !n.locked).toList();
        tab.change(
                "Auto layout",
                nodes.stream().map(n -> n.id).toList(),
                () -> {
                    Set<Long> blocked = new HashSet<>();
                    int cols = Math.max(1, (int) Math.ceil(Math.sqrt(tab.project.nodes.size())));
                    int cellW = W + GAP, cellH = H + 78;
                    for (RequestNode n : tab.project.nodes)
                        if (n.locked) {
                            for (int i = Math.max(0, n.x / cellW - 1); i <= n.x / cellW + 1; i++)
                                for (int j = Math.max(0, n.y / cellH - 1);
                                        j <= n.y / cellH + 1;
                                        j++)
                                    if (new Rectangle(35 + i * cellW, 55 + j * cellH, W, H)
                                            .intersects(n.x, n.y, W, H))
                                        blocked.add((long) j * cols + i);
                        }
                    long index = 0;
                    for (RequestNode n : nodes) {
                        while (blocked.contains(index)) index++;
                        n.x = RequestNode.coordinate(35 + (index % cols) * cellW);
                        n.y = RequestNode.coordinate(55 + (index / cols) * cellH);
                        index++;
                    }
                });
        fit();
    }

    private void spaceAction(boolean down) {
        space = down;
        setCursor(Cursor.getPredefinedCursor(space ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
    }

    String connecting;
    private Point drag, mouse;
    private RequestNode moving;
    private int ox, oy;
    private boolean travelled;
    private final Map<String, Integer> lanes = new LinkedHashMap<>();
    final Map<String, Point> positions = new HashMap<>();
    private final List<Edge> edges = new ArrayList<>();

    record Edge(RequestNode from, Assessment.Connection link, Line2D line) {}

    LogicMapperCanvas(LogicMapperTab tab) {
        this.tab = tab;
        setFocusable(true);
        for (boolean down : new boolean[] {true, false}) {
            String key = down ? "pressed SPACE" : "released SPACE";
            getInputMap().put(KeyStroke.getKeyStroke(key), key);
            getActionMap()
                    .put(
                            key,
                            new AbstractAction() {
                                public void actionPerformed(ActionEvent e) {
                                    spaceAction(down);
                                }
                            });
        }
        addFocusListener(
                new FocusAdapter() {
                    public void focusLost(FocusEvent e) {
                        spaceAction(false);
                        panStart = null;
                    }
                });
        MouseAdapter actions =
                new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        requestFocusInWindow();
                        if ((space || SwingUtilities.isMiddleMouseButton(e))
                                && getParent() instanceof JViewport v) {
                            panStart =
                                    SwingUtilities.convertPoint(
                                            LogicMapperCanvas.this, e.getPoint(), v);
                            panView = v.getViewPosition();
                            return;
                        }
                        Point p = world(e.getPoint());
                        RequestNode n = hit(p);
                        if (e.isPopupTrigger() || SwingUtilities.isRightMouseButton(e)) {
                            if (!tab.presentation) {
                                if (n != null && !multi.contains(n.id)) multi.clear();
                                popup(e, p, n);
                            }
                            return;
                        }
                        if (tab.presentation) return;
                        if (n == null && e.isShiftDown()) {
                            Edge edge = edge(p);
                            if (edge != null)
                                tab.change(
                                        "Remove connection",
                                        List.of(edge.from.id),
                                        () -> edge.from.links.remove(edge.link));
                            else marquee = p;
                            return;
                        }
                        if (n != null && e.isShiftDown()) {
                            if (multi.isEmpty() && tab.selection != null) multi.add(tab.selection);
                            if (!multi.add(n.id)) multi.remove(n.id);
                            tab.select(
                                    multi.isEmpty()
                                            ? null
                                            : tab.project.node(multi.iterator().next()));
                            repaint();
                            return;
                        }
                        if (n == null || !multi.contains(n.id)) multi.clear();
                        if (n != null && (e.isControlDown() || e.isMetaDown())) {
                            connecting = n.id;
                            tab.select(n);
                            repaint();
                            return;
                        }
                        RequestNode from = tab.project.node(connecting);
                        connecting = null;
                        if (from != null && n != null && from != n) {
                            if (from.links.stream().noneMatch(c -> c.target().equals(n.id)))
                                tab.change(
                                        "Connect steps",
                                        List.of(from.id),
                                        () -> from.connect(n, "", "Observed"));
                            tab.select(n);
                            return;
                        }
                        tab.select(n);
                        if (n == null) {
                            marquee = p;
                            return;
                        }
                        if (!tab.swim && !n.locked) {
                            origins.clear();
                            for (RequestNode selected : picked())
                                if (!selected.locked)
                                    origins.put(selected, new Point(selected.x, selected.y));
                            moving = n;
                            drag = p;
                            ox = n.x;
                            oy = n.y;
                            travelled = false;
                        }
                    }

                    @Override
                    public void mouseDragged(MouseEvent e) {
                        if (panStart != null && getParent() instanceof JViewport v) {
                            Point now =
                                    SwingUtilities.convertPoint(
                                            LogicMapperCanvas.this, e.getPoint(), v);
                            center(
                                    panView.x + panStart.x - now.x + v.getWidth() / 2.,
                                    panView.y + panStart.y - now.y + v.getHeight() / 2.);
                            return;
                        }
                        if (marquee != null && !tab.presentation) {
                            box = new Rectangle(marquee);
                            box.add(world(e.getPoint()));
                            repaint();
                            return;
                        }
                        if (moving == null || tab.presentation) return;
                        Point p = world(e.getPoint());
                        if (!travelled) {
                            tab.checkpoint(
                                    "Move steps",
                                    origins.keySet().stream().map(n -> n.id).toList());
                            travelled = true;
                        }
                        int dx = p.x - drag.x, dy = p.y - drag.y;
                        if (snap) {
                            dx = Math.round((ox + dx) / 22f) * 22 - ox;
                            dy = Math.round((oy + dy) / 22f) * 22 - oy;
                        }
                        for (var item : origins.entrySet()) {
                            RequestNode n = item.getKey();
                            Point start = item.getValue();
                            n.x = RequestNode.coordinate((long) start.x + dx);
                            n.y = RequestNode.coordinate((long) start.y + dy);
                        }
                        layoutMap();
                        scrollRectToVisible(new Rectangle(e.getX() - 12, e.getY() - 12, 24, 24));
                    }

                    @Override
                    public void mouseReleased(MouseEvent e) {
                        panStart = null;
                        marquee = null;
                        if (box != null) {
                            for (var item : positions.entrySet()) {
                                Point pos = item.getValue();
                                if (box.intersects(pos.x, pos.y, W, H)) multi.add(item.getKey());
                            }
                            box = null;
                            tab.select(
                                    multi.isEmpty()
                                            ? null
                                            : tab.project.node(multi.iterator().next()));
                            repaint();
                        }
                        if (moving != null && travelled) tab.dirty();
                        origins.clear();
                        moving = null;
                    }

                    @Override
                    public void mouseMoved(MouseEvent e) {
                        mouse = world(e.getPoint());
                        if (connecting != null) repaint();
                    }

                    @Override
                    public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() == 2
                                && !tab.presentation
                                && SwingUtilities.isLeftMouseButton(e)) {
                            Point p = world(e.getPoint());
                            RequestNode n = hit(p);
                            if (n != null) tab.details.edit(n);
                            else if (edge(p) != null) editEdge(edge(p));
                        }
                    }

                    @Override
                    public void mouseWheelMoved(MouseWheelEvent e) {
                        if (e.isControlDown() || e.isMetaDown()) {
                            setZoom(
                                    zoom * Math.pow(1.12, -e.getPreciseWheelRotation()),
                                    e.getPoint());
                        } else if (getParent() instanceof JViewport v) {
                            JScrollPane scroll = (JScrollPane) v.getParent();
                            scroll.dispatchEvent(
                                    SwingUtilities.convertMouseEvent(
                                            LogicMapperCanvas.this, e, scroll));
                        }
                    }
                };
        addMouseListener(actions);
        addMouseMotionListener(actions);
        addMouseWheelListener(actions);
        for (String key : List.of("DELETE", "BACK_SPACE", "ESCAPE")) {
            getInputMap().put(KeyStroke.getKeyStroke(key), key);
            getActionMap()
                    .put(
                            key,
                            new AbstractAction() {
                                @Override
                                public void actionPerformed(ActionEvent e) {
                                    if ("ESCAPE".equals(key)) {
                                        multi.clear();
                                        box = null;
                                        marquee = null;
                                        connecting = null;
                                        repaint();
                                    } else if (!tab.presentation && tab.selected() != null)
                                        tab.delete(tab.selected());
                                }
                            });
        }
    }

    void reset() {
        connecting = null;
        moving = null;
        mouse = null;
        box = null;
        marquee = null;
        panStart = null;
        origins.clear();
    }

    Point world(Point p) {
        return new Point((int) (p.x / zoom), (int) (p.y / zoom));
    }

    double getZoom() {
        return zoom;
    }

    void repaintNote(RequestNode n) {
        if (tab.presentation
                || !visible[0]
                || zoom < .25
                || !n.before.isBlank()
                || !n.after.isBlank()
                || tab.project.folded.contains(n.group)) return;
        Point p = positions.get(n.id);
        if (p == null) return;
        repaint(
                (int) (p.x * zoom) - 2,
                (int) (p.y * zoom) - 2,
                (int) Math.ceil(W * zoom) + 4,
                (int) Math.ceil(H * zoom) + 4);
    }

    // Project switches restore the scale before laying out and focusing the new map.
    void resetProjectZoom() {
        updateZoom(1);
    }

    private void updateZoom(double z) {
        if (!Double.isFinite(z)) return;
        double previous = zoom;
        zoom = Math.max(previous < .3 ? Math.min(previous, .00001) : .3, Math.min(2.5, z));
        firePropertyChange("zoom", previous, zoom);
    }

    void setZoom(double z, Point anchor) {
        if (!(getParent() instanceof JViewport viewport)) {
            updateZoom(z);
            layoutMap();
            return;
        }
        Rectangle view = viewport.getViewRect();
        Point p =
                anchor == null
                        ? new Point((int) view.getCenterX(), (int) view.getCenterY())
                        : anchor;
        double previous = zoom;
        updateZoom(z);
        if (previous == zoom) return;
        double ratio = zoom / previous;
        layoutMap();
        // Apply each anchor before the next wheel event uses the current view position.
        viewport.doLayout();
        int x = (int) Math.round(view.x + p.x * (ratio - 1));
        int y = (int) Math.round(view.y + p.y * (ratio - 1));
        viewport.setViewPosition(
                new Point(
                        Math.max(0, Math.min(x, getWidth() - view.width)),
                        Math.max(0, Math.min(y, getHeight() - view.height))));
    }

    void focus(RequestNode n) {
        if (zoom < .5) zoomTo(1.0);
        Point p = positions.get(n.id);
        if (getParent() instanceof JViewport viewport) viewport.doLayout();
        if (p != null) center((p.x + W / 2.) * zoom, (p.y + H / 2.) * zoom);
    }

    static String role(RequestNode n) {
        return n.role.isBlank() ? "Unassigned" : n.role;
    }

    void layoutMap() {
        lanes.clear();
        positions.clear();
        tiles.clear();
        bounds = null;
        representatives.clear();
        edges.clear();
        int width = 1000, height = 600, index = 0;
        Map<String, RequestNode> byId = new HashMap<>();
        Map<String, Set<String>> outgoing = new HashMap<>();
        for (RequestNode n : tab.project.nodes) {
            byId.put(n.id, n);
            Set<String> targets = new HashSet<>();
            for (Assessment.Connection link : n.links) targets.add(link.target());
            outgoing.put(n.id, targets);
            if (!n.group.isBlank()
                    && tab.project.folded.contains(n.group)
                    && representatives.putIfAbsent(n.group, n) != null) continue;
            Point p = new Point(n.x, n.y);
            if (tab.swim) {
                int lane = lanes.computeIfAbsent(role(n), k -> lanes.size());
                p = new Point(44 + index * (W + GAP), lane * LANE + 48);
            }
            positions.put(n.id, p);
            if (bounds == null) bounds = new Rectangle(p.x, p.y, W, H);
            else bounds.add(new Rectangle(p.x, p.y, W, H));
            for (int tx = p.x / 256; tx <= (p.x + W) / 256; tx++)
                for (int ty = p.y / 256; ty <= (p.y + H) / 256; ty++)
                    tiles.computeIfAbsent(tile(tx * 256, ty * 256), k -> new ArrayList<>()).add(n);
            index++;
            width = Math.max(width, p.x + W + 80);
            height = Math.max(height, p.y + H + 70);
        }
        for (RequestNode n : tab.project.nodes)
            for (Assessment.Connection c : n.links) {
                RequestNode target = byId.get(c.target());
                if (target == null) continue;
                Point a = positions.get(n.id), b = positions.get(target.id);
                if (a == null) a = positions.get(representatives.get(n.group).id);
                if (b == null) b = positions.get(representatives.get(target.group).id);
                double dx = b.x - a.x, dy = b.y - a.y;
                double scale = Math.max(Math.abs(dx) / W, Math.abs(dy) / H);
                if (scale < 1) continue;
                double x = dx / scale / 2, y = dy / scale / 2;
                // Separate opposite directions with two parallel, individually clickable lanes.
                double offsetX = 0, offsetY = 0;
                if (outgoing.get(target.id).contains(n.id)) {
                    if (Math.abs(dx) / W >= Math.abs(dy) / H) offsetY = Math.copySign(12, dx);
                    else offsetX = -Math.copySign(12, dy);
                }
                edges.add(
                        new Edge(
                                n,
                                c,
                                new Line2D.Double(
                                        a.x + boundary(W, x, offsetX),
                                        a.y + boundary(H, y, offsetY),
                                        b.x + boundary(W, -x, offsetX),
                                        b.y + boundary(H, -y, offsetY))));
            }
        multi.retainAll(positions.keySet());
        if (tab.mini != null) tab.mini.repaint();
        setPreferredSize(new Dimension((int) (width * zoom), (int) (height * zoom)));
        revalidate();
        repaint();
    }

    private static double boundary(int size, double delta, double offset) {
        double position = size / 2.0 + delta + offset;
        return offset == 0 ? position : Math.max(8, Math.min(size - 8, position));
    }

    RequestNode hit(Point p) {
        List<RequestNode> nodes = tiles.getOrDefault(tile(p.x, p.y), List.of());
        for (int i = nodes.size() - 1; i >= 0; i--) {
            RequestNode n = nodes.get(i);
            Point at = positions.get(n.id);
            if (at != null && new Rectangle(at.x, at.y, W, H).contains(p)) return n;
        }
        return null;
    }

    Edge edge(Point p) {
        Edge closest = null;
        double distance = 8 / zoom;
        if (visible[0])
            for (Edge edge : edges) {
                double d = edge.line.ptSegDist(p);
                if (d < distance) {
                    closest = edge;
                    distance = d;
                }
            }
        return closest;
    }

    private void editEdge(Edge edge) {
        Form f = new Form();
        JTextField label = f.line("Relationship", edge.link.label());
        var confidence = f.choice("Confidence", Assessment.CONFIDENCE, edge.link.confidence());
        if (f.ok(this, "Edit connection"))
            tab.change(
                    "Edit connection",
                    List.of(edge.from.id),
                    () ->
                            edge.from.links.set(
                                    edge.from.links.indexOf(edge.link),
                                    new Assessment.Connection(
                                            edge.link.target(),
                                            label.getText(),
                                            value(confidence))));
    }

    private void item(JPopupMenu menu, String label, Runnable r) {
        JMenuItem i = new JMenuItem(label);
        i.addActionListener(e -> r.run());
        menu.add(i);
    }

    private void popup(MouseEvent e, Point p, RequestNode n) {
        JPopupMenu menu = new JPopupMenu();
        if (n != null) {
            tab.select(n);
            item(menu, "Edit step & context", () -> tab.details.edit(n));
            item(menu, "Selection options…", this::selectionMenu);
            item(
                    menu,
                    "Connect to…",
                    () -> {
                        connecting = n.id;
                        repaint();
                    });
            item(menu, "Link finding…", () -> tab.review.editFinding(null));
            if (n.original() != null && !"Mock".equals(n.original().kind())) {
                menu.addSeparator();
                item(
                        menu,
                        "Send original to Repeater",
                        () ->
                                tab.api
                                        .repeater()
                                        .sendToRepeater(n.original().message().request(), n.title));
                item(
                        menu,
                        "Send original to Intruder",
                        () -> tab.api.intruder().sendToIntruder(n.original().message().request()));
            }
            menu.addSeparator();
            item(menu, "Delete step", () -> tab.delete(n));
        } else {
            Edge edge = edge(p);
            if (edge != null) {
                item(menu, "Edit connection", () -> editEdge(edge));
                item(
                        menu,
                        "Remove connection",
                        () ->
                                tab.change(
                                        "Remove connection",
                                        List.of(edge.from.id),
                                        () -> edge.from.links.remove(edge.link)));
            } else item(menu, "Add custom note", () -> tab.note(p));
        }
        menu.show(this, e.getX(), e.getY());
    }

    private static Color mix(Color bg, Color fg, double f) {
        return new Color(
                (int) (bg.getRed() * (1 - f) + fg.getRed() * f),
                (int) (bg.getGreen() * (1 - f) + fg.getGreen() * f),
                (int) (bg.getBlue() * (1 - f) + fg.getBlue() * f));
    }

    private static String fit(Graphics2D g, String text, int width) {
        FontMetrics fm = g.getFontMetrics();
        if (fm.stringWidth(text) <= width) return text;
        int end = Math.min(80, text.length());
        while (end > 0 && fm.stringWidth(text.substring(0, end) + "…") > width) end--;
        return text.substring(0, end) + "…";
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.scale(zoom, zoom);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color bg = getBackground(), fg = UIManager.getColor("Label.foreground");
        Color accent = bg.getRed() > 145 ? new Color(29, 93, 163) : new Color(123, 194, 255);
        Color muted = mix(bg, fg, .72);
        Rectangle clip = g.getClipBounds();
        g.setColor(mix(bg, fg, .12));
        if (zoom > .55)
            for (int x = clip.x / 22 * 22; x < clip.getMaxX(); x += 22)
                for (int y = clip.y / 22 * 22; y < clip.getMaxY(); y += 22) g.fillRect(x, y, 2, 2);
        if (tab.project.nodes.isEmpty()) {
            g.setColor(muted);
            g.drawString(
                    tab.presentation
                            ? "Empty flow"
                            : "Send requests from Burp or add a note to start.",
                    38,
                    58);
        }
        int laneLabelX = world(getVisibleRect().getLocation()).x + 16;
        if (tab.swim)
            lanes.forEach(
                    (name, i) -> {
                        g.setColor(mix(bg, accent, .09));
                        g.fillRect(clip.x, i * LANE, clip.width, 34);
                        g.setColor(accent);
                        g.drawString(
                                tab.presentation || !visible[1] ? "Actor " + (i + 1) : name,
                                laneLabelX,
                                i * LANE + 22);
                    });
        if (visible[0])
            for (Edge e : edges) {
                if (!clip.intersectsLine(e.line)) continue;
                Line2D l = e.line;
                boolean inferred = "Assumed".equals(e.link.confidence());
                g.setColor(inferred ? muted : accent);
                g.setStroke(
                        inferred
                                ? new BasicStroke(1.6f, 0, 0, 10, new float[] {6, 5}, 0)
                                : new BasicStroke(2));
                g.draw(l);
                double a = Math.atan2(l.getY2() - l.getY1(), l.getX2() - l.getX1());
                g.setStroke(new BasicStroke(2));
                for (double d : new double[] {a - .48, a + .48})
                    g.draw(
                            new Line2D.Double(
                                    l.getX2(),
                                    l.getY2(),
                                    l.getX2() - 11 * Math.cos(d),
                                    l.getY2() - 11 * Math.sin(d)));
                if (zoom >= .5 && !tab.presentation && !e.link.label().isBlank()) {
                    g.setFont(getFont().deriveFont(11f));
                    String text = fit(g, e.link.label(), GAP - 4);
                    int labelWidth = g.getFontMetrics().stringWidth(text);
                    int labelX = (int) (l.getX1() + l.getX2() - labelWidth) / 2;
                    int labelY = (int) (l.getY1() + l.getY2()) / 2 - 6;
                    Color ink = g.getColor();
                    g.setColor(bg);
                    g.fillRoundRect(labelX - 3, labelY - 11, labelWidth + 6, 14, 6, 6);
                    g.setColor(ink);
                    g.drawString(text, labelX, labelY);
                }
            }
        if (connecting != null && mouse != null && positions.containsKey(connecting)) {
            Point p = positions.get(connecting);
            g.setColor(accent);
            g.drawLine(p.x + W / 2, p.y + H / 2, mouse.x, mouse.y);
        }
        int i = 0;
        for (RequestNode n : tab.project.nodes) {
            i++;
            Point p = positions.get(n.id);
            if (p == null || !clip.intersects(p.x - 4, p.y - 4, W + 8, H + 8)) continue;
            boolean selected = n.id.equals(tab.selection) || multi.contains(n.id);
            if (zoom < .25) {
                g.setColor(selected ? accent : muted);
                g.fillRect(p.x, p.y, W, H);
                continue;
            }
            int x = p.x, y = p.y;
            g.setColor(mix(bg, accent, selected ? .14 : .045));
            g.fillRoundRect(x, y, W, H, 14, 14);
            g.setStroke(new BasicStroke(selected ? 2.5f : 1.2f));
            g.setColor(selected ? accent : mix(bg, fg, .35));
            g.drawRoundRect(x, y, W, H, 14, 14);
            Color category = accent;
            if (visible[1] && !tab.presentation && !n.role.isBlank()) {
                float hue = (float) Math.floorMod(n.role.hashCode(), 360) / 360;
                category = Color.getHSBColor(hue, .62f, bg.getRed() > 145 ? .47f : .96f);
            }
            g.setColor(category);
            g.fillRoundRect(x + 1, y + 12, 4, H - 24, 4, 4);
            g.setFont(getFont().deriveFont(Font.BOLD, 12f));
            String context =
                    tab.presentation
                            ? "Step " + i
                            : "#" + i + "  " + (visible[1] ? role(n) : "") + "  ·  " + n.confidence;
            g.drawString(fit(g, context, W - 24), x + 12, y + 20);
            g.setFont(getFont().deriveFont(Font.BOLD, 14f));
            g.setColor(fg);
            String title =
                    tab.presentation || !visible[0]
                            ? (n.original() == null ? "Note" : "HTTP record")
                            : n.title;
            if (!tab.presentation) {
                String prefix = (n.bookmarked ? "★ " : "") + (n.locked ? "▣ " : "");
                if (!n.group.isBlank() && tab.project.folded.contains(n.group))
                    title = "⊞ " + n.group;
                title = prefix + title;
            }
            g.drawString(fit(g, title, W - 24), x + 12, y + 43);
            g.setFont(getFont().deriveFont(12f));
            g.setColor(muted);
            if (!tab.presentation && visible[0]) {
                String state =
                        n.before.isBlank() && n.after.isBlank()
                                ? (n.notes.isBlank() ? "" : "● Notes")
                                : n.before + " → " + n.after;
                if (!n.group.isBlank())
                    state =
                            tab.project.folded.contains(n.group)
                                    ? "Collapsed group · "
                                            + tab.project.nodes.stream()
                                                    .filter(other -> other.group.equals(n.group))
                                                    .count()
                                            + " steps"
                                    : n.group + " · " + state;
                g.drawString(fit(g, state, W - 24), x + 12, y + 63);
            }
            String info =
                    visible[2]
                            ? n.rules.size() + (n.rules.size() == 1 ? " rule   " : " rules   ")
                            : "";
            if (visible[3]) info += "Reviewed " + n.coverageLabel;
            g.drawString(info, x + 12, y + 88);
            List<Assessment.Finding> findings = tab.project.linked(n);
            if (!findings.isEmpty()) {
                String s = overlay(findings, visible[4], visible[5]);
                g.setFont(getFont().deriveFont(Font.BOLD, 11f));
                g.setColor(accent);
                g.drawString(fit(g, s, W - 24), x + 12, y + 113);
            }
        }
        if (box != null) {
            g.setColor(accent);
            g.draw(box);
        }
        g.dispose();
    }

    static String overlay(
            List<Assessment.Finding> findings, boolean showFinding, boolean showRetest) {
        var first = findings.get(0);
        String result = "";
        if (showFinding)
            result =
                    findings.size() == 1
                            ? "1 finding · " + first.severity()
                            : findings.size() + " findings";
        if (showRetest) {
            boolean same = findings.stream().allMatch(f -> first.status().equals(f.status()));
            result += (result.isEmpty() ? "" : " · ") + (same ? first.status() : "Mixed status");
        }
        return result;
    }
}
