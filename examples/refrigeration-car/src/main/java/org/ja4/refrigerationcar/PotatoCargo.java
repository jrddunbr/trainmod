package org.ja4.refrigerationcar;

import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/** A shared inventory for the open menus and the server tick. The API tag is its durable storage. */
final class PotatoCargo extends SimpleContainer {
    static final int ROWS = 3;
    private static final int SLOTS = ROWS * 9;
    private static final long SPOIL_TICKS = 1_200;

    private final Entity car;
    private final long[] deadlines = new long[SLOTS];
    private final int[] potatoCounts = new int[SLOTS];

    PotatoCargo(Entity car) {
        super(SLOTS);
        this.car = car;
        var level = car.level();
        RefrigerationCar.CAR.state(car).flatMap(state -> state.getCompound("cargo")).ifPresent(saved -> {
            ContainerHelper.loadAllItems(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved), getItems());
            saved.getLongArray("spoil_at").ifPresent(values ->
                System.arraycopy(values, 0, deadlines, 0, Math.min(values.length, deadlines.length)));
        });
        for (int slot = 0; slot < SLOTS; slot++) potatoCounts[slot] = potatoCount(slot);
        updateDeadlines(level.getGameTime());
    }

    void spoil(long now) {
        for (int slot = 0; slot < SLOTS; slot++) {
            if (deadlines[slot] != 0 && now >= deadlines[slot] && getItem(slot).is(Items.POTATO)) {
                setItem(slot, new ItemStack(RefrigerationCar.ROTTEN_POTATO.get(), getItem(slot).getCount()));
            }
        }
    }

    double additionalMass() {
        double load = 0;
        for (var stack : getItems()) {
            if (!stack.isEmpty()) load += (double) stack.getCount() / stack.getMaxStackSize();
        }
        return load / SLOTS;
    }

    @Override
    public void setChanged() {
        var level = car.level();
        updateDeadlines(level.getGameTime());
        RefrigerationCar.CAR.state(car).ifPresent(state -> {
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            ContainerHelper.saveAllItems(output, getItems());
            var saved = output.buildResult();
            saved.putLongArray("spoil_at", deadlines.clone());
            state.put("cargo", saved);
        });
        super.setChanged();
    }

    private void updateDeadlines(long now) {
        for (int slot = 0; slot < SLOTS; slot++) {
            int count = potatoCount(slot);
            if (count == 0) deadlines[slot] = 0;
            else if (count > potatoCounts[slot] || deadlines[slot] == 0) {
                deadlines[slot] = now + SPOIL_TICKS;
            }
            potatoCounts[slot] = count;
        }
    }

    private int potatoCount(int slot) {
        var stack = getItem(slot);
        return stack.is(Items.POTATO) ? stack.getCount() : 0;
    }
}
