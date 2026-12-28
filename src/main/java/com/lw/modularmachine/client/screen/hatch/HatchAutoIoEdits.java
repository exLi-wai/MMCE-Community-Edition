package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.menu.hatch.HatchAutoIoMenu;

import net.minecraft.core.Direction;

import java.util.ArrayDeque;

/**
 * Holds the displayed faces. Only single hatches predict clicks while DataSlot acknowledgements are in flight.
 */
final class HatchAutoIoEdits {

    // Stay below half the sequence range so a stale snapshot cannot look like a
    // forward acknowledgement.
    private static final int MAX_PENDING = HatchAutoIoMenu.ACK_MASK / 2;

    private record Click(int sequence, Direction face, boolean enabled) {}

    private final ArrayDeque<Click> pending = new ArrayDeque<>();
    private int acknowledged = -1;
    private int lastSent;
    private int lastServerMask;
    private int shownMask;
    private boolean editable;

    void displayModule(int mask, boolean mayEdit) {
        shownMask = mask;
        editable = mayEdit;
    }

    void synchronize(int serverMask, int acknowledgement, boolean mayEdit) {
        if (serverMask == lastServerMask && acknowledgement == acknowledged && mayEdit == editable) {
            return;
        }
        if (acknowledged < 0) {
            lastSent = acknowledgement;
        } else if (acknowledgement != acknowledged) {
            int advance = (acknowledgement - acknowledged) & HatchAutoIoMenu.ACK_MASK;
            boolean confirmsClick = pending.stream().anyMatch(click -> click.sequence() == acknowledgement);
            if (confirmsClick) {
                while (pending.removeFirst().sequence() != acknowledgement) {
                    // A single server snapshot may confirm several successive button packets.
                }
            } else if (advance > MAX_PENDING) {
                return;
            }
        }
        if (!mayEdit) {
            // Vanilla can discard spectator packets before they reach the menu. Keep
            // issuing fresh sequences on recovery.
            pending.clear();
        }
        acknowledged = acknowledgement;
        lastServerMask = serverMask;
        editable = mayEdit;
        shownMask = serverMask;
        for (var click : pending) {
            int bit = 1 << click.face().get3DDataValue();
            shownMask = click.enabled() ? shownMask | bit : shownMask & ~bit;
        }
    }

    boolean editable() {
        return editable;
    }

    boolean canSend() {
        return editable && pending.size() < MAX_PENDING;
    }

    boolean enabled(Direction face) {
        return (shownMask & (1 << face.get3DDataValue())) != 0;
    }

    int click(Direction face) {
        if (!canSend()) {
            return -1;
        }
        lastSent = (lastSent + 1) & HatchAutoIoMenu.ACK_MASK;
        if (lastSent == acknowledged) {
            lastSent = (lastSent + 1) & HatchAutoIoMenu.ACK_MASK;
        }
        shownMask ^= 1 << face.get3DDataValue();
        boolean enabled = enabled(face);
        pending.addLast(new Click(lastSent, face, enabled));
        return HatchAutoIoMenu.button(face, enabled, lastSent);
    }
}
