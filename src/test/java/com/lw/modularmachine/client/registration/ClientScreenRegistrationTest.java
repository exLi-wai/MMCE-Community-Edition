package com.lw.modularmachine.client.registration;

import com.lw.modularmachine.client.screen.controller.MachineControllerScreen;
import com.lw.modularmachine.registry.MachineMenu;

import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientScreenRegistrationTest {

    @Test
    void everyMenuHasOneTypedBindingWithoutResolvingOptionalHolders() {
        var event = mock(RegisterMenuScreensEvent.class);
        var bindings = ClientScreenRegistration.bindings(event);
        for (var menu : List.of(MachineMenu.CONTROLLER, MachineMenu.FACTORY_CONTROLLER, MachineMenu.PATTERN_PROVIDER, MachineMenu.COMPRESSED_AIR, MachineMenu.PARALLEL_CONTROLLER, MachineMenu.UPGRADE_BUS, MachineMenu.HATCH, MachineMenu.GROUP_INPUT, MachineMenu.RESOURCE, MachineMenu.NETWORK_HATCH, MachineMenu.STARLIGHT, MachineMenu.LIFE_ESSENCE)) {
            assertNotNull(bindings.binding(menu));
        }
        var duplicate = assertThrows(IllegalStateException.class, () -> bindings.bind(MachineMenu.CONTROLLER, MachineControllerScreen::new));
        assertTrue(duplicate.getMessage().contains(MachineMenu.CONTROLLER.name()));
        var empty = new ClientScreenRegistration.Bindings(event);
        var missing = assertThrows(IllegalStateException.class, () -> empty.binding(MachineMenu.GROUP_INPUT));
        assertTrue(missing.getMessage().contains(MachineMenu.GROUP_INPUT.name()));
        verifyNoInteractions(event);
    }
}
