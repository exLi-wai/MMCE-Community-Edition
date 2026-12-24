package com.lw.modularmachine.integration.kubejs;

import com.lw.modularmachine.integration.kubejs.client.KubeJSControllerClientRegistration;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class KubeJSRegistrationIdsTest {

    @Test
    void acceptsOnlyCanonicalBoundedKubeJsIds() {
        assertEquals(ResourceLocation.parse("kubejs:recipes/metal"), KubeJSRegistrationIds.parse("kubejs:recipes/metal"));
        assertNull(KubeJSRegistrationIds.parse(null));
        assertNull(KubeJSRegistrationIds.parse("other:recipes/metal"));
        assertNull(KubeJSRegistrationIds.parse("kubejs:"));
        assertNull(KubeJSRegistrationIds.parse("kubejs:UpperCase"));
        assertNull(KubeJSRegistrationIds.parse("kubejs:" + "a".repeat(253)));
    }

    @Test
    void claimsIdentifiersOnce() {
        var identifiers = new HashSet<ResourceLocation>();
        var first = ResourceLocation.parse("kubejs:first");
        var second = ResourceLocation.parse("kubejs:second");

        assertTrue(KubeJSRegistrationIds.claim(identifiers, first));
        assertFalse(KubeJSRegistrationIds.claim(identifiers, first));
        assertTrue(KubeJSRegistrationIds.claim(identifiers, second));
        for (int index = 0; index < 1025; index++) {
            assertTrue(KubeJSRegistrationIds.claim(identifiers, ResourceLocation.parse("kubejs:handler_" + index)));
        }
    }

    @Test
    void sharedModelKeepsEveryMachineAssignment() {
        var registration = new KubeJSControllerClientRegistration();
        registration.registerGeoMachineModel("shared", "test:geometry", "test:texture", "test:animation");
        for (int i = 0; i < 257; i++) {
            registration.setMachineGeoModel("test:machine_" + i, "shared");
        }
        var snapshot = registration.snapshot();
        assertEquals(1, snapshot.models().size());
        assertEquals(257, snapshot.assignments().size());
        assertEquals("shared", snapshot.assignments().get(ResourceLocation.parse("test:machine_256")));
    }
}
