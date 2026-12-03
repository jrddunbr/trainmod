package org.ja4.trainmod;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class TrainFuelHud {
    private static final int PADDING = 5;
    private static final int ROW_HEIGHT = 15;

    private TrainFuelHud() {}

    static void extract(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        var client = Minecraft.getInstance();
        var player = client.player;
        if (player == null || client.gui.hud.isHidden() || client.gui.screen() != null
            || !(player.getVehicle() instanceof TrainVehicle vehicle) || vehicle.getControllingPassenger() != player) return;

        var gauges = vehicle.fuelGauges();
        if (gauges.isEmpty()) return;
        var labels = gauges.stream().map(FuelGauges.Gauge::label).toList();
        int width = Math.max(86, labels.stream().mapToInt(client.font::width).max().orElse(0) + 2 * PADDING);
        int height = gauges.size() * ROW_HEIGHT + 2 * PADDING - 2;
        int x = graphics.guiWidth() / 2 + 100;
        int y = graphics.guiHeight() - 28 - height;
        if (x + width > graphics.guiWidth() - 6) {
            x = Math.max(4, (graphics.guiWidth() - width) / 2);
            y = graphics.guiHeight() - 85 - height;
        }
        y = Math.max(4, y);
        graphics.fill(x, y, x + width, y + height, 0xc21a1b20);
        int left = x + PADDING, right = x + width - PADDING;
        for (int row = 0; row < gauges.size(); row++) {
            var gauge = gauges.get(row);
            int top = y + PADDING + row * ROW_HEIGHT;
            graphics.text(client.font, labels.get(row), left, top, 0xffeeeeee, false);
            graphics.fill(left, top + 10, right, top + 13, 0xff454750);
            int fill = Math.ceilDiv((right - left) * gauge.percent(), 100);
            if (fill > 0) graphics.fill(left, top + 10, left + fill, top + 13, gauge.supply().color);
        }
    }
}
