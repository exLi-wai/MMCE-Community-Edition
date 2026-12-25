package com.lw.modularmachine.network.gui;

import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.network.gui.MenuModulePayloads.Indexed;
import com.lw.modularmachine.network.gui.MenuModulePayloads.MenuOpenData;
import com.lw.modularmachine.network.gui.MenuModulePayloads.Message;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionResult;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleResyncRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Both endpoints use the currently open menu. No global map of players, worlds or screens. */
public final class MenuModuleNetwork {

    public interface Host {

        MenuModuleSession serverModules(ServerPlayer viewer);

        MenuModuleView moduleView();
    }

    private MenuModuleNetwork() {}

    public static boolean supported(ServerPlayer player) {
        return player.connection != null && player.connection.hasChannel(MenuModulePayloads.OPEN) && player.connection.hasChannel(MenuModulePayloads.STATE) && player.connection.hasChannel(MenuModulePayloads.ACTION) && player.connection.hasChannel(MenuModulePayloads.RESULT) && player.connection.hasChannel(MenuModulePayloads.RESYNC);
    }

    static void receive(Message message, IPayloadContext context) {
        context.enqueueWork(() -> {
            var menu = context.player().containerMenu;
            if (menu.containerId != message.containerId() || !(menu instanceof Host host) || host.moduleView() == null) {
                return;
            }
            var view = host.moduleView();
            if (message instanceof MenuOpenData open) {
                view.accept(open);
            } else if (message instanceof ModuleStateUpdate update) {
                var request = view.accept(update);
                if (request != null) {
                    context.reply(request);
                }
            } else if (message instanceof ModuleActionResult result) {
                view.accept(result);
            }
        });
    }

    static void handle(Indexed request, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !(player.containerMenu instanceof Host host) || player.containerMenu.containerId != request.containerId()) {
                return;
            }
            var menu = player.containerMenu;
            var session = host.serverModules(player);
            if (session == null || !session.open().matches(request) || !menu.stillValid(player)) {
                return;
            }
            long tick = player.level().getGameTime();
            if (request instanceof ModuleActionRequest action) {
                var result = session.apply(action, tick);
                if (result == null || player.containerMenu != menu || !menu.stillValid(player)) {
                    return;
                }
                context.reply(result);
            } else if (!(request instanceof ModuleResyncRequest resync) || !session.resync(resync, tick)) {
                return;
            }
            session.broadcast(tick, context::reply);
        });
    }

    public static void send(MenuModuleView view, int index, int actionId, byte[] bytes) {
        var request = view.request(index, actionId, bytes);
        if (request != null) {
            PacketDistributor.sendToServer(request);
        }
    }
}
