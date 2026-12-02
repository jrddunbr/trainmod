package org.ja4.trainmod;

import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class PersonalRailroadsScreen extends Screen {
    private final Screen parent;
    private final Consumer<ClientConfig.Railroads> apply;
    private final TreeMap<String, RosterData.Railroad> railroads = new TreeMap<>();
    private RosterData.Railroad defaultRailroad;
    private String editingMark = "";
    private String name = "";
    private String mark = "";
    private int page;
    private int left;
    private int top;
    private int formX;

    PersonalRailroadsScreen(Screen parent, ClientConfig.Railroads source, Consumer<ClientConfig.Railroads> apply) {
        super(Component.translatable("trainmod.configuration.personalRailroads"));
        this.parent = parent;
        this.apply = apply;
        defaultRailroad = source.selected();
        for (var railroad : source.entries()) railroads.put(railroad.mark(), railroad);
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(410, width - 16);
        left = (width - panelWidth) / 2;
        top = Math.max(0, (height - 204) / 2);
        int listWidth = (panelWidth - 12) / 2;
        formX = left + listWidth + 12;
        int formWidth = panelWidth - listWidth - 12;
        int rows = Math.clamp((height - top - 75) / 18, 1, RosterMenu.ROWS);
        int lastPage = (railroads.size() - 1) / rows;
        page = Math.clamp(page, 0, lastPage);

        int y = top + 34;
        for (var railroad : railroads.values().stream().skip((long) page * rows).limit(rows).toList()) {
            button(railroad.label(), left, y, listWidth, 16, () -> edit(railroad)).active = !editingMark.equals(railroad.mark());
            y += 18;
        }
        if (lastPage > 0) {
            button(Component.literal("<"), left, y + 3, 26, 20, () -> {
                page--;
                rebuildWidgets();
            }).active = page > 0;
            button(Component.literal(">"), left + 30, y + 3, 26, 20, () -> {
                page++;
                rebuildWidgets();
            }).active = page < lastPage;
        }

        button(label("add"), formX, top + 34, formWidth, 20, this::clearEditor);
        var nameField = field(label("name"), top + 69, formWidth, RailroadSettings.MAX_NAME_LENGTH, name);
        var markField = field(label("mark"), top + 104, formWidth, RailroadSettings.MAX_MARK_LENGTH, mark);
        int half = (formWidth - 4) / 2;
        var save = button(label("save"), formX, top + 129, half, 20, this::saveEntry);
        var remove = button(label("remove"), formX + half + 4, top + 129, half, 20, this::removeEntry);
        remove.active = !editingMark.isEmpty() && railroads.size() > 1;
        if (railroads.size() == 1 && !editingMark.isEmpty()) {
            remove.setTooltip(Tooltip.create(Component.translatable("trainmod.configuration.personalRailroads.last")));
        }
        save.active = validEntry();
        nameField.setResponder(value -> {
            name = value;
            save.active = validEntry();
        });
        markField.setResponder(value -> {
            mark = value;
            save.active = validEntry();
        });
        button(CommonComponents.GUI_DONE, left + panelWidth - 72, height - 28, 72, 20, () -> {
            apply.accept(new ClientConfig.Railroads(List.copyOf(railroads.values()), defaultRailroad));
            onClose();
        });
        button(CommonComponents.GUI_CANCEL, left + panelWidth - 148, height - 28, 72, 20, this::onClose);
    }

    private boolean validEntry() {
        if (!RailroadSettings.validMark(mark) || !RailroadSettings.validName(name)) return false;
        String normalized = mark.toUpperCase(Locale.ROOT);
        return editingMark.equals(normalized) || !railroads.containsKey(normalized);
    }

    private void edit(RosterData.Railroad railroad) {
        editingMark = railroad.mark();
        mark = railroad.mark();
        name = railroad.name();
        rebuildWidgets();
    }

    private void clearEditor() {
        editingMark = "";
        mark = "";
        name = "";
        rebuildWidgets();
    }

    private void saveEntry() {
        if (!validEntry()) return;
        var railroad = new RosterData.Railroad(mark.toUpperCase(Locale.ROOT), name.strip());
        if (!editingMark.isEmpty()) railroads.remove(editingMark);
        railroads.put(railroad.mark(), railroad);
        if (editingMark.equals(defaultRailroad.mark())) defaultRailroad = railroad;
        edit(railroad);
    }

    private void removeEntry() {
        if (editingMark.isEmpty() || railroads.size() <= 1) return;
        railroads.remove(editingMark);
        if (editingMark.equals(defaultRailroad.mark())) defaultRailroad = railroads.firstEntry().getValue();
        clearEditor();
    }

    private EditBox field(Component label, int y, int width, int limit, String value) {
        var field = new EditBox(font, formX, y, width, 20, label);
        field.setMaxLength(limit);
        field.setValue(value);
        return addRenderableWidget(field);
    }

    private Button button(Component text, int x, int y, int width, int height, Runnable action) {
        int available = width - 8;
        Component display = font.width(text) <= available ? text : Component.literal(
            font.plainSubstrByWidth(text.getString(), Math.max(0, available - font.width("…"))) + "…");
        var builder = Button.builder(display, selected -> action.run()).bounds(x, y, width, height);
        if (display != text) builder.tooltip(Tooltip.create(text));
        return addRenderableWidget(builder.build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.centeredText(font, getTitle(), width / 2, top + 10, 0xffffffff);
        graphics.text(font, label("name"), formX, top + 58, 0xffffffff);
        graphics.text(font, label("mark"), formX, top + 93, 0xffffffff);
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    private static Component label(String key) { return Component.translatable("menu.trainmod.roster." + key); }
}
