package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

final class DefectDetectorScreen extends AbstractContainerScreen<DefectDetectorMenu> {
    private static final String PREFIX = "menu.trainmod.detector.";
    private static final String[] SWITCHES = {"sound", "dragging", "bearings", "clearance"};
    private final Button[] switches = new Button[SWITCHES.length];
    private EditBox milepost;
    private Button apply;
    private Button lower;
    private Button raise;
    private Button reset;
    private Button ending;
    private int displayedMilepost = -1;
    private DetectorAnnouncement.TrackName shownTrack;
    private DetectorAnnouncement.TrackKind trackKind;
    private EditBox trackNumber;
    private Button trackType;
    private Button saveTrack;
    private Button railroad;
    private DefectDetectorMenu.Railroads directory;
    private boolean dropdown;
    private final List<Button> railroadOptions = new ArrayList<>();

    DefectDetectorScreen(DefectDetectorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 212, 221);
    }

    @Override
    protected void init() {
        super.init();
        milepost = addRenderableWidget(new EditBox(font, leftPos + 79, topPos + 22, 77, 18,
            Component.translatable(PREFIX + "milepost")));
        milepost.setMaxLength(10);
        milepost.setValue(DetectorAnnouncement.formatMilepost(menu.milepost()));
        displayedMilepost = menu.milepost();
        apply = addRenderableWidget(Button.builder(Component.translatable(PREFIX + "set"), button -> {
            int value = DefectDetectorMenu.parseMilepost(milepost.getValue());
            if (value >= 0) ClientPacketDistributor.sendToServer(new DefectDetectorMenu.Rename(menu.containerId, value));
        }).bounds(leftPos + 164, topPos + 22, 36, 18).build());
        railroadOptions.clear();
        railroad = addRenderableWidget(Button.builder(Component.empty(), button -> {
            dropdown = !dropdown;
            if (dropdown) requestRailroads(0, Optional.empty());
            rebuildRailroads();
        }).bounds(leftPos + 60, topPos + 45, 140, 18).build());
        trackType = addRenderableWidget(Button.builder(Component.empty(), button -> {
            var types = DetectorAnnouncement.TrackKind.values();
            trackKind = types[(trackKind.ordinal() + 1) % types.length];
            refresh();
        }).bounds(leftPos + 60, topPos + 68, 47, 18).build());
        trackNumber = addRenderableWidget(new EditBox(font, leftPos + 111, topPos + 68, 49, 18,
            Component.translatable(PREFIX + "track_number")));
        trackNumber.setMaxLength(10);
        saveTrack = addRenderableWidget(Button.builder(Component.translatable(PREFIX + "set"), button -> {
            var track = trackFromFields();
            if (track != null) ClientPacketDistributor.sendToServer(new DefectDetectorMenu.TrackChoice(menu.containerId, track));
        }).bounds(leftPos + 164, topPos + 68, 36, 18).build());
        updateTrackFields(menu.trackName());
        for (int option = 0; option < switches.length; option++) {
            switches[option] = control(option, 165, 92 + option * 17, 35, switchLabel(option));
        }
        lower = control(DefectDetectorMenu.LOWER, 95, 143, 15, Component.literal("−"));
        raise = control(DefectDetectorMenu.RAISE, 133, 143, 15, Component.literal("+"));
        ending = control(DefectDetectorMenu.ENDING, 79, 165, 121, Component.empty());
        reset = control(DefectDetectorMenu.RESET, 120, 192, 80, Component.translatable(PREFIX + "reset"));
        requestRailroads(0, Optional.empty());
        rebuildRailroads();
    }

    private void requestRailroads(int page, Optional<String> mark) {
        ClientPacketDistributor.sendToServer(new DefectDetectorMenu.RailroadChoice(menu.containerId, page, mark));
    }

    void receiveRailroads(DefectDetectorMenu.Railroads page) {
        directory = page;
        rebuildRailroads();
    }

    private void rebuildRailroads() {
        railroadOptions.forEach(this::removeWidget);
        railroadOptions.clear();
        Component selected = directory == null || directory.mark().isEmpty() ? Component.translatable(PREFIX + "no_railroad")
            : directory.name().isEmpty() ? Component.literal(directory.mark())
            : new RosterData.Railroad(directory.mark(), directory.name()).label();
        railroad.setMessage(shortLabel(selected, 122).copy().append(dropdown ? " ▴" : " ▾"));
        railroad.setTooltip(Tooltip.create(selected));
        if (dropdown && directory != null) {
            railroadOption(Component.translatable(PREFIX + "no_railroad"), 0, "");
            for (int i = 0; i < directory.rows().size(); i++) {
                var entry = directory.rows().get(i);
                railroadOption(entry.label(), i + 1, entry.mark());
            }
            if (directory.last() > 0) {
                var previous = addRenderableWidget(Button.builder(Component.literal("‹"), b -> requestRailroads(directory.page() - 1, Optional.empty()))
                    .bounds(leftPos + 60, topPos + 175, 23, 16).build());
                var next = addRenderableWidget(Button.builder(Component.literal("›"), b -> requestRailroads(directory.page() + 1, Optional.empty()))
                    .bounds(leftPos + 177, topPos + 175, 23, 16).build());
                previous.active = directory.page() > 0;
                next.active = directory.page() < directory.last();
                railroadOptions.add(previous);
                railroadOptions.add(next);
            }
        }
        refresh();
    }

    private void railroadOption(Component label, int row, String mark) {
        var choice = addRenderableWidget(Button.builder(shortLabel(label, 130), button -> {
            requestRailroads(directory.page(), Optional.of(mark));
            dropdown = false;
            rebuildRailroads();
            setFocused(railroad);
        }).bounds(leftPos + 60, topPos + 64 + 15 * row, 140, 15).build());
        choice.setTooltip(Tooltip.create(label));
        railroadOptions.add(choice);
    }

    private Component shortLabel(Component label, int width) {
        return font.width(label) <= width ? label
            : Component.literal(font.plainSubstrByWidth(label.getString(), width - font.width("…")) + "…");
    }

    private void updateTrackFields(DetectorAnnouncement.TrackName track) {
        shownTrack = track;
        trackKind = track.kind();
        trackNumber.setValue(trackKind == DetectorAnnouncement.TrackKind.NONE ? "" : Integer.toString(track.number()));
    }

    private DetectorAnnouncement.@org.jspecify.annotations.Nullable TrackName trackFromFields() {
        if (trackKind == DetectorAnnouncement.TrackKind.NONE) return DetectorAnnouncement.TrackName.NONE;
        String value = trackNumber.getValue();
        if (!value.matches("[0-9]+")) return null;
        try {
            return new DetectorAnnouncement.TrackName(trackKind, Integer.parseInt(value));
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    private Button control(int id, int x, int y, int width, Component label) {
        return addRenderableWidget(Button.builder(label, button -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id))
            .bounds(leftPos + x, topPos + y, width, 15).build());
    }

    private Component switchLabel(int option) {
        return Component.translatable(PREFIX + (menu.enabled(option) ? "on" : "off"))
            .withColor(menu.enabled(option) ? 0xff9feeaa : 0xffdddddd);
    }

    private void refresh() {
        if (displayedMilepost != menu.milepost()) {
            displayedMilepost = menu.milepost();
            if (!milepost.isFocused()) milepost.setValue(DetectorAnnouncement.formatMilepost(displayedMilepost));
        }
        int candidate = DefectDetectorMenu.parseMilepost(milepost.getValue());
        apply.active = candidate >= 0 && candidate != menu.milepost();
        if (!menu.trackName().equals(shownTrack)) updateTrackFields(menu.trackName());
        var track = trackFromFields();
        trackType.setMessage(Component.translatable(PREFIX + switch (trackKind) {
            case NONE -> "no_track";
            case TRACK -> "track";
            case MAIN -> "main";
        }));
        trackType.visible = saveTrack.visible = !dropdown;
        trackNumber.visible = !dropdown && trackKind != DetectorAnnouncement.TrackKind.NONE;
        saveTrack.active = track != null && !track.equals(shownTrack);
        for (int option = 0; option < switches.length; option++) {
            switches[option].setMessage(switchLabel(option));
            switches[option].visible = !dropdown;
        }
        lower.visible = raise.visible = reset.visible = ending.visible = !dropdown;
        ending.setMessage(Component.translatable(PREFIX + switch (menu.ending()) {
            case END_OF_TRANSMISSION -> "ending_transmission";
            case DETECTOR_OUT -> "ending_detector_out";
            case NONE -> "ending_none";
        }));
        lower.active = menu.heightSteps() > DefectDetector.MIN_HEIGHT_STEPS;
        raise.active = menu.heightSteps() < DefectDetector.MAX_HEIGHT_STEPS;
        reset.active = menu.alarm();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refresh();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xff252c30);
        graphics.outline(leftPos, topPos, imageWidth, imageHeight, 0xff627077);
        graphics.fill(leftPos + 10, topPos + 185, leftPos + imageWidth - 10, topPos + 186, 0xff627077);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, 10, 8, 0xfff2f2f2, false);
        graphics.text(font, Component.translatable(PREFIX + "milepost"), 10, 27, 0xfff2f2f2, false);
        graphics.text(font, Component.translatable(PREFIX + "railroad"), 10, 50, 0xfff2f2f2, false);
        if (dropdown) return;
        graphics.text(font, Component.translatable(PREFIX + "track"), 10, 73, 0xfff2f2f2, false);
        for (int option = 0; option < SWITCHES.length; option++) {
            graphics.text(font, Component.translatable(PREFIX + SWITCHES[option]), 10, 96 + option * 17, 0xfff2f2f2, false);
        }
        int steps = menu.heightSteps();
        String clearance = steps / 2 + (steps % 2 == 0 ? "" : ".5");
        graphics.centeredText(font, Component.translatable(PREFIX + "blocks", clearance), 122, 147, 0xfff2f2f2);
        graphics.text(font, Component.translatable(PREFIX + "ending"), 10, 169, 0xfff2f2f2, false);
        graphics.text(font, Component.translatable(PREFIX + (menu.alarm() ? "alarm" : "normal")), 10, 196,
            menu.alarm() ? 0xffff956f : 0xff9feeaa, false);
    }
}
