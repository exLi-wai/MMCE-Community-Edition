package com.lw.modularmachine.item;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.blueprint.BlueprintPreviewActions;
import com.lw.modularmachine.machine.blueprint.MachineBlueprint;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.registry.MachineDataComponents;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Registered identity with the shared machine detail preview interaction.
 */
public final class MachineBlueprintItem extends Item {

    private final DedicatedControllerCatalog.Machine machine;

    public MachineBlueprintItem(Properties properties, DedicatedControllerCatalog.Machine machine) {
        super(properties);
        this.machine = machine;
    }

    public ResourceLocation machineId() {
        return machine.id();
    }

    /** Localized machine name without the item's "blueprint" wrapper. */
    public Component machineName() {
        return Component.translatable(machine.translationKey());
    }

    public static MachineBlueprint.Binding binding(ItemStack stack) {
        if (!(stack.getItem() instanceof MachineBlueprintItem item)) {
            return null;
        }
        var pose = stack.getOrDefault(MachineDataComponents.BLUEPRINT.get(), MachineBlueprint.of(MachineOrientation.IDENTITY));
        return new MachineBlueprint.Binding(item.machineId(), pose.orientation());
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable("item.mmcece.registered_blueprint");
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getLevel().isClientSide) {
            BlueprintPreviewActions.openClient(machineId());
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide) {
            BlueprintPreviewActions.openClient(machineId());
        }
        return InteractionResultHolder.pass(player.getItemInHand(hand));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable(machine.translationKey()));
        lines.add(Component.translatable("tooltip.mmcece.registered_blueprint"));
    }
}
