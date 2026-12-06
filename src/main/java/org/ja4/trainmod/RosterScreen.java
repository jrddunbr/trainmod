package org.ja4.trainmod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;

final class RosterScreen extends AbstractContainerScreen<RosterMenu> {
    private static final int HEIGHT = 218;
    private static final int PAD = 12;
    private static final int INK = 0xff332d27;
    private static final int MUTED = 0xff6a5545;
    private static final int PAPER = 0xfff2e4c9;
    private static final int STRIPE = 0xffe8d7b9;
    private static final int GOLD = 0xffb27738;

    private RosterMenu.@Nullable Page page;
    private RosterMenu.View rosterOrder = RosterMenu.View.BY_TYPE;
    private RosterData.@Nullable Railroad directoryEntry;
    private String directoryName = "";
    private String directoryMark = "";
    private RosterData.@Nullable Railroad carRailroad;
    private String carNumber = "";
    private boolean carFormInitialized;
    private boolean dropdown;
    private boolean requested;
    private int sheetWidth;

    RosterScreen(RosterMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 410, HEIGHT);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public boolean isInGameUi() { return true; }

    @Override
    public int getImageWidth() { return sheetWidth; }

    @Override
    protected void init() {
        sheetWidth = Math.min(410, width - 12);
        super.init();
        leftPos = (width - sheetWidth) / 2;
        if (page != null) {
            switch (page.view()) {
                case BY_TYPE, BY_RAILROAD -> rosterWidgets();
                case DIRECTORY -> directoryWidgets();
                case EDIT_CAR -> carWidgets();
            }
        }
        if (!requested) {
            requested = true;
            request(rosterOrder, 0);
        }
    }

    void receive(RosterMenu.Page response) {
        page = response;
        if (response.target().isPresent() && !carFormInitialized) {
            var target = response.target().orElseThrow();
            carRailroad = target.railroad().orElse(null);
            carNumber = target.car().identity().carNumber();
            carFormInitialized = true;
        }
        if (response.message().equals("railroad_saved") || response.message().equals("railroad_removed")) clearDirectoryForm();
        rebuildWidgets();
    }

    private void request(RosterMenu.View view, int page) {
        ClientPacketDistributor.sendToServer(new RosterMenu.Query(menu.containerId, view, page));
    }

    private void update(RosterMenu.Change change, String previousMark, String mark, String value) {
        ClientPacketDistributor.sendToServer(new RosterMenu.Update(menu.containerId, change, previousMark, mark, value));
    }

    private void rosterWidgets() {
        int sortWidth = Math.min(80, (sheetWidth - 2 * PAD - 120) / 2);
        button(label("sort_type"), PAD, 36, sortWidth, 20, () -> sort(RosterMenu.View.BY_TYPE)).active =
            rosterOrder != RosterMenu.View.BY_TYPE;
        button(label("sort_railroad"), PAD + sortWidth + 4, 36, sortWidth + 6, 20, () -> sort(RosterMenu.View.BY_RAILROAD)).active =
            rosterOrder != RosterMenu.View.BY_RAILROAD;
        button(label("manage"), sheetWidth - PAD - 108, 36, 108, 20, () -> request(RosterMenu.View.DIRECTORY, 0));
        pageButtons(PAD, 191);
        doneButton();
    }

    private void sort(RosterMenu.View view) {
        rosterOrder = view;
        request(view, 0);
    }

    private void directoryWidgets() {
        int leftWidth = directoryColumnWidth();
        int formX = PAD + leftWidth + 12;
        int formWidth = sheetWidth - formX - PAD;
        button(label("back"), PAD, 36, leftWidth, 20, () -> request(rosterOrder, 0));
        button(label("add"), formX, 36, formWidth, 20, () -> {
            clearDirectoryForm();
            rebuildWidgets();
        });
        for (int index = 0; index < page.railroads().size(); index++) {
            var railroad = page.railroads().get(index);
            button(railroad.label(), PAD, 65 + 17 * index, leftWidth, 16, () -> {
                directoryEntry = railroad;
                directoryMark = railroad.mark();
                directoryName = railroad.name();
                rebuildWidgets();
            }).active = !railroad.equals(directoryEntry);
        }
        EditBox name = edit(label("name"), formX, 79, formWidth, RailroadSettings.MAX_NAME_LENGTH, directoryName);
        EditBox mark = edit(label("mark"), formX, 115, formWidth, RailroadSettings.MAX_MARK_LENGTH, directoryMark);
        int half = (formWidth - 4) / 2;
        Button save = button(label("save"), formX, 144, half, 20, () ->
            update(RosterMenu.Change.SAVE_RAILROAD, directoryEntry != null ? directoryEntry.mark() : "",
                directoryMark, directoryName));
        button(label("remove"), formX + half + 4, 144, half, 20, () ->
            update(RosterMenu.Change.REMOVE_RAILROAD, "", directoryEntry.mark(), "")).active = directoryEntry != null;
        save.active = validDirectoryForm();
        name.setResponder(text -> {
            directoryName = text;
            save.active = validDirectoryForm();
        });
        mark.setResponder(text -> {
            directoryMark = text;
            save.active = validDirectoryForm();
        });
        pageButtons(PAD, 191);
        doneButton();
    }

    private boolean validDirectoryForm() {
        return RailroadSettings.validName(directoryName) && RailroadSettings.validMark(directoryMark);
    }

    private void clearDirectoryForm() {
        directoryEntry = null;
        directoryName = "";
        directoryMark = "";
    }

    private void carWidgets() {
        int dropdownWidth = carColumnWidth();
        int numberX = PAD + dropdownWidth + 12;
        int numberWidth = sheetWidth - numberX - PAD;
        button(railroadDropdownLabel(carRailroad, dropdown), PAD, 68, dropdownWidth, 20, () -> {
            dropdown = !dropdown;
            rebuildWidgets();
        }).active = page.total() > 0;

        EditBox number = edit(label("car_number"), numberX, 68, numberWidth, RailroadSettings.MAX_NUMBER_DIGITS, carNumber);
        Button save = button(label("save"), sheetWidth - PAD - 152, 191, 72, 20, () ->
            update(RosterMenu.Change.ASSIGN_CAR, "", carRailroad.mark(), carNumber));
        save.active = carRailroad != null && RosterMenu.validCarNumber(carNumber);
        number.setResponder(text -> {
            carNumber = text;
            save.active = carRailroad != null && RosterMenu.validCarNumber(carNumber);
        });
        if (dropdown) {
            for (int index = 0; index < page.railroads().size(); index++) {
                var railroad = page.railroads().get(index);
                button(railroad.label(), PAD, 89 + 13 * index, dropdownWidth, 13, () -> {
                    carRailroad = railroad;
                    dropdown = false;
                    rebuildWidgets();
                });
            }
            pageButtons(PAD, 191);
        }
        button(Component.translatable("gui.cancel"), sheetWidth - PAD - 72, 191, 72, 20, this::onClose);
    }

    private void pageButtons(int x, int y) {
        if (page.total() <= RosterMenu.ROWS) return;
        button(Component.literal("<"), x, y, 22, 20, () -> request(page.view(), page.page() - 1)).active = page.page() > 0;
        button(Component.literal(">"), x + 78, y, 22, 20, () -> request(page.view(), page.page() + 1)).active =
            page.page() < (page.total() - 1) / RosterMenu.ROWS;
    }

    private void doneButton() {
        button(Component.translatable("gui.done"), sheetWidth - PAD - 72, 191, 72, 20, this::onClose);
    }

    private Button button(Component text, int x, int y, int width, int height, Runnable action) {
        var builder = Button.builder(fit(text, width - 8), selected -> action.run())
            .bounds(leftPos + x, topPos + y, width, height);
        if (font.width(text) > width - 8) builder.tooltip(Tooltip.create(text));
        return addRenderableWidget(builder.build());
    }

    private EditBox edit(Component name, int x, int y, int width, int limit, String value) {
        var field = new EditBox(font, leftPos + x, topPos + y, width, 20, name) {
            @Override
            public boolean keyPressed(KeyEvent event) {
                // Keep the field open for the character event that follows this key press.
                return super.keyPressed(event) || canConsumeInput()
                    && minecraft.options.keyInventory.isActiveAndMatches(InputConstants.getKey(event));
            }
        };
        field.setMaxLength(limit);
        field.setValue(value);
        return addRenderableWidget(field);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(leftPos + 3, topPos + 4, leftPos + sheetWidth + 3, topPos + HEIGHT + 4, 0x78000000);
        graphics.fill(leftPos, topPos, leftPos + sheetWidth, topPos + HEIGHT, PAPER);
        graphics.fill(leftPos, topPos, leftPos + sheetWidth, topPos + 27, 0xff302a27);
        graphics.fill(leftPos, topPos + 27, leftPos + sheetWidth, topPos + 29, GOLD);
        graphics.outline(leftPos, topPos, sheetWidth, HEIGHT, 0xff795135);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        text(graphics, getTitle().copy().withStyle(ChatFormatting.BOLD), PAD, 10, sheetWidth - 2 * PAD, 0xfff7e8c6);
        if (page == null) {
            text(graphics, label("loading"), PAD, 39, sheetWidth - 2 * PAD, MUTED);
            return;
        }
        switch (page.view()) {
            case BY_TYPE, BY_RAILROAD -> extractRoster(graphics, mouseX, mouseY);
            case DIRECTORY -> extractDirectory(graphics);
            case EDIT_CAR -> extractCar(graphics);
        }
        if (page.total() > RosterMenu.ROWS && (page.view() != RosterMenu.View.EDIT_CAR || dropdown)) {
            Component count = Component.literal((page.page() + 1) + " / " + ((page.total() - 1) / RosterMenu.ROWS + 1));
            graphics.text(font, count, PAD + 50 - font.width(count) / 2, 197, INK, false);
        }
        if (!page.message().isEmpty()) {
            int x = page.view() == RosterMenu.View.DIRECTORY ? PAD + directoryColumnWidth() + 12 : PAD;
            text(graphics, label(page.message()), x, 175, sheetWidth - x - PAD, MUTED);
        }
    }

    private void extractRoster(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int lineWidth = sheetWidth - 2 * PAD;
        int identityWidth = Math.max(88, lineWidth / 4);
        int typeWidth = (lineWidth - identityWidth) * 47 / 100;
        int railroadWidth = lineWidth - identityWidth - typeWidth;
        int railroadX = PAD + typeWidth;
        int identityX = railroadX + railroadWidth;
        text(graphics, label("type"), PAD + 3, 64, typeWidth - 6, MUTED);
        text(graphics, label("railroad"), railroadX + 3, 64, railroadWidth - 6, MUTED);
        text(graphics, label("mark_number"), identityX + 3, 64, identityWidth - 6, MUTED);
        graphics.fill(PAD, 75, sheetWidth - PAD, 76, GOLD);
        for (int index = 0; index < page.cars().size(); index++) {
            var car = page.cars().get(index);
            int y = 77 + index * 15;
            if ((index & 1) == 0) graphics.fill(PAD, y, sheetWidth - PAD, y + 15, STRIPE);
            Component name = typeName(car);
            Component railroad = Component.literal(car.identity().railroadName());
            Component identity = car.identity().label();
            text(graphics, name, PAD + 3, y + 3, typeWidth - 6, INK);
            text(graphics, railroad, railroadX + 3, y + 3, railroadWidth - 6, INK);
            text(graphics, identity, identityX + 3, y + 3, identityWidth - 6, INK);
            if (mouseY - topPos >= y && mouseY - topPos < y + 15 && mouseX - leftPos >= PAD && mouseX - leftPos < sheetWidth - PAD) {
                int x = mouseX - leftPos;
                Component hovered = x < railroadX ? name : x < identityX ? railroad : identity;
                int available = x < railroadX ? typeWidth : x < identityX ? railroadWidth : identityWidth;
                if (font.width(hovered) > available - 6) graphics.setTooltipForNextFrame(font, hovered, mouseX, mouseY);
            }
        }
        if (page.cars().isEmpty()) text(graphics, label("no_cars"), PAD, 87, lineWidth, MUTED);
        text(graphics, Component.translatable("menu.trainmod.roster.car_count", page.total()), PAD + 111, 197,
            sheetWidth - 2 * PAD - 193, MUTED);
    }

    private void extractDirectory(GuiGraphicsExtractor graphics) {
        int formX = PAD + directoryColumnWidth() + 12;
        int formWidth = sheetWidth - formX - PAD;
        if (page.railroads().isEmpty()) text(graphics, label("no_railroads"), PAD, 70, directoryColumnWidth(), MUTED);
        text(graphics, label("name"), formX, 66, formWidth, MUTED);
        text(graphics, label("mark"), formX, 102, formWidth, MUTED);
    }

    private void extractCar(GuiGraphicsExtractor graphics) {
        if (page.target().isPresent()) {
            var car = page.target().orElseThrow().car();
            text(graphics, typeName(car).copy().append(" · ").append(car.identity().label()), PAD, 36,
                sheetWidth - 2 * PAD, INK);
        }
        text(graphics, label("railroad"), PAD, 55, carColumnWidth(), MUTED);
        int numberX = PAD + carColumnWidth() + 12;
        text(graphics, label("car_number"), numberX, 55, sheetWidth - numberX - PAD, MUTED);
        if (page.railroads().isEmpty()) text(graphics, label("no_railroads"), PAD, 96, carColumnWidth(), MUTED);
    }

    private int directoryColumnWidth() { return (sheetWidth - 2 * PAD - 12) * 54 / 100; }

    private int carColumnWidth() { return (sheetWidth - 2 * PAD - 12) * 61 / 100; }

    private void text(GuiGraphicsExtractor graphics, Component value, int x, int y, int width, int color) {
        graphics.text(font, fit(value, width), x, y, color, false);
    }

    private Component fit(Component value, int width) {
        if (font.width(value) <= width) return value;
        return Component.literal(font.plainSubstrByWidth(value.getString(), Math.max(0, width - font.width("…"))) + "…");
    }

    private static Component label(String key) { return Component.translatable("menu.trainmod.roster." + key); }

    private static Component typeName(RosterData.Car car) {
        String kind = car.kind();
        return Component.translatable("entity." + (kind.contains(":") ? kind.replace(':', '.') : "trainmod." + kind));
    }

    static Component railroadDropdownLabel(RosterData.@Nullable Railroad railroad, boolean expanded) {
        return Component.literal(expanded ? "▴ " : "▾ ").append(railroad != null ? railroad.label() : label("choose_railroad"));
    }
}
