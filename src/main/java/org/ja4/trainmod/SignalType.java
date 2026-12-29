package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.network.chat.Component;
import org.ja4.trainmod.api.TracksideEquipment;
import net.neoforged.neoforge.registries.NewDatapackRegistryEvent;

/** Visuals for the existing CTC aspects. Coordinates and dimensions are in model pixels. */
record SignalType(String name, List<Box> housing, Map<String, Lamp> lamps, Optional<Arm> arm,
                  Map<String, Display> aspects, Optional<String> translationKey) implements TracksideEquipment.Definition {
    static final ResourceKey<Registry<TracksideEquipment.Definition>> REGISTRY = TracksideEquipment.SIGNAL.registryKey();
    static final Identifier SEARCHLIGHT = id("searchlight");
    static final Identifier POSITION_LIGHT = id("color_position_light");
    static final Identifier SEMAPHORE = id("semaphore");

    private static final Codec<Float> OFFSET = Codec.floatRange(-16, 16);
    private static final Codec<Float> SIZE = Codec.floatRange(0.05f, 16);
    private static final Codec<Integer> COLOR = Codec.intRange(0, 0xFFFFFF);
    private static final Codec<SignalType> CODEC = RecordCodecBuilder.<SignalType>create(instance -> instance.group(
        Codec.STRING.fieldOf("name").forGetter(SignalType::name),
        Box.CODEC.listOf(0, 32).optionalFieldOf("housing", List.of()).forGetter(SignalType::housing),
        Codec.unboundedMap(Codec.STRING, Lamp.CODEC).optionalFieldOf("lamps", Map.of()).forGetter(SignalType::lamps),
        Arm.CODEC.optionalFieldOf("arm").forGetter(SignalType::arm),
        Codec.unboundedMap(Codec.STRING, Display.CODEC).fieldOf("aspects").forGetter(SignalType::aspects),
        Codec.STRING.optionalFieldOf("translation_key").forGetter(SignalType::translationKey)
    ).apply(instance, SignalType::new)).validate(SignalType::validate);

    record Box(float x, float y, float z, float width, float height, float depth, int color) {
        static final Codec<Box> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            OFFSET.fieldOf("x").forGetter(Box::x), OFFSET.fieldOf("y").forGetter(Box::y),
            OFFSET.fieldOf("z").forGetter(Box::z), SIZE.fieldOf("width").forGetter(Box::width),
            SIZE.fieldOf("height").forGetter(Box::height), SIZE.fieldOf("depth").forGetter(Box::depth),
            COLOR.fieldOf("color").forGetter(Box::color)
        ).apply(instance, Box::new));
    }

    record Lamp(float x, float y, float z, float radius) {
        static final Codec<Lamp> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            OFFSET.fieldOf("x").forGetter(Lamp::x), OFFSET.fieldOf("y").forGetter(Lamp::y),
            OFFSET.fieldOf("z").forGetter(Lamp::z), Codec.floatRange(0.05f, 4).fieldOf("radius").forGetter(Lamp::radius)
        ).apply(instance, Lamp::new));
    }

    record Arm(float length, int color, int stripeColor) {
        static final Codec<Arm> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            SIZE.fieldOf("length").forGetter(Arm::length), COLOR.fieldOf("color").forGetter(Arm::color),
            COLOR.fieldOf("stripe_color").forGetter(Arm::stripeColor)
        ).apply(instance, Arm::new));
    }

    record Display(Map<String, Integer> lamps, float armAngle, int flashTicks) {
        static final Codec<Display> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, COLOR).optionalFieldOf("lamps", Map.of()).forGetter(Display::lamps),
            Codec.floatRange(-90, 90).optionalFieldOf("arm_angle", 0f).forGetter(Display::armAngle),
            Codec.intRange(0, 200).optionalFieldOf("flash_ticks", 0).forGetter(Display::flashTicks)
        ).apply(instance, Display::new));

        boolean lampsOn(long tick) { return flashTicks == 0 || (tick / flashTicks & 1) == 0; }
    }

    private DataResult<SignalType> validate() {
        if (name.isBlank() || name.length() > 100) return DataResult.error(() -> "Signal name must contain 1 to 100 characters");
        if (lamps.size() > 16) return DataResult.error(() -> "A signal may have at most 16 lamps");
        if (lamps.isEmpty() && arm.isEmpty()) return DataResult.error(() -> "A signal needs a lamp or semaphore arm");
        var required = List.of(TrafficControl.Aspect.values()).stream().map(SignalType::aspectId).toList();
        if (aspects.size() != required.size() || !aspects.keySet().containsAll(required)) {
            return DataResult.error(() -> "Signal aspects must be " + required);
        }
        for (var display : aspects.values()) {
            if (!lamps.keySet().containsAll(display.lamps.keySet())) {
                return DataResult.error(() -> "An aspect refers to a lamp missing from the signal");
            }
        }
        return DataResult.success(this);
    }

    Display display(TrafficControl.Aspect aspect) { return aspects.get(aspectId(aspect)); }

    @Override
    public Component displayName() { return EquipmentTypes.name(name, translationKey); }

    static void register(NewDatapackRegistryEvent event) {
        Codec<TracksideEquipment.Definition> codec = CODEC.xmap(value -> value, value -> (SignalType) value);
        event.worldRegistry(REGISTRY, codec, codec);
    }

    private static String aspectId(TrafficControl.Aspect aspect) { return aspect.name().toLowerCase(Locale.ROOT); }

    private static Identifier id(String name) { return Identifier.fromNamespaceAndPath(Trainmod.ID, name); }
}
