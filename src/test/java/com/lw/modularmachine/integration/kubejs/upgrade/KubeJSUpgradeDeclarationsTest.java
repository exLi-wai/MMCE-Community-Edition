package com.lw.modularmachine.integration.kubejs.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeRecipeChecks;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.controller.ControllerOwnership;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.upgrade.UpgradeEvents;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import com.lw.modularmachine.machine.upgrade.UpgradeScriptHandlers;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KubeJSUpgradeDeclarationsTest {
  @Test
  void nullCallbackIdInvalidatesAllDeclarations() {
    var registration = KubeJSUpgradeDeclarations.registration();
    registration.recipeCheck("kubejs:test", (context, upgrade) -> UpgradeRecipeChecks.Decision.ALLOW);
    registration.recipeCheck(null, (context, upgrade) -> UpgradeRecipeChecks.Decision.REJECT);

    assertFalse(registration.valid());
    assertEquals(UpgradeScriptHandlers.Snapshot.EMPTY, registration.snapshot());
  }

  @Test
  void duplicateCallbackInOneKindInvalidatesAllDeclarations() {
    var registration = KubeJSUpgradeDeclarations.registration();
    registration.recipeCheck("kubejs:test", (context, upgrade) -> UpgradeRecipeChecks.Decision.ALLOW);
    registration.recipeCheck("kubejs:test", (context, upgrade) -> UpgradeRecipeChecks.Decision.REJECT);

    assertFalse(registration.valid());
    assertEquals(UpgradeScriptHandlers.Snapshot.EMPTY, registration.snapshot());
  }

  @Test
  void differentKindsCanShareOneCallbackId() {
    var registration = KubeJSUpgradeDeclarations.registration();
    var id = ResourceLocation.parse("kubejs:shared");
    registration.recipeCheck(id.toString(), (context, upgrade) -> UpgradeRecipeChecks.Decision.ALLOW);
    registration.lifecycle(id.toString(), (context, upgrade) -> {
    });

    assertTrue(registration.valid());
    var snapshot = registration.snapshot();
    assertTrue(snapshot.checks().containsKey(id));
    assertTrue(snapshot.events().containsKey(id));
  }

  @Test
  void fixedUpgradeBuilderIsCapturedInTheScriptSnapshot() {
    var registration = KubeJSUpgradeDeclarations.registration();
    registration.fixedUpgrade("minecraft:amethyst_shard", "kubejs:test_parallel").parallelAdd(2)
        .component("minecraft:custom_name", "Test upgrade").componentNumber("minecraft:damage", 4)
        .componentBoolean("minecraft:unbreakable", true);

    assertTrue(registration.valid());
    var snapshot = registration.snapshot();
    assertEquals(1, snapshot.definitions().size());
    assertEquals("kubejs:test_parallel", snapshot.definitions().getFirst().effect().id().toString());
    assertThrows(IllegalStateException.class, registration::snapshot);
  }

  @Test
  void fixedUpgradeRejectsNonKubeJsIdentifiers() {
    var registration = KubeJSUpgradeDeclarations.registration();
    registration.fixedUpgrade("minecraft:amethyst_shard", "example:test_parallel");

    assertFalse(registration.valid());
    assertTrue(registration.snapshot().definitions().isEmpty());
  }

  @Test
  void keyedModifierAndInlineNotificationsPublishWithDefinitionAndCloseBuilder() {
    var registration = KubeJSUpgradeDeclarations.registration();
    var modifier = new RecipeModifier(
        RecipeModifier.Target.DURATION,
        RecipeModifier.Io.INPUT,
        RecipeModifier.Operation.ADD,
        3,
        false);
    var calls = new AtomicInteger();
    var builder = registration.fixedUpgrade("minecraft:paper", "kubejs:observed").addModifier(false, "once", modifier)
        .addMachinePreTickHandler((context, upgrade) -> calls.incrementAndGet())
        .addMachinePostTickHandler((context, upgrade) -> calls.addAndGet(10))
        .addStructureFormedHandler((context, upgrade) -> {
        }).addStructureUpdateHandler((context, upgrade) -> {
        }).addSmartInterfaceUpdateHandler((context, upgrade) -> {
        });
    var snapshot = registration.snapshot();
    assertTrue(registration.valid());
    var definition = snapshot.definitions().getFirst();
    assertEquals(List.of(modifier), definition.effect().multipliedBy(16).snapshot(0).recipeModifiers());
    assertTrue(snapshot.notifications().containsKey(definition.notificationHandler()));
    var machineEvent = new MachineEvents.Context(
        MachineEvents.Type.MACHINE_PRE_TICK,
        ResourceLocation.parse("test:dimension"),
        BlockPos.ZERO,
        ResourceLocation.parse("test:machine"),
        false,
        2,
        Optional.empty(),
        new MachineEvents.Structure(VerificationState.CONFIRMED, VerificationFailure.NONE, true, 1, Map.of()),
        Optional.empty(),
        new ControllerOwnership(true, Optional.empty(), Optional.empty(), false));
    snapshot.notifications().get(definition.notificationHandler()).onEvent(
        new UpgradeNotifications.Context(
            UpgradeNotifications.Type.MACHINE_PRE_TICK,
            Optional.of(machineEvent),
            Optional.empty()),
        new UpgradeEvents.Upgrade(
            definition.effect().id(),
            definition.item(),
            BlockPos.ZERO,
            0,
            1,
            definition.effect(),
            new CompoundTag()));
    assertEquals(1, calls.get());
    assertThrows(IllegalStateException.class, () -> builder.addMachinePreTickHandler((context, upgrade) -> {
    }));
    assertThrows(IllegalStateException.class, () -> builder.addModifier(false, "later", modifier));
  }

  @Test
  void duplicateNotificationRegistrationInvalidatesWholeBatch() {
    var registration = KubeJSUpgradeDeclarations.registration();
    UpgradeNotifications.Listener callback = (context, upgrade) -> {
    };
    registration.notification("kubejs:notifications", callback);
    registration.notification("kubejs:notifications", callback);
    assertFalse(registration.valid());
    assertEquals(UpgradeScriptHandlers.Snapshot.EMPTY, registration.snapshot());
  }
}
