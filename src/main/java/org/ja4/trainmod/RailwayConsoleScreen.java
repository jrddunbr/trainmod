package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import org.ja4.trainmod.TrafficPanelLayout.Point;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

final class RailwayConsoleScreen extends Screen {
    private record Track(List<Point> points, TrafficDiagram.Edge edge, int continuation) {
        Track(List<Point> points, TrafficDiagram.Edge edge) { this(points, edge, 0); }
    }
    private record Caption(String text, int x, int y, int color) {}

    private final String token;
    private RailwayConsole.Page page;
    private final List<Track> tracks = new ArrayList<>();
    private final java.util.Set<TrafficDiagram.Edge> buffers = new java.util.HashSet<>();
    private EditBox field;
    private Point[] positions = new Point[0];
    private boolean[] connected = new boolean[0];
    private int listPage;
    private int refresh;
    private int left;
    private int top;
    private int span;
    private int panelHeight;
    private int scrollX, scrollY, overflowX, overflowY, dragAxis;

    private RailwayConsoleScreen(RailwayConsole.View view) {
        super(Component.literal("Railway"));
        token = view.token();
        page = RailwayConsole.decode(view);
    }

    static void receive(RailwayConsole.View view) {
        var gui = Minecraft.getInstance().gui;
        if (gui.screen() instanceof RailwayConsoleScreen screen && screen.token.equals(view.token())) {
            var updated = RailwayConsole.decode(view);
            var focused = screen.field != null && screen.field.isFocused();
            screen.page = updated;
            screen.rebuildWidgets();
            if (focused && screen.field != null) screen.setInitialFocus(screen.field);
        } else {
            gui.setScreen(new RailwayConsoleScreen(view));
        }
    }

    @Override
    public void onClose() {
        send(-2);
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public boolean isInGameUi() { return true; }

    @Override
    public void tick() {
        if (page.refresh() && ++refresh >= 20) {
            send(-1);
            refresh = 0;
        }
    }

    @Override
    protected void init() {
        span = Math.min(page.refresh() ? 620 : page.editor() != null ? 480 : 350, width - 16);
        panelHeight = Math.min(270, height - 16);
        left = (width - span) / 2;
        top = (height - panelHeight) / 2;
        tracks.clear();
        buffers.clear();
        String existing = field == null ? null : field.getValue();
        field = null;
        if (page.refresh()) {
            board(existing);
        } else if (page.editor() != null) {
            timetable(page.editor());
        } else {
            list();
        }
        button("Done", left + span - 60, top + panelHeight - 25, 52, 18, this::onClose);
    }

    private void timetable(RailwayConsole.Editor editor) {
        int column = (span - 24) / 2;
        int route = left + 8, stations = left + span - column - 8;
        int step = Math.min(22, Math.max(10, (panelHeight - 108) / 6));
        for (int i = 0; i < editor.stops().size(); i++) {
            var stop = editor.stops().get(i);
            int y = top + 57 + i * step;
            int actions = route + column - 60;
            action("↑", actions, y, 18, step - 2, stop.up());
            action("↓", actions + 20, y, 18, step - 2, stop.down());
            action("×", actions + 40, y, 18, step - 2, stop.delete());
        }
        for (int i = 0; i < editor.stations().size(); i++) {
            var station = editor.stations().get(i);
            action(station.label(), stations, top + 57 + i * step, column, step - 2, station.action());
        }
        int navY = top + panelHeight - 47;
        action("‹", route, navY, 22, 17, editor.routeBack());
        action("›", route + column - 22, navY, 22, 17, editor.routeNext());
        action("‹", stations, navY, 22, 17, editor.stationBack());
        action("›", stations + column - 22, navY, 22, 17, editor.stationNext());
        action("Save timetable", route, top + panelHeight - 25, 96, 18, editor.save());
        action(editor.loop() ? "Loop forever" : "Run once", route + 100, top + panelHeight - 25, 88, 18, editor.toggleLoop());
    }

    private void action(String label, int x, int y, int width, int height, int action) {
        button(label, x, y, width, height, () -> send(action)).active = action >= 0;
    }

    private void list() {
        int rows = Math.max(1, (panelHeight - 74) / 22);
        int lastPage = Math.max(0, (page.choices().size() - 1) / rows);
        listPage = Math.min(listPage, lastPage);
        int start = listPage * rows;
        for (int j = 0; j < rows && j + start < page.choices().size(); j++) {
            var choice = page.choices().get(j + start);
            button(choice.label(), left + 8, top + 42 + j * 22, span - 16, 20, () -> send(choice.action()));
        }
        if (lastPage > 0) {
            button("Previous", left + 8, top + panelHeight - 25, 65, 18, () -> scroll(-1)).active = listPage > 0;
            button("Next", left + 77, top + panelHeight - 25, 52, 18, () -> scroll(1)).active = listPage < lastPage;
        }
    }

    private void scroll(int delta) {
        listPage += delta;
        rebuildWidgets();
    }

    private void board(String existing) {
        int formWidth = Math.max(50, span - 212);
        field = new EditBox(font, left + 8, top + 40, formWidth, 18, Component.literal("Tower name"));
        field.setMaxLength(48);
        field.setValue(existing == null ? page.field() : existing);
        addRenderableWidget(field);
        var rename = page.choices().getFirst();
        button(rename.label(), left + formWidth + 13, top + 40, 65, 18, () -> send(rename.action()));
        var mode = page.choices().get(1);
        button(mode.label(), left + span - 124, top + 40, 116, 18, () -> send(mode.action()));
        if (page.choices().size() > 2) {
            var restore = page.choices().get(2);
            button(restore.label(), left + span - 160, top + panelHeight - 25, 94, 18, () -> send(restore.action()));
        }
        int graphHeight = Math.max(8, panelHeight - 161), graphWidth = Math.max(20, span - 128);
        var layout = TrafficPanelLayout.arrange(page.nodes(), page.edges(), left + 64, top + 83, graphWidth, graphHeight);
        overflowX = layout.width() - graphWidth;
        overflowY = layout.height() - graphHeight;
        scrollX = Math.clamp(scrollX, 0, overflowX);
        positions = layout.points();
        connected = layout.connected();
        var lanes = new java.util.HashMap<List<Integer>, Integer>();
        var leads = new java.util.HashMap<Integer, Integer>();
        for (int index = 0; index < page.edges().size(); index++) {
            var edge = page.edges().get(index);
            var start = positions[edge.from()];
            if (edge.to() < 0) {
                int endpoint = layout.terminals()[index];
                if (endpoint >= 0) {
                    buffers.add(edge);
                    tracks.add(new Track(layout.track(edge.from(), endpoint, 0), edge));
                    continue;
                }
                int side = terminalSide(edge);
                int size = edge.external() ? 37 : 30;
                int lane = leads.merge(edge.from() * 2 + (side > 0 ? 1 : 0), 1, Integer::sum);
                if (throughJunction(edge.from()) || lane > 1) {
                    int run = Math.min(22, 8 + 6 * lane);
                    int branch = start.y() < top + panelHeight - 104 ? run : -run;
                    int y = start.y() + branch;
                    tracks.add(new Track(List.of(start, new Point(start.x() + side * run, y),
                        new Point(start.x() + side * size, y)), edge));
                } else tracks.add(new Track(List.of(start, new Point(start.x() + side * size, start.y())), edge));
                continue;
            }
            var end = positions[edge.to()];
            var key = List.of(Math.min(edge.from(), edge.to()), Math.max(edge.from(), edge.to()));
            int lane = lanes.merge(key, 1, Integer::sum) - 1;
            if (edge.from() == edge.to() || start.y() == end.y() && interveningJunction(edge, start, end)) lane++;
            tracks.add(new Track(layout.track(edge.from(), edge.to(), lane), edge));
        }
        separateTracks();
        int lastTrack = tracks.stream().flatMap(track -> track.points.stream()).mapToInt(Point::y).max().orElse(graphTop());
        overflowY = Math.max(overflowY, lastTrack + 18 - graphBottom());
        scrollY = Math.clamp(scrollY, 0, overflowY);
        controls();
    }

    private int graphLeft() { return left + 8; }
    private int graphTop() { return top + 65; }
    private int graphRight() { return left + span - 8; }
    private int graphBottom() { return top + panelHeight - 60; }

    private boolean inGraph(double x, double y) {
        return page.refresh() && x >= graphLeft() && x < graphRight() && y >= graphTop() && y < graphBottom();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!inGraph(x, y) || overflowX == 0 && overflowY == 0) return super.mouseScrolled(x, y, horizontal, vertical);
        if (overflowY == 0) horizontal += vertical;
        else scrollY = Math.clamp(scrollY - (int) Math.round(vertical * 20), 0, overflowY);
        scrollX = Math.clamp(scrollX - (int) Math.round(horizontal * 20), 0, overflowX);
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && inGraph(event.x(), event.y())) {
            if (overflowY > 0 && event.x() >= graphRight() - 6) dragAxis = 2;
            else if (overflowX > 0 && event.y() >= graphBottom() - 6) dragAxis = 1;
            if (dragAxis != 0) {
                dragScrollbar(event.x(), event.y());
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (dragAxis == 0) return super.mouseDragged(event, deltaX, deltaY);
        dragScrollbar(event.x(), event.y());
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragAxis == 0) return super.mouseReleased(event);
        dragAxis = 0;
        return true;
    }

    private void dragScrollbar(double x, double y) {
        boolean horizontal = dragAxis == 1;
        int start = horizontal ? graphLeft() : graphTop(), size = barLength(horizontal);
        int overflow = horizontal ? overflowX : overflowY;
        int thumb = thumbSize(size, overflow);
        int scroll = (int) Math.round(((horizontal ? x : y) - start - thumb / 2.0) * overflow / Math.max(1, size - thumb));
        if (horizontal) scrollX = Math.clamp(scroll, 0, overflow);
        else scrollY = Math.clamp(scroll, 0, overflow);
    }

    private int barLength(boolean horizontal) {
        return horizontal ? graphRight() - graphLeft() - (overflowY > 0 ? 6 : 0)
            : graphBottom() - graphTop() - (overflowX > 0 ? 6 : 0);
    }

    private static int thumbSize(int size, int overflow) { return Math.max(12, size * size / (size + overflow)); }

    private void scrollbar(GuiGraphicsExtractor graphics, boolean horizontal, int scroll, int overflow) {
        if (overflow <= 0) return;
        int size = barLength(horizontal), thumb = thumbSize(size, overflow);
        int offset = scroll * (size - thumb) / overflow;
        int x = horizontal ? graphLeft() : graphRight() - 6, y = horizontal ? graphBottom() - 6 : graphTop();
        graphics.fill(x, y, x + (horizontal ? size : 6), y + (horizontal ? 6 : size), 0xff151512);
        graphics.fill(x + (horizontal ? offset : 1), y + (horizontal ? 1 : offset),
            x + (horizontal ? offset + thumb : 5), y + (horizontal ? 5 : offset + thumb), 0xffa59571);
    }

    private void separateTracks() {
        var proposed = List.copyOf(tracks);
        tracks.clear();
        int nextContinuation = 1;
        for (var track : proposed) {
            var route = avoidCrossing(track);
            if (route != null) tracks.add(route);
            else {
                var from = track.points.getFirst();
                var to = track.points.getLast();
                tracks.add(continuation(track.edge, from, to, nextContinuation));
                tracks.add(continuation(track.edge, to, from, nextContinuation++));
            }
        }
    }

    private @org.jspecify.annotations.Nullable Track avoidCrossing(Track track) {
        if (!crosses(track)) return track;
        var from = track.points.getFirst();
        var to = track.points.getLast();
        for (int lane = 1; lane <= 7; lane++) for (int side : new int[]{1, -1}) {
            var detour = new Track(TrafficPanelLayout.track(from, to, lane * side), track.edge);
            if (detour.points.stream().allMatch(point -> point.y() >= graphTop() + 5) && !crosses(detour)) return detour;
        }
        return null;
    }

    private Track continuation(TrafficDiagram.Edge edge, Point at, Point toward, int number) {
        int x = Integer.signum(toward.x() - at.x());
        int y = Integer.signum(toward.y() - at.y());
        for (var step : List.of(new Point(x, y), new Point(x, 0), new Point(0, y), new Point(-x, 0), new Point(0, -y))) {
            if (step.x() == 0 && step.y() == 0) continue;
            var end = new Point(at.x() + 10 * step.x(), at.y() + 10 * step.y());
            var test = new Track(List.of(at, end), edge, number);
            if (!crosses(test)) return test;
        }
        return new Track(List.of(at), edge, number);
    }

    private boolean crosses(Track track) {
        for (var other : tracks) {
            var junctions = new ArrayList<Point>(2);
            if (track.edge.from() == other.edge.from() || track.edge.from() == other.edge.to()) junctions.add(positions[track.edge.from()]);
            if (track.edge.to() >= 0 && (track.edge.to() == other.edge.to() || track.edge.to() == other.edge.from()))
                junctions.add(positions[track.edge.to()]);
            if (TrafficPanelLayout.intersects(track.points, other.points, junctions)) return true;
        }
        return false;
    }

    private static boolean near(Point point, int x, int y, int radius) {
        return Math.abs(point.x() - x) <= radius && Math.abs(point.y() - y) <= radius;
    }

    private boolean interveningJunction(TrafficDiagram.Edge edge, Point start, Point end) {
        int min = Math.min(start.x(), end.x()), max = Math.max(start.x(), end.x());
        for (int i = 0; i < positions.length; i++) {
            var point = positions[i];
            if (connected[i] && i != edge.from() && i != edge.to() && point.y() == start.y() && point.x() > min && point.x() < max) return true;
        }
        return false;
    }

    private int terminalSide(TrafficDiagram.Edge edge) {
        var start = positions[edge.from()];
        long terminalCount = page.edges().stream().filter(other -> other.from() == edge.from() && other.to() < 0).count();
        if (terminalCount > 1 || throughJunction(edge.from())) return edge.outward() < 0 ? -1 : 1;
        for (var next : page.edges()) {
            int adjacent = next.from() == edge.from() ? next.to() : next.to() == edge.from() ? next.from() : -1;
            if (adjacent >= 0 && positions[adjacent].x() != start.x())
                return positions[adjacent].x() > start.x() ? -1 : 1;
        }
        return start.x() < left + span / 2 ? -1 : 1;
    }

    private boolean throughJunction(int anchor) {
        boolean left = false, right = false;
        int x = positions[anchor].x();
        for (var edge : page.edges()) {
            int neighbor = edge.from() == anchor ? edge.to() : edge.to() == anchor ? edge.from() : -1;
            if (neighbor < 0) continue;
            left |= positions[neighbor].x() < x;
            right |= positions[neighbor].x() > x;
        }
        return left && right;
    }

    private void controls() {
        var devices = new ArrayList<Integer>();
        for (int i = 0; i < page.nodes().size(); i++) if (!page.nodes().get(i).local()) devices.add(i);
        devices.sort(java.util.Comparator.comparingInt((Integer id) -> positions[id].x()).thenComparingInt(id -> positions[id].y()));
        int columns = Math.max(1, (span - 30) / 28);
        int lastPage = Math.max(0, (devices.size() - 1) / columns);
        listPage = Math.min(listPage, lastPage);
        int start = listPage * columns;
        int visible = Math.min(columns, devices.size() - start);
        int lastX = left + 15 - 28;
        for (int col = 0; col < visible; col++) {
            int id = devices.get(col + start);
            var node = page.nodes().get(id);
            String caption = (node.signal() ? "S" : "W") + (col + start + 1);
            int x = Math.clamp(positions[id].x() - 12, lastX + 28,
                left + span - 40 - 28 * (visible - 1 - col));
            lastX = x;
            var button = Button.builder(Component.literal(caption), pressed -> send(node.action()))
                .bounds(x, top + panelHeight - 49, 25, 16)
                .tooltip(Tooltip.create(Component.literal(node.label()))).build();
            button.active = node.action() >= 0;
            addRenderableWidget(button);
        }
        if (lastPage > 0) {
            button("‹", left + 13, top + panelHeight - 25, 24, 18, () -> scroll(-1)).active = listPage > 0;
            button("›", left + 40, top + panelHeight - 25, 24, 18, () -> scroll(1)).active = listPage < lastPage;
        }
    }

    private Button button(String caption, int x, int y, int w, int h, Runnable action) {
        int available = w - 8;
        boolean trim = font.width(caption) > available;
        var label = Component.literal(trim ? font.plainSubstrByWidth(caption, Math.max(0, available - 7)) + "…" : caption);
        var builder = Button.builder(label, pressed -> action.run()).bounds(x, y, w, h);
        if (trim) builder.tooltip(Tooltip.create(Component.literal(caption)));
        return addRenderableWidget(builder.build());
    }

    RailwayConsole.Page page() { return page; }

    void send(int action) {
        ClientPacketDistributor.sendToServer(new RailwayConsole.Click(token, action, field == null ? "" : field.getValue()));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left, top, left + span, top + panelHeight, page.refresh() ? 0xff484641 : 0xff17232a);
        graphics.fill(left + 2, top + 2, left + span - 2, top + 3, page.refresh() ? 0xffa59571 : 0xff44b899);
        graphics.centeredText(font, page.title(), width / 2, top + 10, 0xfff2e5c8);
        String note = font.plainSubstrByWidth(page.note(), span - 16);
        graphics.centeredText(font, note, width / 2, top + 24, 0xffd0c4ab);
        if (page.refresh()) {
            for (int x : new int[]{left + 7, left + span - 9}) for (int y : new int[]{top + 7, top + panelHeight - 9})
                graphics.fill(x, y, x + 3, y + 3, 0xffb7a788);
            graphics.fill(left + 8, top + 65, left + span - 8, top + panelHeight - 60, 0xff252521);
            graphics.fill(left + 8, top + panelHeight - 56, left + span - 8, top + panelHeight - 29, 0xff343430);
            int right = graphRight() - (overflowY > 0 ? 6 : 0), bottom = graphBottom() - (overflowX > 0 ? 6 : 0);
            boolean pointing = mouseX >= graphLeft() && mouseX < right && mouseY >= graphTop() && mouseY < bottom;
            graphics.enableScissor(graphLeft(), graphTop(), right, bottom);
            graphics.pose().pushMatrix().translate(-scrollX, -scrollY);
            String hover = drawGraph(graphics, pointing ? mouseX + scrollX : -100, pointing ? mouseY + scrollY : -100);
            graphics.pose().popMatrix();
            graphics.disableScissor();
            scrollbar(graphics, true, scrollX, overflowX);
            scrollbar(graphics, false, scrollY, overflowY);
            if (!hover.isEmpty()) graphics.text(font, font.plainSubstrByWidth(hover, span - 24),
                graphLeft() + 4, graphBottom() + 1, 0xfff1e6c8);
        } else if (page.editor() != null) {
            var editor = page.editor();
            int column = (span - 24) / 2;
            int route = left + 8, stations = left + span - column - 8;
            int step = Math.min(22, Math.max(10, (panelHeight - 108) / 6));
            int bottom = top + panelHeight - 52;
            graphics.fill(route, top + 38, route + column, bottom, 0xff263840);
            graphics.fill(stations, top + 38, stations + column, bottom, 0xff263840);
            graphics.text(font, "Scheduled stops", route + 4, top + 43, 0xfff2e5c8);
            graphics.text(font, "Add a station", stations + 4, top + 43, 0xfff2e5c8);
            for (int i = 0; i < editor.stops().size(); i++) {
                var label = editor.stops().get(i).label();
                int y = top + 57 + i * step;
                graphics.text(font, font.plainSubstrByWidth(label, column - 66), route + 4, y + (step - 9) / 2, 0xfff2e5c8);
                if (mouseX >= route && mouseX < route + column - 60 && mouseY >= y && mouseY < y + step
                    && font.width(label) > column - 66) graphics.setTooltipForNextFrame(font, Component.literal(label), mouseX, mouseY);
            }
            graphics.centeredText(font, editor.routePage(), route + column / 2, top + panelHeight - 42, 0xffd0c4ab);
            graphics.centeredText(font, editor.stationPage(), stations + column / 2, top + panelHeight - 42, 0xffd0c4ab);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private String drawGraph(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        String hover = "";
        var labels = new java.util.HashSet<String>();
        var captions = new ArrayList<Caption>();
        for (var track : tracks) {
            var edge = track.edge;
            int color = !edge.occupied().isEmpty() ? 0xffed5647 : edge.unknown() ? 0xff8b8170
                : edge.external() ? 0xffaea28c : 0xffe9dab3;
            int travel = 0;
            int length = trackLength(track.points);
            for (int j = 1; j < track.points.size(); j++) {
                Point a = track.points.get(j - 1), b = track.points.get(j);
                int steps = Math.max(1, trackLength(List.of(a, b)));
                for (int i = 0; i <= steps; i++) {
                    int x = a.x() + (b.x() - a.x()) * i / steps;
                    int y = a.y() + (b.y() - a.y()) * i / steps;
                    if (!edge.unknown() && !edge.external() || (travel + i) % 7 < 4)
                        graphics.fill(x, y, x + 2, y + 2, color);
                    if (Math.abs(mouseX - x) < 5 && Math.abs(mouseY - y) < 5)
                        hover = !edge.occupied().isEmpty() ? edge.occupied() : edge.external() ? "Outside CTC territory"
                            : edge.unknown() ? "Occupancy unknown" : "Clear track";
                }
                travel += steps;
            }
            if (track.continuation > 0) {
                var end = track.points.getLast();
                String tag = "↔" + track.continuation;
                caption(captions, tag, end.x(), end.y() - 11, color);
                if (near(end, mouseX, mouseY, 7)) hover = "Track continues at " + tag;
            } else if (edge.to() < 0) {
                Point end = track.points.getLast();
                if (edge.external() && !buffers.contains(edge)) {
                    int direction = end.x() < track.points.getFirst().x() ? -1 : 1;
                    for (int step = 0; step < 5; step++)
                        graphics.fill(end.x() - step * direction, end.y() - step, end.x() - step * direction + 1, end.y() + step + 1, color);
                } else graphics.fill(end.x() - 1, end.y() - 2, end.x() + 2, end.y() + 3, color);
            }
            var stations = edge.stations().stream().sorted(java.util.Comparator.comparingDouble(TrafficDiagram.Label::distance)
                .thenComparing(TrafficDiagram.Label::name)).toList();
            for (int i = 0; i < stations.size(); i++) {
                var station = stations.get(i);
                if (!labels.add(station.name() + ":" + station.distance() + ":" + edge.from())) continue;
                var label = along(track.points, length * (i + 1) / (stations.size() + 1));
                caption(captions, station.name(), label.x(), label.y() + 4, 0xffe9dab3);
            }
        }
        var interlockings = new java.util.LinkedHashMap<String, List<Point>>();
        for (int i = 0; i < page.nodes().size(); i++) {
            if (!connected[i]) continue;
            var p = positions[i];
            var node = page.nodes().get(i);
            if (!node.interlocking().isEmpty()) interlockings.computeIfAbsent(node.interlocking(), key -> new ArrayList<>()).add(p);
            int x = node.signal() ? p.x() + (node.anchor() == i ? -3 : 3) : p.x();
            int y = node.signal() ? p.y() - 5 : p.y();
            graphics.fill(x - 2, y - 2, x + 3, y + 3, 0xff151512);
            graphics.fill(x - 1, y - 1, x + 2, y + 2, node.color() | 0xff000000);
            if (Math.abs(mouseX - x) < 4 && Math.abs(mouseY - y) < 5) hover = node.label();
        }
        interlockings.forEach((name, members) -> {
            interlockingCaption(captions, name, members);
        });
        for (var caption : captions) graphics.centeredText(font, caption.text, caption.x, caption.y, caption.color);
        return hover;
    }

    private void interlockingCaption(List<Caption> captions, String name, List<Point> members) {
        String label = font.plainSubstrByWidth(name, span - 32);
        int half = font.width(label) / 2 + 2;
        int minX = members.stream().mapToInt(Point::x).min().orElseThrow();
        int maxX = members.stream().mapToInt(Point::x).max().orElseThrow();
        int minY = members.stream().mapToInt(Point::y).min().orElseThrow();
        int maxY = members.stream().mapToInt(Point::y).max().orElseThrow();
        int x = (minX + maxX) / 2, y = (minY + maxY) / 2;
        var above = new Point(x, minY - 13);
        var below = new Point(x, maxY + 7);
        var west = new Point(minX - half - 5, y - 3);
        var east = new Point(maxX + half + 5, y - 3);
        boolean belowCenter = y >= (graphTop() + graphBottom() + overflowY) / 2;
        var placements = belowCenter ? List.of(below, west, east, above) : List.of(above, east, west, below);
        for (var at : placements) {
            if (at.x() - half < graphLeft() || at.x() + half > graphRight() + overflowX || at.y() < graphTop() + 2
                || at.y() + 9 > graphBottom() + overflowY || !captionClear(captions, at.x(), at.y(), half, true)) continue;
            captions.add(new Caption(label, at.x(), at.y(), 0xffe8b66a));
            return;
        }
        var at = belowCenter ? west : east;
        caption(captions, name, at.x(), at.y(), 0xffe8b66a);
    }

    private void caption(List<Caption> captions, String name, int x, int y, int color) {
        String label = font.plainSubstrByWidth(name, span - 32);
        int margin = 12 + font.width(label) / 2;
        int minY = graphTop() + 2, maxY = Math.max(minY, graphBottom() - 12 + overflowY);
        for (boolean avoidTrack : new boolean[]{true, false}) {
            for (int dy : new int[]{0, -16, 8, -22, 14, -28, 20, -34, 26}) for (int dx : new int[]{0, -12, 12, -24, 24, -36, 36}) {
                int cx = Math.clamp(x + dx, left + margin, left + span - margin + overflowX);
                int cy = y + dy;
                if (cy < minY || cy > maxY || !captionClear(captions, cx, cy, margin - 11, avoidTrack)) continue;
                captions.add(new Caption(label, cx, cy, color));
                return;
            }
        }
        captions.add(new Caption(label, Math.clamp(x, left + margin, left + span - margin + overflowX), Math.clamp(y, minY, maxY), color));
    }

    private boolean captionClear(List<Caption> captions, int center, int y, int halfWidth, boolean avoidTrack) {
        int leftEdge = center - halfWidth, rightEdge = center + halfWidth;
        for (var label : captions) if (Math.abs(label.y - y) < 10
            && Math.abs(label.x - center) < halfWidth + font.width(label.text) / 2 + 1) return false;
        if (!avoidTrack) return true;
        for (int i = 0; i < page.nodes().size(); i++) {
            if (!connected[i]) continue;
            var point = positions[i];
            int lampY = point.y() - (page.nodes().get(i).signal() ? 5 : 0);
            if (point.x() + 5 >= leftEdge && point.x() - 5 <= rightEdge && lampY >= y - 2 && lampY <= y + 8) return false;
        }
        for (var track : tracks) for (int i = 1; i < track.points.size(); i++) {
            var a = track.points.get(i - 1);
            var b = track.points.get(i);
            int minX = Math.max(leftEdge, Math.min(a.x(), b.x())), maxX = Math.min(rightEdge, Math.max(a.x(), b.x()));
            if (minX > maxX) continue;
            int fromY = a.x() == b.x() ? a.y() : a.y() + (b.y() - a.y()) * (minX - a.x()) / (b.x() - a.x());
            int toY = a.x() == b.x() ? b.y() : a.y() + (b.y() - a.y()) * (maxX - a.x()) / (b.x() - a.x());
            if (Math.max(fromY, toY) >= y - 1 && Math.min(fromY, toY) <= y + 9) return false;
        }
        return true;
    }

    private static Point along(List<Point> points, int offset) {
        for (int i = 1; i < points.size(); i++) {
            var a = points.get(i - 1);
            var b = points.get(i);
            int length = trackLength(List.of(a, b));
            if (offset <= length) {
                int divisor = Math.max(1, length);
                return new Point(a.x() + (b.x() - a.x()) * offset / divisor, a.y() + (b.y() - a.y()) * offset / divisor);
            }
            offset -= length;
        }
        return points.getLast();
    }

    private static int trackLength(List<Point> points) {
        int length = 0;
        for (int i = 1; i < points.size(); i++) {
            var a = points.get(i - 1);
            var b = points.get(i);
            length += Math.max(Math.abs(a.x() - b.x()), Math.abs(a.y() - b.y()));
        }
        return length;
    }
}
