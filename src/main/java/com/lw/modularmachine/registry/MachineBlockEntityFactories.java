package com.lw.modularmachine.registry;

import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.ServerTicking;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Internal. Resolve block holders only in the deferred entity type callback.
 */
final class MachineBlockEntityFactories {

    private MachineBlockEntityFactories() {}

    // The supplier keeps optional host classes out of static initialization.
    record Factory<T extends BlockEntity>(Class<T> type, BlockEntityType.BlockEntitySupplier<T> constructor) {}

    @SafeVarargs
    static <T extends BlockEntity> DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> entity(String name, Supplier<Factory<T>> factory, DeferredBlock<? extends MMBaseBlock<T>>... blocks) {
        return entity(name, factory, Arrays.asList(blocks));
    }

    // A fixed family is either fully enabled or absent.
    static <T extends BlockEntity> DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> entity(String name, Supplier<Factory<T>> factory, Collection<? extends DeferredBlock<? extends MMBaseBlock<T>>> blocks) {
        if (blocks.isEmpty() || blocks.stream().allMatch(Objects::isNull)) {
            return null;
        }
        if (blocks.stream().anyMatch(Objects::isNull)) {
            throw new IllegalStateException("Incomplete block registration for " + name);
        }
        return entity(name, factory, blocks::stream);
    }

    // Late catalogs and always-registered types may supply an empty stream.
    static <T extends BlockEntity> DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> entity(String name, Supplier<Factory<T>> factory, Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> blocks) {
        return MachineRegistries.BLOCK_ENTITIES.register(name, id -> {
            var definition = factory.get();
            return create(id, definition.type(), definition.constructor(), blocks.get());
        });
    }

    static <T extends BlockEntity> BlockEntityType<T> create(ResourceLocation id, Class<T> entityClass, BlockEntityType.BlockEntitySupplier<T> factory, Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>> definitions) {
        var holders = definitions.toList();
        var blocks = holders.stream().map(DeferredBlock::get).toList();
        var seen = new HashSet<Block>();
        for (int i = 0; i < blocks.size(); i++) {
            if (!seen.add(blocks.get(i))) {
                throw new IllegalStateException("Duplicate block " + holders.get(i).getId() + " for " + id);
            }
        }

        var type = BlockEntityType.Builder.of(factory, blocks.toArray(Block[]::new)).build(null);
        BlockEntityTicker<T> ticker = ServerTicking.class
                .isAssignableFrom(entityClass) ? (level, pos, state, entity) -> ((ServerTicking) entity).serverTick() : null;
        var binding = new MMBaseBlock.Binding<>(id, entityClass, type, ticker);
        for (int i = 0; i < blocks.size(); i++) {
            blocks.get(i).bindEntity(holders.get(i).getId(), binding);
        }
        return type;
    }

    static void verifyBindings(RegisterEvent event) {
        if (!event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            return;
        }
        for (var holder : MachineRegistries.BLOCKS.getEntries()) {
            if (holder.get() instanceof MMBaseBlock<?> block && !block.hasEntityBinding()) {
                throw new IllegalStateException("Missing block entity registration for " + holder.getId());
            }
        }
        for (var holder : ExternalHatchRegistrationRegistry.registeredBlocks()) {
            if (!holder.get().hasEntityBinding()) {
                throw new IllegalStateException("Missing shared port entity registration for external block " + holder.getId());
            }
        }
    }
}
