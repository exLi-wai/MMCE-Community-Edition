package com.lw.modularmachine.item;

import com.lw.modularmachine.item.tool.WrenchInteractions;
import com.lw.modularmachine.machine.configuration.ConfigurationCardService;
import com.lw.modularmachine.registry.MachineDataComponents;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;

import java.util.Arrays;
import java.util.List;

/**
 * Block interactions have one authoritative entry in ConfigurationCardService.
 */
public final class ConfigurationCardItem extends Item {

    public ConfigurationCardItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player.isShiftKeyDown()) {
            if (player instanceof ServerPlayer server) {
                ConfigurationCardService.clear(server, hand);
            }
            return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
        }
        return InteractionResultHolder.pass(player.getItemInHand(hand));
    }

    @Override
    public boolean doesSneakBypassUse(ItemStack stack, LevelReader level, BlockPos position, Player player) {
        return true;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.mmcece.configuration_card").withStyle(ChatFormatting.GRAY));
        var data = stack.get(MachineDataComponents.CONFIGURATION_CARD.get());
        if (data != null) {
            tooltip.add(
                    Component
                            .translatable("tooltip.mmcece.configuration_card.saved", ConfigurationCardService.typeName(data.kind()))
                            .withStyle(ChatFormatting.GRAY));
            switch (data.kind()) {
                case FACTORY -> tooltip.add(
                        Component.translatable("tooltip.mmcece.configuration_card.channels", data.channels().size())
                                .withStyle(ChatFormatting.GRAY));
                case PATTERN_PROVIDER -> data.patternTarget().ifPresent(
                        target -> tooltip.add(
                                Component.translatable(
                                        "tooltip.mmcece.configuration_card.pattern_target",
                                        target.dimension().toString(),
                                        target.position().toShortString()).withStyle(ChatFormatting.GRAY)));
                case PARALLEL -> tooltip.add(
                        Component.translatable("tooltip.mmcece.configuration_card.value", data.number())
                                .withStyle(ChatFormatting.GRAY));
                case ITEM_GROUP, FLUID_GROUP -> tooltip.add(
                        Component.translatable("tooltip.mmcece.configuration_card.group", data.number())
                                .withStyle(ChatFormatting.GRAY));
            }
            if (data.autoIoFaces() >= 0) {
                tooltip.add(faceSummary(data.autoIoFaces()).withStyle(ChatFormatting.GRAY));
            }
            data.compatibilityMachine()
                    .ifPresent(machine -> tooltip.add(Component.literal(machine.toString()).withStyle(ChatFormatting.DARK_GRAY)));
        }
    }

    private static MutableComponent faceSummary(int mask) {
        if (mask == 0) {
            return Component.translatable("tooltip.mmcece.configuration_card.faces_off");
        }
        var enabled = Arrays.stream(Direction.values()).filter(face -> (mask & (1 << face.get3DDataValue())) != 0).toList();
        return Component.translatable(
                "tooltip.mmcece.configuration_card.faces",
                ComponentUtils.formatList(enabled, WrenchInteractions::direction));
    }
}
