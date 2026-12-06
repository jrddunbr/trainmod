package org.ja4.trainmod;

import java.util.List;
import net.minecraft.network.chat.Component;

final class FuelGauges {
    enum Supply {
        DIESEL("diesel", 0xffd9a654), WATER("water", 0xff67aaf0), COAL("coal", 0xffb2a6a0),
        BATTERY("battery", 0xff73ca90), PACK("pack", 0xff66c8bb), SPEED("speed", 0xffedbd61);

        final String key;
        final int color;

        Supply(String name, int color) {
            key = "hud.trainmod.fuel." + name;
            this.color = color;
        }
    }

    record Gauge(Supply supply, int value) {
        int percent() { return supply == Supply.SPEED ? value * 100 / TrainControls.SPEED_STEPS : value; }

        Component label() {
            if (supply == Supply.SPEED) return Component.translatable(supply.key, value, TrainControls.SPEED_STEPS);
            return Component.translatable("hud.trainmod.fuel.level", Component.translatable(supply.key), value);
        }
    }

    private FuelGauges() {}

    static int pair(int primary, int secondary) {
        // Zero in the second byte means that no optional gauge is installed.
        return primary | ((secondary + 1) << 8);
    }

    static List<Gauge> gauges(TrainVehicle.Kind kind, int levels) {
        int primary = levels & 0xff;
        int secondary = (levels >>> 8) - 1;
        return switch (kind) {
            case TUNNEL_BORE -> List.of(new Gauge(Supply.DIESEL, primary));
            case LOCOMOTIVE -> List.of(new Gauge(Supply.DIESEL, primary), new Gauge(Supply.SPEED, Math.max(0, secondary)));
            case STEAM_LOCOMOTIVE, MODEL_60, TENDER, MODEL_60_TENDER ->
                List.of(new Gauge(Supply.WATER, primary), new Gauge(Supply.COAL, Math.max(0, secondary)));
            case PRR_P5A -> List.of(new Gauge(Supply.SPEED, primary));
            case ELECTRIC_SHUNTER -> List.of(new Gauge(Supply.BATTERY, primary));
            case BATTERY_SHUNTER -> secondary < 0 ? List.of(new Gauge(Supply.BATTERY, primary))
                : List.of(new Gauge(Supply.BATTERY, primary), new Gauge(Supply.PACK, secondary));
            default -> List.of();
        };
    }
}
