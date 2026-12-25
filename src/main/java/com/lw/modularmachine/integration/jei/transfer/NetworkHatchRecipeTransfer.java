package com.lw.modularmachine.integration.jei.transfer;

import com.lw.modularmachine.integration.jei.MachineJeiPlugin;
import com.lw.modularmachine.integration.jei.recipe.MachineRecipeJeiPage;
import com.lw.modularmachine.machine.network.NetworkHatchRecipePlan;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;

import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.transfer.IRecipeTransferContext;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import mezz.jei.api.recipe.transfer.RecipeTransferResult;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

public record NetworkHatchRecipeTransfer(
                                         RecipeType<MachineRecipeJeiPage> type,
                                         IRecipeTransferHandlerHelper helper,
                                         Pending pending)
        implements IRecipeTransferHandler<NetworkHatchMenu, MachineRecipeJeiPage> {

    private static final IRecipeTransferError CONFIGURE = new IRecipeTransferError() {

        @Override
        public Type getType() {
            return Type.COSMETIC;
        }

        @Override
        public int getButtonHighlightColor() {
            return 0;
        }

        @Override
        public void getTooltip(ITooltipBuilder tooltip) {
            tooltip.add(Component.translatable(NetworkHatchRecipePlan.Error.NONE.tooltipKey()));
        }
    };

    @Override
    public Class<NetworkHatchMenu> getContainerClass() {
        return NetworkHatchMenu.class;
    }

    @Override
    public Optional<MenuType<NetworkHatchMenu>> getMenuType() {
        return Optional.of(MachineRegistries.NETWORK_HATCH_MENU.get());
    }

    @Override
    public RecipeType<MachineRecipeJeiPage> getRecipeType() {
        return type;
    }

    @Override
    public @Nullable IRecipeTransferError transferRecipe(IRecipeTransferContext<MachineRecipeJeiPage, NetworkHatchMenu> context, boolean doTransfer) {
        var menu = context.getContainer();
        var error = transfer(menu, context.getRecipe(), context.getPlayer(), doTransfer, context.getTransferId());
        if (doTransfer) {
            if (error == null) {
                pending.track(menu.status().session(), context.getTransferId(), context::completeRecipeTransfer);
            } else {
                context.completeRecipeTransfer(RecipeTransferResult.REJECTED);
            }
        }
        return error;
    }

    @Override
    @SuppressWarnings("removal")
    public @Nullable IRecipeTransferError transferRecipe(NetworkHatchMenu menu, MachineRecipeJeiPage page, IRecipeSlotsView slots, Player player, boolean maxTransfer, boolean doTransfer) {
        return transfer(menu, page, player, doTransfer, 0);
    }

    private @Nullable IRecipeTransferError transfer(NetworkHatchMenu menu, MachineRecipeJeiPage page, Player player, boolean doTransfer, int transferId) {
        if (!MachineJeiPlugin.isRuntimeAvailable() || player.containerMenu != menu || !menu.hatch().resources().kind().isInput()) {
            return helper.createInternalError();
        }
        var recipe = page.recipes().getFirst();
        var plan = menu.previewRecipe(recipe.value());
        var error = plan.error();
        if (error != NetworkHatchRecipePlan.Error.NONE) {
            return helper.createUserErrorWithTooltip(Component.translatable(error.tooltipKey()));
        }
        if (!doTransfer) {
            return CONFIGURE;
        }
        if (!menu.requestRecipe(recipe.id(), transferId, plan.targets())) {
            return helper
                    .createUserErrorWithTooltip(Component.translatable(NetworkHatchRecipePlan.Error.UNAVAILABLE.tooltipKey()));
        }
        return null;
    }

    public static final class Pending {

        private record Request(UUID session, int id) {}

        private final Map<Request, Consumer<RecipeTransferResult>> callbacks = new HashMap<>();

        void track(UUID session, int id, Consumer<RecipeTransferResult> callback) {
            callbacks.put(new Request(session, id), callback);
        }

        public void receive(NetworkHatchPayloads.RecipeResult result) {
            var callback = callbacks.remove(new Request(result.session(), result.transferId()));
            if (callback != null) {
                callback.accept(result.applied() ? RecipeTransferResult.SUCCESS : RecipeTransferResult.REJECTED);
            }
        }

        public void rejectAll() {
            var pending = List.copyOf(callbacks.values());
            callbacks.clear();
            for (var callback : pending) {
                callback.accept(RecipeTransferResult.REJECTED);
            }
        }
    }
}
