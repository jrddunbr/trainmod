package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientSmokeFixture {
    private static final String WORLD = System.getProperty("trainmod.clientFixture");
    private static boolean opened;

    @SubscribeEvent
    static void tick(ClientTickEvent.Pre event) {
        if (WORLD == null || opened) return;
        var client = Minecraft.getInstance();
        if (client.gui.overlay() != null) return;
        if (client.gui.screen() instanceof AccessibilityOnboardingScreen onboarding) {
            onboarding.onClose();
            return;
        }
        if (!(client.gui.screen() instanceof TitleScreen title)) return;
        opened = true;
        String mode = System.getProperty("trainmod.clientAdditionsSmoke");
        if (("jeiExtruder".equals(mode) || "jeiAndBentTrack".equals(mode)) && !ModList.get().isLoaded("jei")) {
            LogUtils.getLogger().error("TRAINMOD CLIENT FIXTURE FAILED: put the NeoForge JEI JAR in run/client-verification/mods");
            client.stop();
            return;
        }
        client.options.pauseOnLostFocus = false;
        var worlds = client.createWorldOpenFlows();
        if (client.getLevelSource().levelExists(WORLD)) {
            LogUtils.getLogger().info("Opening Trainmod client fixture {}", WORLD);
            worlds.openWorld(WORLD, () -> {
                LogUtils.getLogger().error("TRAINMOD CLIENT FIXTURE FAILED to open {}", WORLD);
                client.stop();
            });
        } else {
            LogUtils.getLogger().info("Creating Trainmod client fixture {}", WORLD);
            var settings = new LevelSettings("Trainmod Verification", GameType.CREATIVE,
                LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
            worlds.createFreshLevel(WORLD, settings, new WorldOptions(0, false, false), registries ->
                registries.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), title);
        }
    }
}
