package com.lw.modularmachine.menu.module;

import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.network.gui.MenuModulePayloads;

import net.minecraft.server.level.ServerPlayer;

import java.util.function.Function;

/** One server menu probes once. All broadcasts and requests use its single session until removal. */
public final class MenuModuleSync {

    private sealed interface State {}

    private enum Inactive implements State {
        PENDING,
        UNSUPPORTED,
        CLOSED
    }

    private record Open(MenuModuleSession session) implements State {}

    private State state = Inactive.PENDING;

    public MenuModuleSession session() {
        return state instanceof Open open ? open.session() : null;
    }

    public void broadcast(ServerPlayer player, long tick, Function<ServerPlayer, MenuModuleSession> create) {
        if (state == Inactive.PENDING) {
            if (!MenuModuleNetwork.supported(player)) {
                state = Inactive.UNSUPPORTED;
                return;
            }
            var session = create.apply(player);
            state = new Open(session);
            MachineNetwork.sendToPlayer(player, MenuModulePayloads.OPEN, session.open());
        }
        if (state instanceof Open open) {
            open.session().broadcast(tick, update -> MachineNetwork.sendToPlayer(player, MenuModulePayloads.STATE, update));
        }
    }

    public void close() {
        state = Inactive.CLOSED;
    }
}
