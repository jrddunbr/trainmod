package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.ja4.trainmod.api.TracksideEquipment;

abstract class TypedEquipmentLabel extends DispatchLabel {
    private static final String TYPE_TAG = "EquipmentType";
    private final TracksideEquipment equipment;
    private Identifier type = EquipmentTypes.DEFAULT;

    TypedEquipmentLabel(BlockEntityType<?> blockEntity, BlockPos pos, BlockState state, TracksideEquipment equipment) {
        super(blockEntity, pos, state);
        this.equipment = equipment;
    }

    final Identifier type() { return type; }

    @Override
    protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        type = components.getOrDefault(EquipmentTypes.component(equipment), type);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        type = input.read(TYPE_TAG, Identifier.CODEC).orElse(EquipmentTypes.DEFAULT);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store(TYPE_TAG, Identifier.CODEC, type);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = super.getUpdateTag(registries);
        tag.putString(TYPE_TAG, type.toString());
        return tag;
    }
}
