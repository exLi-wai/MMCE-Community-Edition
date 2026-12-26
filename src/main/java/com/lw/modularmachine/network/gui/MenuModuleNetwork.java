package com.lw.modularmachine.network.gui;

import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.gui.MenuModulePayloads.Indexed;
import com.lw.modularmachine.network.gui.MenuModulePayloads.MenuOpenData;
import com.lw.modularmachine.network.gui.MenuModulePayloads.Message;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionResult;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleResyncRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Both endpoints use the currently open menu. No global map of players, worlds or screens. */
public final class MenuModuleNetwork {

    public interface Host {

        MenuModuleSession serverModules(ServerPlayer viewer);

        MenuModuleView moduleView();
    }

    private MenuModuleNetwork() {}

    public static boolean supported(ServerPlayer player) {
        return MachineNetwork.hasTransport(player);
    }

    public static void receive(Message message, IPayloadContext context) {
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
                MachineNetwork.reply(context, MenuModulePayloads.RESYNC, request);
            }
        } else if (message instanceof ModuleActionResult result) {
            view.accept(result);
        }
    }

    public static void handle(Indexed request, IPayloadContext context) {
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
            MachineNetwork.reply(context, MenuModulePayloads.RESULT, result);
        } else if (!(request instanceof ModuleResyncRequest resync) || !session.resync(resync, tick)) {
            return;
        }
        session.broadcast(tick, packet -> MachineNetwork.reply(context, MenuModulePayloads.STATE, packet));
    }

    public static void send(MenuModuleView view, int index, int actionId, byte[] bytes) {
        var request = view.request(index, actionId, bytes);
        if (request != null) {
            MachineNetwork.sendToServer(MenuModulePayloads.ACTION, request);
        }
    }
}
