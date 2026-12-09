package org.ja4.trainmod;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.ja4.trainmod.TrafficPanelLayout.Point;
import org.ja4.trainmod.TrafficPanelLayout.Track;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

final class RailwayConsoleScreen extends Screen {
    private static final Component TIMETABLE_NAME = Component.translatable("gui.trainmod.timetable_name");
    private static final int FREIGHT_ROW_HEIGHT = 21;
    private static final int TIMETABLE_COLUMNS_TOP = 60;
    private static final int TIMETABLE_ROWS_TOP = 79;

    private record FreightCaption(String label, String text, int x, int y, int width, int color) {}
    private record Caption(String text, int x, int y, int color) {}
    private record BoardControl(int node, ScreenRectangle bounds, Button button) {}
    private record InterlockingBlock(String name, ScreenRectangle bounds) {}

    private final String token;
    private RailwayConsole.Page page;
    private final List<FreightCaption> freightCaptions = new ArrayList<>();
    private final List<Integer> freightHeadings = new ArrayList<>();
    private final List<Track> tracks = new ArrayList<>();
    private final List<BoardControl> boardControls = new ArrayList<>();
    private final List<InterlockingBlock> interlockingBlocks = new ArrayList<>();
    private final java.util.Set<TrafficDiagram.Edge> buffers = new java.util.HashSet<>();
    private EditBox field;
    private EditBox surveyMilepost;
    private EditBox surveyLine;
    private Point[] positions = new Point[0];
    private Point[] devicePoints = new Point[0];
    private boolean[] connected = new boolean[0];
    private int listPage;
    private int freightOffset;
    private int pickerOffset;
    private int refresh;
    private int left;
    private int top;
    private int span;
    private int panelHeight;
    private int scrollX, scrollY, overflowX, overflowY, dragAxis;
    private boolean trackPlan;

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
            boolean enteringFreightForm = updated.freight() != null && updated.freight().submit() != null
                && (screen.page.freight() == null || screen.page.freight().submit() == null);
            var focusedDevice = screen.boardControls.stream().filter(control -> control.button == screen.getFocused())
                .map(control -> screen.page.nodes().get(control.node)).findFirst();
            if (updated.freight() != null && updated.freight().nearby() != null
                && (screen.page.freight() == null || !java.util.Objects.equals(screen.page.field(), updated.field())
                    || !java.util.Objects.equals(freightFilter(screen.page), freightFilter(updated)))) screen.pickerOffset = 0;
            if (!java.util.Objects.equals(screen.page.title(), updated.title())
                || (screen.page.field() == null) != (updated.field() == null)) {
                if (updated.freight() != null) screen.field = null;
            }
            if (updated.freight() != null && updated.freight().submit() == null
                && screen.page.freight() != null && screen.page.freight().submit() == null
                && updated.freight().rows().stream().filter(row -> row.depth() == 0).count()
                    > screen.page.freight().rows().stream().filter(row -> row.depth() == 0).count())
                screen.freightOffset = updated.freight().rows().size();
            screen.page = updated;
            if (updated.editor() != null || updated.trackSaveOptions()) screen.field = null;
            screen.rebuildWidgets();
            if ((focused || enteringFreightForm) && screen.field != null) screen.setInitialFocus(screen.field);
            else focusedDevice.ifPresent(device -> screen.boardControls.stream().filter(control -> {
                var node = updated.nodes().get(control.node);
                return control.button.isActive() && node.signal() == device.signal() && node.name().equals(device.name());
            })
                .findFirst().ifPresent(control -> screen.setInitialFocus(control.button)));
        } else {
            gui.setScreen(new RailwayConsoleScreen(view));
        }
    }

    private static String freightFilter(RailwayConsole.Page page) {
        return page.freight() == null || page.freight().nearby() == null ? "" : page.freight().nearby().label();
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
        span = Math.min(page.board() ? 620 : page.editor() != null || page.freight() != null ? 480 : page.trackSaveOptions() ? 430 : 350, width - 16);
        panelHeight = Math.min(page.board() ? 360 : 270, height - 16);
        left = (width - span) / 2;
        top = (height - panelHeight) / 2;
        freightCaptions.clear();
        freightHeadings.clear();
        tracks.clear();
        boardControls.clear();
        interlockingBlocks.clear();
        buffers.clear();
        String existing = field == null ? null : field.getValue();
        String existingMilepost = surveyMilepost == null ? null : surveyMilepost.getValue();
        String existingLine = surveyLine == null ? null : surveyLine.getValue();
        field = null;
        surveyMilepost = null;
        surveyLine = null;
        if (page.board()) {
            board(existing);
        } else if (page.editor() != null) {
            timetable(page.editor(), existing);
        } else if (page.freight() != null) {
            freight(page.freight(), existing);
        } else if (page.survey() != null && page.survey().editable()) {
            surveyEditor(existingMilepost, existingLine);
        } else {
            list(existing);
        }
        button("Done", left + span - 60, top + panelHeight - 25, 52, 18, this::onClose);
    }

    private void freight(RailwayConsole.FreightEditor editor, String existing) {
        int right = left + span - 12;
        int footerY = top + panelHeight - 25;
        int startY = top + 40;
        boolean picker = editor.nearby() != null;
        if (editor.submit() != null) {
            int end = right;
            if (picker) end = freightControl(editor.nearby(), end, startY, 106) - 4;
            end = freightControl(editor.submit(), end, startY, 78) - 4;
            if (end - left < 70) end = left + 78;
            field = new EditBox(font, left + 12, startY, end - left - 12, 18, Component.literal(editor.submit().label()));
            field.setMaxLength(48);
            field.setValue(existing == null ? page.field() : existing);
            if (picker) field.setHint(Component.literal("Name, equipment or X Y Z"));
            addRenderableWidget(field);
            startY += 24;
        }
        int visible = Math.max(1, (footerY - startY - 3) / FREIGHT_ROW_HEIGHT);
        int max = Math.max(0, editor.rows().size() - visible);
        int offset = Math.clamp(picker ? pickerOffset : freightOffset, 0, max);
        if (picker) pickerOffset = offset;
        else if (editor.submit() == null) freightOffset = offset;
        for (int index = offset; index < Math.min(editor.rows().size(), offset + visible); index++) {
            var row = editor.rows().get(index);
            int y = startY + (index - offset) * FREIGHT_ROW_HEIGHT;
            int x = left + 15 + 13 * row.depth();
            int end = right - 2;
            for (var control : row.controls().reversed()) end = freightControl(control, end, y + 1, 99) - 3;
            String prefix = row.depth() == 0 ? "" : "• ";
            String label = prefix + row.label();
            int available = Math.max(0, end - x - 6);
            var visibleLabel = font.width(label) <= available ? label : font.plainSubstrByWidth(label, Math.max(0, available - 7)) + "…";
            freightCaptions.add(new FreightCaption(label, visibleLabel, x, y + 6, available, row.depth() == 0 ? 0xfff2e5c8 : 0xffc5d5d8));
            if (row.depth() == 0) freightHeadings.add(y);
        }
        int x = left + 12;
        for (var control : editor.footer()) {
            int buttonWidth = Math.min(60, font.width(control.label()) + 10);
            action(control.label(), x, footerY, buttonWidth, 18, control.action());
            x += buttonWidth + 4;
        }
        if (max > 0) {
            int arrows = Math.max(x, right - 96);
            if (arrows + 37 <= right - 52) {
                button("‹", arrows, footerY, 17, 18, () -> scrollFreight(-1)).active = offset > 0;
                button("›", arrows + 19, footerY, 17, 18, () -> scrollFreight(1)).active = offset < max;
            }
        }
    }

    private int freightControl(RailwayConsole.Choice choice, int right, int y, int limit) {
        int buttonWidth = Math.min(limit, font.width(choice.label()) + 10);
        action(choice.label(), right - buttonWidth, y, buttonWidth, 18, choice.action());
        return right - buttonWidth;
    }

    private void scrollFreight(int delta) {
        if (page.freight().nearby() != null) pickerOffset += delta;
        else freightOffset += delta;
        rebuildWidgets();
    }

    private void timetable(RailwayConsole.Editor editor, String existing) {
        int labelWidth = font.width(TIMETABLE_NAME) + 14;
        field = new EditBox(font, left + labelWidth, top + 34, span - labelWidth - 8, 20, TIMETABLE_NAME);
        field.setMaxLength(Timetable.MAX_NAME_LENGTH);
        field.setValue(existing == null ? page.field() : existing);
        addRenderableWidget(field);
        int column = (span - 24) / 2;
        int route = left + 8, stations = left + span - column - 8;
        int step = timetableRowHeight();
        for (int i = 0; i < editor.stops().size(); i++) {
            var stop = editor.stops().get(i);
            int y = top + TIMETABLE_ROWS_TOP + i * step;
            int actions = route + column - 60;
            action("↑", actions, y, 18, step - 2, stop.up());
            action("↓", actions + 20, y, 18, step - 2, stop.down());
            action("×", actions + 40, y, 18, step - 2, stop.delete());
        }
        for (int i = 0; i < editor.stations().size(); i++) {
            var station = editor.stations().get(i);
            action(station.label(), stations, top + TIMETABLE_ROWS_TOP + i * step, column, step - 2, station.action());
        }
        int navY = top + panelHeight - 47;
        action("‹", route, navY, 22, 17, editor.routeBack());
        action("›", route + column - 22, navY, 22, 17, editor.routeNext());
        action("‹", stations, navY, 22, 17, editor.stationBack());
        action("›", stations + column - 22, navY, 22, 17, editor.stationNext());
        action("Save timetable", route, top + panelHeight - 25, 96, 18, editor.save());
        action(editor.loop() ? "Loop forever" : "Run once", route + 100, top + panelHeight - 25, 88, 18, editor.toggleLoop());
    }

    private int timetableRowHeight() {
        return Math.min(22, Math.max(10, (panelHeight - TIMETABLE_ROWS_TOP - 52) / 6));
    }

    private void action(String label, int x, int y, int width, int height, int action) {
        button(label, x, y, width, height, () -> send(action)).active = action >= 0;
    }

    private void list(String existing) {
        int first = 0;
        int listTop = top + (page.survey() == null ? 42 : 86);
        if (page.field() != null) {
            int formWidth = span - 104;
            field = new EditBox(font, left + 8, listTop, formWidth, 20, Component.literal(page.title()));
            field.setMaxLength(48);
            field.setValue(existing == null ? page.field() : existing);
            addRenderableWidget(field);
            var submit = page.choices().getFirst();
            button(submit.label(), left + span - 90, listTop, 82, 20, () -> send(submit.action()));
            first = 1;
        }
        if (page.trackSaveOptions()) {
            var choices = page.choices().subList(first, page.choices().size());
            int gap = 4;
            int rowWidth = span - 16 + gap;
            for (int i = 0; i < choices.size(); i++) {
                var choice = choices.get(i);
                int x = rowWidth * i / choices.size();
                int buttonWidth = rowWidth * (i + 1) / choices.size() - x - gap;
                button(choice.label(), left + 8 + x, listTop + 24, buttonWidth, 20, () -> send(choice.action()));
            }
            return;
        }
        int rows = Math.max(1, (top + panelHeight - 32 - listTop) / 22 - first);
        int lastPage = Math.max(0, (page.choices().size() - 1 - first) / rows);
        listPage = Math.min(listPage, lastPage);
        int start = first + listPage * rows;
        for (int j = 0; j < rows && j + start < page.choices().size(); j++) {
            var choice = page.choices().get(j + start);
            button(choice.label(), left + 8, listTop + (first + j) * 22, span - 16, 20, () -> send(choice.action()));
        }
        if (lastPage > 0) {
            button("Previous", left + 8, top + panelHeight - 25, 65, 18, () -> scroll(-1)).active = listPage > 0;
            button("Next", left + 77, top + panelHeight - 25, 52, 18, () -> scroll(1)).active = listPage < lastPage;
        }
    }

    private void surveyEditor(String existingMilepost, String existingLine) {
        var survey = page.survey();
        surveyMilepost = surveyField("Milepost", 42, 10, existingMilepost == null ? survey.milepost() : existingMilepost,
            page.choices().get(0));
        surveyLine = surveyField("Line name", 64, 24, existingLine == null ? survey.line() : existingLine, page.choices().get(1));
    }

    private EditBox surveyField(String label, int y, int limit, String value, RailwayConsole.Choice save) {
        var input = new EditBox(font, left + 72, top + y, span - 162, 18, Component.literal(label));
        input.setMaxLength(limit);
        input.setValue(value);
        addRenderableWidget(input);
        button(save.label(), left + span - 86, top + y, 78, 18, () -> send(save.action(), input.getValue()));
        return input;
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
        for (int i = 2; i < page.choices().size(); i++) {
            var choice = page.choices().get(i);
            int x = left + span - 66 - (i - 1) * 100;
            button(choice.label(), x, top + panelHeight - 25, 94, 18, () -> send(choice.action()));
        }
        int graphHeight = Math.max(8, panelHeight - 154), graphWidth = Math.max(20, span - 128);
        var layout = TrafficPanelLayout.arrange(page.nodes(), page.edges(), left + 64, top + 83, graphWidth, graphHeight);
        overflowX = layout.width() - graphWidth;
        overflowY = layout.height() - graphHeight;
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
        boolean useTrackPlan = !routeSchematic();
        if (useTrackPlan) drawTrackPlan(graphWidth, graphHeight);
        int lastTrack = tracks.stream().flatMap(track -> track.points().stream()).mapToInt(Point::y).max().orElse(graphTop());
        overflowY = Math.max(overflowY, lastTrack + 18 - graphBottom());
        controls(lastTrack);
        if (useTrackPlan && !trackPlan) centerTrackPlan();
        trackPlan = useTrackPlan;
        scrollX = Math.clamp(scrollX, 0, overflowX);
        scrollY = Math.clamp(scrollY, 0, overflowY);
        scrollControls();
    }

    private int graphLeft() { return left + 8; }
    private int graphTop() { return top + 65; }
    private int graphRight() { return left + span - 8; }
    private int graphBottom() { return top + panelHeight - 42; }
    private int viewRight() { return graphRight() - (overflowY > 0 ? 6 : 0); }
    private int viewBottom() { return graphBottom() - (overflowX > 0 ? 6 : 0); }

    private boolean inGraphContent(double x, double y) {
        return x >= graphLeft() && x < viewRight() && y >= graphTop() && y < viewBottom();
    }

    private boolean inGraph(double x, double y) {
        return page.board() && x >= graphLeft() && x < graphRight() && y >= graphTop() && y < graphBottom();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (page.freight() != null && page.freight().submit() != null && field != null && field.isFocused()
            && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            send(page.freight().submit().action());
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (page.freight() != null && !page.freight().rows().isEmpty() && vertical != 0
            && x >= left && x < left + span && y >= top && y < top + panelHeight) {
            scrollFreight(vertical > 0 ? -1 : 1);
            return true;
        }
        if (!inGraph(x, y) || overflowX == 0 && overflowY == 0) return super.mouseScrolled(x, y, horizontal, vertical);
        if (overflowY == 0) horizontal += vertical;
        else scrollY = Math.clamp(scrollY - (int) Math.round(vertical * 20), 0, overflowY);
        scrollX = Math.clamp(scrollX - (int) Math.round(horizontal * 20), 0, overflowX);
        scrollControls();
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && inGraph(event.x(), event.y())) {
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
        scrollControls();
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

    private boolean routeSchematic() {
        var proposed = List.copyOf(tracks);
        tracks.clear();
        for (var track : proposed) {
            var route = avoidCrossing(track);
            if (route == null) return false;
            tracks.add(route);
        }
        return true;
    }

    private void drawTrackPlan(int graphWidth, int graphHeight) {
        var layout = TrafficTrackPlan.arrange(page.nodes(), page.edges(), left + 64, top + 83, graphWidth, graphHeight);
        positions = layout.points();
        connected = layout.connected();
        overflowX = Math.max(0, layout.width() - graphWidth);
        overflowY = 0;
        tracks.clear();
        buffers.clear();
        for (int i = 0; i < page.edges().size(); i++) {
            var edge = page.edges().get(i);
            tracks.add(new Track(layout.tracks().get(i), edge));
            if (!edge.external() && edge.terminal() != null && edge.terminal().buffer()) buffers.add(edge);
        }
    }

    private void centerTrackPlan() {
        int x = 0, y = 0, count = 0;
        for (int i = 0; i < page.nodes().size(); i++) {
            if (!connected[i]) continue;
            x += positions[i].x();
            y += positions[i].y();
            count++;
        }
        if (count == 0) return;
        scrollX = x / count - (graphLeft() + viewRight()) / 2;
        scrollY = y / count - (graphTop() + viewBottom()) / 2;
    }

    private @org.jspecify.annotations.Nullable Track avoidCrossing(Track track) {
        if (!crosses(track)) return track;
        var from = track.points().getFirst();
        var to = track.points().getLast();
        for (int lane = 1; lane <= 7; lane++) for (int side : new int[]{1, -1}) {
            var detour = new Track(TrafficPanelLayout.track(from, to, lane * side), track.edge());
            if (detour.points().stream().allMatch(point -> point.y() >= graphTop() + 5) && !crosses(detour)) return detour;
        }
        return null;
    }

    private boolean crosses(Track track) {
        for (var other : tracks) {
            var junctions = new ArrayList<Point>(2);
            if (track.edge().from() == other.edge().from() || track.edge().from() == other.edge().to()) junctions.add(positions[track.edge().from()]);
            if (track.edge().to() >= 0 && (track.edge().to() == other.edge().to() || track.edge().to() == other.edge().from()))
                junctions.add(positions[track.edge().to()]);
            if (TrafficPanelLayout.intersects(track.points(), other.points(), junctions)) return true;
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

    private void controls(int lastTrack) {
        var individual = new ArrayList<Integer>();
        var groups = new LinkedHashMap<UUID, List<Integer>>();
        var occupied = new ArrayList<ScreenRectangle>();
        devicePoints = new Point[page.nodes().size()];
        int orphan = 0;
        int columns = Math.max(1, (graphRight() - graphLeft() - 20) / 36);
        for (int i = 0; i < page.nodes().size(); i++) {
            var node = page.nodes().get(i);
            if (!connected[i]) {
                positions[i] = new Point(graphLeft() + 22 + orphan % columns * 36, lastTrack + 24 + orphan / columns * 28);
                orphan++;
            }
            var lamp = node.signal() ? TrafficPanelLayout.signalPoint(node, positions[i], tracks) : positions[i];
            devicePoints[i] = lamp;
            occupied.add(new ScreenRectangle(lamp.x() - 4, lamp.y() - 3, 9, 7));
            if (node.signal()) {
                overflowY = Math.max(overflowY, lamp.y() + 9 - graphBottom());
                if (node.action() >= 0) addBoardControl(i, new ScreenRectangle(lamp.x() - 3, lamp.y() - 3, 7, 7));
                continue;
            }
            if (node.interlockingId() == null) individual.add(i);
            else groups.computeIfAbsent(node.interlockingId(), ignored -> new ArrayList<>()).add(i);
        }
        for (var members : groups.values()) {
            members.sort(Comparator.comparingInt((Integer i) -> positions[i].x()).thenComparingInt(i -> positions[i].y()));
            String name = page.nodes().get(members.getFirst()).interlocking();
            int buttonWidth = members.stream().mapToInt(i -> controlWidth(i)).max().orElseThrow();
            int perRow = Math.clamp((graphRight() - graphLeft() - 24) / (buttonWidth + 4), 1, members.size());
            int rows = Math.ceilDiv(members.size(), perRow);
            int groupWidth = Math.max(perRow * (buttonWidth + 4) + 6, Math.min(span - 38, font.width(name) + 16));
            int x = (positions[members.getFirst()].x() + positions[members.getLast()].x()) / 2;
            int y = members.stream().mapToInt(i -> positions[i].y()).max().orElseThrow() + 7;
            var bounds = controlPlace(occupied, lastTrack, x, y, groupWidth, rows * 19 + 16);
            interlockingBlocks.add(new InterlockingBlock(name, bounds));
            for (int i = 0; i < members.size(); i++) {
                int row = i / perRow;
                int count = Math.min(perRow, members.size() - row * perRow);
                int start = bounds.left() + (groupWidth - (count * (buttonWidth + 4) - 4)) / 2;
                addBoardControl(members.get(i), new ScreenRectangle(start + i % perRow * (buttonWidth + 4),
                    bounds.top() + 14 + row * 19, buttonWidth, 15));
            }
        }
        individual.sort(Comparator.comparingInt((Integer i) -> positions[i].y()).thenComparingInt(i -> devicePoint(i).x()));
        for (int id : individual) {
            var at = positions[id];
            var bounds = controlPlace(occupied, lastTrack, devicePoint(id).x(), at.y() + 7, controlWidth(id), 15);
            addBoardControl(id, bounds);
        }
    }

    private int controlWidth(int id) {
        return Math.clamp(font.width(page.nodes().get(id).name()) + 10, 23, 108);
    }

    private Point devicePoint(int id) {
        return devicePoints[id];
    }

    private ScreenRectangle controlPlace(List<ScreenRectangle> occupied, int lastTrack, int x, int y, int w, int h) {
        int leftEdge = graphLeft() + 4;
        int rightEdge = Math.max(leftEdge + w, graphRight() + overflowX - 10);
        int center = Math.clamp(x - w / 2, leftEdge, rightEdge - w);
        for (int dy = 0; dy <= 54; dy += 9) for (int dx : new int[]{0, -12, 12, -24, 24, -42, 42}) {
            int left = Math.clamp(center + dx, leftEdge, rightEdge - w);
            var candidate = new ScreenRectangle(left, y + dy, w, h);
            var margin = new ScreenRectangle(left - 2, y + dy - 2, w + 4, h + 4);
            if (occupied.stream().noneMatch(margin::overlaps) && trackClear(margin))
                return placeControl(occupied, candidate);
        }
        int bottom = occupied.stream().mapToInt(ScreenRectangle::bottom).max().orElse(lastTrack);
        return placeControl(occupied, new ScreenRectangle(center, Math.max(bottom, lastTrack) + 7, w, h));
    }

    private ScreenRectangle placeControl(List<ScreenRectangle> occupied, ScreenRectangle bounds) {
        occupied.add(bounds);
        overflowX = Math.max(overflowX, bounds.right() + 10 - graphRight());
        overflowY = Math.max(overflowY, bounds.bottom() + 10 - graphBottom());
        return bounds;
    }

    private void addBoardControl(int id, ScreenRectangle bounds) {
        var node = page.nodes().get(id);
        String name = node.name();
        if (!node.signal() && font.width(name) > bounds.width() - 8)
            name = font.plainSubstrByWidth(name, bounds.width() - 14) + "…";
        var builder = Button.builder(Component.literal(name), pressed -> send(node.action()))
            .bounds(bounds.left(), bounds.top(), bounds.width(), bounds.height());
        var button = new Button.Plain(builder) {
            @Override
            public boolean isMouseOver(double x, double y) {
                return inGraphContent(x, y) && super.isMouseOver(x, y);
            }
        };
        button.active = node.action() >= 0;
        button.setTooltip(Tooltip.create(Component.literal(node.label())));
        addWidget(button);
        boardControls.add(new BoardControl(id, bounds, button));
    }

    private void scrollControls() {
        var viewport = new ScreenRectangle(graphLeft(), graphTop(), Math.max(0, viewRight() - graphLeft()),
            Math.max(0, viewBottom() - graphTop()));
        for (var control : boardControls) {
            control.button.setX(control.bounds.left() - scrollX);
            control.button.setY(control.bounds.top() - scrollY);
            control.button.visible = viewport.overlaps(control.button.getRectangle());
            if (!control.button.visible && getFocused() == control.button) setFocused(null);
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
        send(action, field == null ? "" : field.getValue());
    }

    private void send(int action, String text) {
        ClientPacketDistributor.sendToServer(new RailwayConsole.Click(token, action, text));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left, top, left + span, top + panelHeight, page.board() ? 0xff484641 : 0xff17232a);
        graphics.fill(left + 2, top + 2, left + span - 2, top + 3, page.board() ? 0xffa59571 : 0xff44b899);
        graphics.centeredText(font, page.title(), width / 2, top + 10, 0xfff2e5c8);
        String note = font.plainSubstrByWidth(page.note(), span - 16);
        graphics.centeredText(font, note, width / 2, top + 24, 0xffd0c4ab);
        if (page.survey() != null) {
            var survey = page.survey();
            graphics.text(font, "Milepost", left + 8, top + 47, 0xfff2e5c8);
            graphics.text(font, "Line name", left + 8, top + 69, 0xfff2e5c8);
            if (!survey.editable()) {
                graphics.text(font, survey.milepost(), left + 72, top + 47, 0xfff2e5c8);
                var line = survey.line().isBlank() ? "—" : survey.line();
                graphics.text(font, font.plainSubstrByWidth(line, span - 80), left + 72, top + 69, 0xfff2e5c8);
            }
        }
        if (page.board()) {
            for (int x : new int[]{left + 7, left + span - 9}) for (int y : new int[]{top + 7, top + panelHeight - 9})
                graphics.fill(x, y, x + 3, y + 3, 0xffb7a788);
            graphics.fill(graphLeft(), graphTop(), graphRight(), graphBottom(), 0xff252521);
            boolean pointing = inGraphContent(mouseX, mouseY);
            graphics.enableScissor(graphLeft(), graphTop(), viewRight(), viewBottom());
            graphics.pose().pushMatrix().translate(-scrollX, -scrollY);
            String hover = drawGraph(graphics, pointing ? mouseX + scrollX : -100, pointing ? mouseY + scrollY : -100);
            graphics.pose().popMatrix();
            for (var control : boardControls) if (!page.nodes().get(control.node).signal())
                control.button.extractRenderState(graphics, pointing ? mouseX : -100, pointing ? mouseY : -100, partialTick);
            graphics.disableScissor();
            scrollbar(graphics, true, scrollX, overflowX);
            scrollbar(graphics, false, scrollY, overflowY);
            if (!hover.isEmpty()) graphics.text(font, font.plainSubstrByWidth(hover, span - 24),
                graphLeft() + 4, graphBottom() + 1, 0xfff1e6c8);
        } else if (page.freight() != null) {
            for (int y : freightHeadings) graphics.fill(left + 11, y, left + span - 11, y + 20, 0xff263840);
            for (var caption : freightCaptions) {
                graphics.text(font, caption.text(), caption.x(), caption.y(), caption.color());
                if (!caption.text().equals(caption.label()) && mouseX >= caption.x() && mouseX < caption.x() + caption.width()
                    && mouseY >= caption.y() - 4 && mouseY < caption.y() + 13)
                    graphics.setTooltipForNextFrame(font, Component.literal(caption.label()), mouseX, mouseY);
            }
        } else if (page.editor() != null) {
            var editor = page.editor();
            int column = (span - 24) / 2;
            int route = left + 8, stations = left + span - column - 8;
            int step = timetableRowHeight();
            int bottom = top + panelHeight - 52;
            graphics.text(font, TIMETABLE_NAME, route, top + 40, 0xfff2e5c8);
            graphics.fill(route, top + TIMETABLE_COLUMNS_TOP, route + column, bottom, 0xff263840);
            graphics.fill(stations, top + TIMETABLE_COLUMNS_TOP, stations + column, bottom, 0xff263840);
            graphics.text(font, "Scheduled stops", route + 4, top + TIMETABLE_COLUMNS_TOP + 5, 0xfff2e5c8);
            graphics.text(font, "Add a station", stations + 4, top + TIMETABLE_COLUMNS_TOP + 5, 0xfff2e5c8);
            for (int i = 0; i < editor.stops().size(); i++) {
                var label = editor.stops().get(i).label();
                int y = top + TIMETABLE_ROWS_TOP + i * step;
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
        record LocationCaption(String name, Point center, double width) {}
        var locationCaptions = new java.util.LinkedHashMap<java.util.UUID, LocationCaption>();
        BoardControl hovered = null;
        BoardControl focused = null;
        for (var control : boardControls) {
            var from = devicePoint(control.node);
            var bounds = control.bounds;
            if (bounds.containsPoint(mouseX, mouseY) || near(from, mouseX, mouseY, 3)) hovered = control;
            if (control.button.isFocused()) focused = control;
            // A short stem labels a control directly below its device. Distant controls use a shared highlight.
            if (!page.nodes().get(control.node).signal() && from.x() >= bounds.left() + 3
                && from.x() < bounds.right() - 3 && bounds.top() - from.y() <= 18)
                graphics.fill(from.x(), from.y() + 3, from.x() + 1, bounds.top(), 0xff696254);
        }
        for (var track : tracks) {
            var edge = track.edge();
            boolean closed = edge.protection() != TrackProtection.Status.OPEN;
            int color = closed ? edge.protection().color : !edge.occupied().isEmpty() ? 0xffed5647 : edge.unknown() ? 0xff8b8170
                : edge.external() ? 0xffaea28c : 0xffe9dab3;
            int travel = 0;
            int length = trackLength(track.points());
            int grayLength = Math.min(10, length / 2);
            int hoverOffset = -1;
            for (int j = 1; j < track.points().size(); j++) {
                Point a = track.points().get(j - 1), b = track.points().get(j);
                int steps = trackLength(List.of(a, b));
                if (steps == 0) continue;
                for (int i = 0; i <= steps; i++) {
                    int x = a.x() + (b.x() - a.x()) * i / steps;
                    int y = a.y() + (b.y() - a.y()) * i / steps;
                    int offset = travel + i;
                    boolean unselected = edge.unselectedFrom() && offset < grayLength
                        || edge.unselectedTo() && length - offset < grayLength;
                    if (!edge.unknown() && !edge.external() || (travel + i) % 7 < 4)
                        graphics.fill(x, y, x + 2, y + 2, unselected && !closed ? 0xff787878 : color);
                    if (Math.abs(mouseX - x) < 5 && Math.abs(mouseY - y) < 5) {
                        hoverOffset = offset;
                        hover = closed ? edge.protection().description + (edge.occupied().isEmpty() ? "" : " · " + edge.occupied())
                            : !edge.occupied().isEmpty() ? edge.occupied() : unselected ? "Turnout not aligned"
                            : edge.external() ? "Outside CTC territory"
                            : edge.unknown() ? "Occupancy unknown" : "Clear track";
                    }
                }
                travel += steps;
            }
            if (edge.to() < 0) drawTrackEnd(graphics, track, color);
            if (length > 0 && edge.length() > 0) {
                double hoveredDistance = edge.length() * hoverOffset / length;
                var trackNames = new ArrayList<String>();
                for (var location : edge.stations()) {
                    if (location.locationId() == null) continue;
                    var center = along(track.points(), (int) Math.round(length * location.distance() / edge.length()));
                    var caption = new LocationCaption(location.name(), center, length * location.trackLength() / edge.length());
                    locationCaptions.merge(location.locationId(), caption, (first, second) -> first.width >= second.width ? first : second);
                    if (hoverOffset >= 0 && location.covers(hoveredDistance) && !trackNames.contains(location.name()))
                        trackNames.add(location.name());
                }
                if (!trackNames.isEmpty()) hover = String.join(" / ", trackNames) + " · " + hover;
            }
            var stations = edge.stations().stream().filter(label -> label.trackLength() == 0)
                .sorted(java.util.Comparator.comparingDouble(TrafficDiagram.Label::distance)
                .thenComparing(TrafficDiagram.Label::name)).toList();
            for (int i = 0; i < stations.size(); i++) {
                var station = stations.get(i);
                if (!labels.add(station.name() + ":" + station.distance() + ":" + edge.from())) continue;
                var label = along(track.points(), length * (i + 1) / (stations.size() + 1));
                caption(captions, station.name(), label.x(), label.y() + 4, 0xffe9dab3);
            }
        }
        for (var marker : locationCaptions.values()) {
            caption(captions, marker.name, marker.center.x(), marker.center.y() + 4, 0xffb6d6ed);
        }
        for (int i = 0; i < page.nodes().size(); i++) {
            var node = page.nodes().get(i);
            var point = devicePoint(i);
            int x = point.x(), y = point.y();
            if (node.signal() && connected[i]) {
                var anchor = positions[i];
                int dx = anchor.x() - x, dy = anchor.y() - y;
                int steps = Math.max(Math.abs(dx), Math.abs(dy));
                for (int step = 1; step < steps; step++) {
                    int stemX = x + (int) Math.round((double) dx * step / steps);
                    int stemY = y + (int) Math.round((double) dy * step / steps);
                    graphics.fill(stemX, stemY, stemX + 1, stemY + 1, 0xff827969);
                }
            }
            graphics.fill(x - 2, y - 2, x + 3, y + 3, 0xff151512);
            graphics.fill(x - 1, y - 1, x + 2, y + 2, node.color() | 0xff000000);
            if (Math.abs(mouseX - x) < 4 && Math.abs(mouseY - y) < 5) hover = node.label();
        }
        for (var caption : captions) graphics.centeredText(font, caption.text, caption.x, caption.y, caption.color);
        for (var block : interlockingBlocks) {
            var bounds = block.bounds;
            graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0xffa17d48);
            graphics.fill(bounds.left() + 1, bounds.top() + 1, bounds.right() - 1, bounds.bottom() - 1, 0xff343027);
            String title = font.plainSubstrByWidth(block.name, bounds.width() - 10);
            graphics.centeredText(font, title, bounds.left() + bounds.width() / 2, bounds.top() + 3, 0xffe8b66a);
        }
        var highlighted = hovered != null ? hovered : focused;
        if (highlighted != null) {
            var point = devicePoint(highlighted.node);
            var bounds = highlighted.bounds;
            graphics.outline(point.x() - 3, point.y() - 3, 7, 7, 0xffe8b66a);
            if (!page.nodes().get(highlighted.node).signal())
                graphics.outline(bounds.left() - 1, bounds.top() - 1, bounds.width() + 2, bounds.height() + 2, 0xffe8b66a);
        }
        if (hovered != null) hover = page.nodes().get(hovered.node).label();
        return hover;
    }

    private void drawTrackEnd(GuiGraphicsExtractor graphics, Track track, int color) {
        var end = track.points().getLast();
        var before = track.points().reversed().stream().filter(point -> !point.equals(end)).findFirst().orElse(end);
        double angle = Math.atan2(end.y() - before.y(), end.x() - before.x());
        double compass = Math.round(angle / (Math.PI / 4)) * (Math.PI / 4);
        int dx = (int) Math.round(Math.cos(compass)), dy = (int) Math.round(Math.sin(compass));
        if (track.edge().external() && !buffers.contains(track.edge())) {
            for (int step = 0; step < 5; step++) for (int across = -step; across <= step; across++) {
                int x = end.x() - step * dx - across * dy;
                int y = end.y() - step * dy + across * dx;
                graphics.fill(x, y, x + 1, y + 1, color);
            }
        } else {
            for (int across = -2; across <= 2; across++) {
                int x = end.x() - across * dy, y = end.y() + across * dx;
                graphics.fill(x, y, x + 2, y + 2, color);
            }
        }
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
        for (var label : captions) if (Math.abs(label.y - y) < 10
            && Math.abs(label.x - center) < halfWidth + font.width(label.text) / 2 + 1) return false;
        var bounds = new ScreenRectangle(center - halfWidth, y - 1, 2 * halfWidth + 1, 10);
        if (interlockingBlocks.stream().anyMatch(block -> block.bounds.overlaps(bounds))
            || boardControls.stream().anyMatch(control -> control.bounds.overlaps(bounds))) return false;
        if (!avoidTrack) return true;
        for (int i = 0; i < page.nodes().size(); i++) {
            var lamp = devicePoint(i);
            if (bounds.overlaps(new ScreenRectangle(lamp.x() - 4, lamp.y() - 3, 9, 7))) return false;
        }
        return trackClear(bounds);
    }

    private boolean trackClear(ScreenRectangle bounds) {
        for (var track : tracks) for (int i = 1; i < track.points().size(); i++) {
            var a = track.points().get(i - 1);
            var b = track.points().get(i);
            int minX = Math.max(bounds.left(), Math.min(a.x(), b.x())), maxX = Math.min(bounds.right(), Math.max(a.x(), b.x()));
            if (minX > maxX) continue;
            int fromY = a.x() == b.x() ? a.y() : a.y() + (b.y() - a.y()) * (minX - a.x()) / (b.x() - a.x());
            int toY = a.x() == b.x() ? b.y() : a.y() + (b.y() - a.y()) * (maxX - a.x()) / (b.x() - a.x());
            if (Math.max(fromY, toY) >= bounds.top() && Math.min(fromY, toY) <= bounds.bottom()) return false;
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
