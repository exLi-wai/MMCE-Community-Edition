package com.lw.modularmachine.blockentity.naturesaura;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import de.ellpeck.naturesaura.api.aura.chunk.IAuraChunk;
import de.ellpeck.naturesaura.api.aura.type.IAuraType;

public final class AuraInputHatchBlockEntity extends MMBaseBlockEntity implements MachineColorable, RecipeBufferComponent.Host, ServerTicking {

    private final RecipeBufferComponent buffer;
    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public RecipeBufferComponent recipeBuffer() {
        return buffer;
    }

    private static final int RADIUS = 20;

    public AuraInputHatchBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.AURA_INPUT_ENTITY.get(), position, state, ClientSync.VISUAL);
        buffer = addComponent(
                new RecipeBufferComponent(this, MachineConfig.auraInputCapacity(), "natural_aura", true, Long.MAX_VALUE, null));
    }

    @Override
    public void serverTick() {
        if (!buffer.live() || RecipeLifecyclePublisher.isDispatching() || !(level instanceof ServerLevel server) || Math.floorMod(server.getGameTime() + worldPosition.asLong(), 10) != 0) {
            return;
        }
        int requested = (int) Math.min(buffer.space(), 6_400);
        var type = IAuraType.forLevel(server);
        if (requested == 0 || type == null || !loadedNeighborhood(server)) {
            return;
        }
        requested = Math.min(requested, IAuraChunk.getAuraInArea(server, worldPosition, RADIUS));
        if (requested <= 0) {
            return;
        }
        var position = IAuraChunk.getHighestSpot(server, worldPosition, RADIUS, worldPosition);
        if (position != null && server.hasChunkAt(position)) {
            var chunk = IAuraChunk.getAuraChunk(server, position);
            if (chunk != null && type.isSimilar(chunk.getType())) {
                int accepted = chunk.drainAura(position, requested, false, false);
                buffer.receive(Math.clamp(accepted, 0, requested), false);
            }
        }
    }

    private boolean loadedNeighborhood(ServerLevel server) {
        for (int chunkX = (worldPosition.getX() - RADIUS) >> 4; chunkX <= (worldPosition.getX() + RADIUS) >> 4; chunkX++) {
            for (int chunkZ = (worldPosition.getZ() - RADIUS) >> 4; chunkZ <= (worldPosition
                    .getZ() + RADIUS) >> 4; chunkZ++) {
                if (server.getChunkSource().getChunkNow(chunkX, chunkZ) == null) {
                    return false;
                }
            }
        }
        return true;
    }
}
