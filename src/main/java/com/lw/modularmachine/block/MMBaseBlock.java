package com.lw.modularmachine.block;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Internal. Each block receives its immutable binding during entity
 * registration.
 */
public abstract class MMBaseBlock<T extends BlockEntity> extends BaseEntityBlock {

    public record Binding<T extends BlockEntity>(
                                                 ResourceLocation id,
                                                 Class<T> entityClass,
                                                 BlockEntityType<T> type,
                                                 @Nullable BlockEntityTicker<T> serverTicker) {}

    private @Nullable Binding<T> binding;
    private List<Function<ItemStack, List<Component>>> registeredTooltips = List.of();
    private boolean registeredTooltipsInstalled;

    // Keep the vanilla properties field. Only the registered instance is valid for
    // its entity type.
    private final MapCodec<MMBaseBlock<T>> codec = simpleCodec(properties -> this).validate(
            block -> block == this && binding != null ? DataResult.success(block) : DataResult.error(() -> "Unbound or different block for " + this));

    protected MMBaseBlock(Properties properties) {
        super(properties);
    }

    /** Internal registration hook for tooltip lines declared in the content chain. */
    public final void installRegisteredTooltips(List<Function<ItemStack, List<Component>>> tooltips) {
        if (registeredTooltipsInstalled) {
            throw new IllegalStateException("Registered tooltips were already installed for " + this);
        }
        registeredTooltipsInstalled = true;
        registeredTooltips = List.copyOf(tooltips);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        registeredTooltips.forEach(registeredTooltip -> tooltip.addAll(registeredTooltip.apply(stack)));
    }

    @Override
    protected final MapCodec<MMBaseBlock<T>> codec() {
        return codec;
    }

    /** Internal registration hook. All variants of a type share one binding. */
    public final void bindEntity(ResourceLocation blockId, Binding<T> next) {
        if (binding != null) {
            throw new IllegalStateException("Duplicate entity binding for " + blockId + ": " + binding.id() + " and " + next.id());
        }
        if (!next.type().isValid(defaultBlockState())) {
            throw new IllegalArgumentException("Invalid block " + blockId + " for " + next.id());
        }
        binding = next;
    }

    public final boolean hasEntityBinding() {
        return binding != null;
    }

    @Override
    public final T newBlockEntity(BlockPos pos, BlockState state) {
        if (binding == null) {
            throw new IllegalStateException("Missing entity binding for " + this);
        }
        if (!state.is(this)) {
            throw new IllegalArgumentException("Unexpected block state " + state + " for " + binding.id());
        }
        return binding.type().create(pos, state);
    }

    public final @Nullable T getBlockEntity(BlockGetter level, BlockPos pos) {
        return binding == null ? null : matchingEntity(level.getBlockEntity(pos));
    }

    protected final @Nullable T matchingEntity(@Nullable BlockEntity entity) {
        if (binding == null || entity == null || entity.getType() != binding.type() || !binding.entityClass().isInstance(entity)) {
            return null;
        }
        return binding.entityClass().cast(entity);
    }

    @Override
    public final <E extends BlockEntity> @Nullable BlockEntityTicker<E> getTicker(Level level, BlockState state, BlockEntityType<E> type) {
        if (level.isClientSide || binding == null || binding.serverTicker() == null) {
            return null;
        }
        return createTickerHelper(type, binding.type(), binding.serverTicker());
    }

    protected final InteractionResult openMenu(Level level, BlockPos pos, Player player) {
        return openMenu(level, pos, player, entity -> true);
    }

    protected final InteractionResult openMenu(Level level, BlockPos pos, Player player, Predicate<T> allowed) {
        if (!level.isClientSide && player instanceof ServerPlayer server) {
            T entity = getBlockEntity(level, pos);
            if (entity instanceof MenuProvider provider && allowed.test(entity)) {
                server.openMenu(provider, pos);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    protected final void writeDropData(List<ItemStack> drops, T entity, Function<ItemStack, CompoundTag> data) {
        for (var stack : drops) {
            if (stack.is(asItem())) {
                BlockItem.setBlockEntityData(stack, entity.getType(), data.apply(stack));
            }
        }
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }
}
