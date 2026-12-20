package com.lw.modularmachine.machine.structure;

import java.util.Map;
import com.google.gson.JsonParser;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentRecipeExecution;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.registry.MachineRegistries;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("mmcece_functional_replacement")
@PrefixGameTestTemplate(false)
public final class FunctionalReplacementGameTests {
  @GameTest(template = "empty16")
  public static void explicitTypesAreUniqueAcrossDynamicAndFixedPositions(GameTestHelper helper) {
    var id = ResourceLocation.parse("mmcece:test_interface_positions");
    var json = JsonParser
        .parseString(
            """
                {"interfaces":[{"id":"dial"}],
                 "parts":[{"part_id":"slot","offset":[1,0,0],"block":"minecraft:stone"}],
                 "structure_modifiers":[
                   {"id":"one","parts":[{"part_id":"slot","block":"mmcece:smart_interface","interface":"dial"}],"modifiers":[]},
                   {"id":"two","parts":[{"part_id":"slot","block":"mmcece:smart_interface","interface":"dial"}],"modifiers":[]}],
                 "dynamic_patterns":[{"id":"line","maximum":1,"start_offset":[2,0,0],"step":[1,0,0],
                   "parts":[{"part_id":"slot","offset":[0,0,0],"block":"mmcece:smart_interface","interface":"dial"}]}]}
                """)
        .getAsJsonObject();
    try {
      MachineDefinitionParser.parse(id, json);
      helper.fail("A local dynamic ID concealed a duplicate explicit type during loading");
    } catch (IllegalArgumentException expected) {
      helper.assertTrue(expected.getMessage().contains("dial"), "Unexpected validation failure: " + expected);
    }
    var line = json.getAsJsonArray("dynamic_patterns").get(0).getAsJsonObject();
    line.getAsJsonArray("parts").get(0).getAsJsonObject().addProperty("interface", "*");
    var valid = MachineDefinitionParser.parse(id, json).resolveDynamic(Map.of("line", 1));
    helper.assertTrue(
        valid.parts().size() == 2 && valid.structureModifiers().size() == 2,
        "An automatic dynamic interface or same-position replacement was lost");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 300)
  public static void componentsFollowCompleteGroups(GameTestHelper helper) {
    var level = helper.getLevel();
    var origin = helper.absolutePos(new BlockPos(7, 4, 7));
    level.setBlockAndUpdate(origin, MachineRegistries.CONTROLLER.get().defaultBlockState());
    var controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
    controller.bindMachine(ResourceLocation.parse("mmcece:test_functional_replacement"));
    var orientation = controller.structureOrientation(level);
    var pos = origin.offset(orientation.toWorldOffset(new BlockPos(1, 0, 0)));
    var key = origin.offset(orientation.toWorldOffset(new BlockPos(2, 0, 0)));
    var shell = Blocks.STONE.defaultBlockState();
    var bus = MachineRegistries.PORTS.get("item_input_bus_normal").get();
    var environment = MachineRegistries.ENVIRONMENT_HATCH.get();
    level.setBlockAndUpdate(pos, shell);
    level.setBlockAndUpdate(key, Blocks.GOLD_BLOCK.defaultBlockState());
    helper.startSequence().thenWaitUntil(() -> {
      var base = ticket(helper, controller);
      helper.assertTrue(
          base.ports().isEmpty() && base.componentPositions(environment).isEmpty(),
          "Candidates granted resources");
      var dimension = new EnvironmentRequirement.Dimension(List.of(level.dimension().location()));
      try (var plan = EnvironmentRecipeExecution.plan(base, new EnvironmentRecipeData(List.of(dimension)))) {
        // Collect the declaration and its requirement, then open the position cursor.
        helper.assertTrue(plan.advance(3).status() == Status.PENDING, "Premature environment verdict");
        helper.assertTrue(plan.advance(1).status() == Status.PENDING, "Inactive hatch bypassed its work unit");
        helper.assertTrue(
            plan.advance(1).status() == Status.REJECTED && plan.missingHatch(),
            "An inactive replacement supplied an environment condition");
      }
    }).thenExecute(() -> level.setBlockAndUpdate(pos, bus.defaultBlockState())).thenWaitUntil(() -> {
      var active = ticket(helper, controller);
      helper.assertTrue(
          active.ports().size() == 1
              && active.ports().getFirst().selector().equals("feed")
              && active.ports().getFirst().logicalPartId().equals("slot"),
          "Missing or duplicated resource role");
      helper.assertTrue(active.componentPositions(bus).equals(List.of(pos)), "Duplicated physical bus");
    }).thenExecute(() -> {
      var stale = ticket(helper, controller);
      level.setBlockAndUpdate(key, shell);
      helper.assertFalse(stale.dependenciesCurrent(), "Old ticket survived a group dependency change");
    }).thenIdle(5).thenExecute(() -> {
      helper.assertFalse(controller.canCommitProduction(), "Incomplete group retained its port");
      level.setBlockAndUpdate(pos, shell);
    }).thenWaitUntil(() -> {
      helper.assertTrue(ticket(helper, controller).ports().isEmpty(), "Old port survived restoration");
    }).thenExecute(() -> level.setBlockAndUpdate(pos, environment.defaultBlockState())).thenWaitUntil(() -> {
      var active = ticket(helper, controller);
      helper.assertTrue(
          active.componentPositions(environment).equals(List.of(pos)),
          "Missing or duplicated environment hatch");
    }).thenExecute(() -> level.setBlockAndUpdate(pos, MachineRegistries.SMART_INTERFACE.get().defaultBlockState()))
        .thenWaitUntil(() -> {
          var active = ticket(helper, controller);
          helper.assertTrue(active.componentPositions(environment).isEmpty(), "Stale environment hatch");
          helper.assertTrue(controller.registration().interfaceType(0).equals("dial"), "Missing smart binding");
        }).thenExecute(() -> level.setBlockAndUpdate(pos, shell)).thenWaitUntil(() -> {
          ticket(helper, controller);
          helper.assertTrue(
              controller.registration().interfaceParts().length == 0
                  && controller.registration().interfaceType(0).isEmpty(),
              "Stale smart binding");
        }).thenSucceed();
  }

  @GameTest(template = "empty16", timeoutTicks = 300)
  public static void hardwareAndGatewaysArePhysicalMembers(GameTestHelper helper) {
    var level = helper.getLevel();
    var origin = helper.absolutePos(new BlockPos(7, 4, 7));
    level.setBlockAndUpdate(origin, MachineRegistries.CONTROLLER.get().defaultBlockState());
    var controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
    controller.bindMachine(ResourceLocation.parse("mmcece:test_functional_replacement"));
    var orientation = controller.structureOrientation(level);
    var pos = origin.offset(orientation.toWorldOffset(new BlockPos(1, 0, 0)));
    var key = origin.offset(orientation.toWorldOffset(new BlockPos(2, 0, 0)));
    level.setBlockAndUpdate(key, Blocks.STONE.defaultBlockState());
    level.setBlockAndUpdate(pos, MachineRegistries.UPGRADE_BUSES.get("upgrade_bus_normal").get().defaultBlockState());
    var sequence = helper.startSequence().thenWaitUntil(() -> {
      ticket(helper, controller);
      helper.assertTrue(
          controller.upgradeBusPositions().equals(List.of(pos)) && controller.upgradeCallbackBuses().size() == 1,
          "Upgrade bus was missing or counted twice");
    }).thenExecute(
        () -> level.setBlockAndUpdate(
            pos,
            MachineRegistries.PARALLEL_CONTROLLERS.get("parallel_controller_normal").get().defaultBlockState()))
        .thenWaitUntil(() -> {
          var active = ticket(helper, controller);
          helper.assertTrue(
              controller.upgradeBusPositions().isEmpty() && controller.upgradeCallbackBuses().isEmpty(),
              "Upgrade binding remained after replacement");
          var parallel = (ParallelControllerBlockEntity) level.getBlockEntity(pos);
          helper.assertTrue(active.parallelLimit() == parallel.parallelism(), "Incorrect parallel capacity");
        });
    sequence.thenExecute(
        () -> level
            .setBlockAndUpdate(pos, MachineRegistries.PORTS.get("item_output_bus_normal").get().defaultBlockState()))
        .thenWaitUntil(() -> {
          var active = ticket(helper, controller);
          helper.assertTrue(
              active.ports().size() == 1
                  && active.ports().getFirst().kind() == PortKind.ITEM_OUTPUT
                  && active.ports().getFirst().selector().equals("side")
                  && active.componentSelectorBindings().isEmpty(),
              "Exact output role was not resolved");
        });
    if (MachineRegistries.HEAT_INPUT != null) {
      var heat = MachineRegistries.HEAT_INPUT.get();
      sequence.thenExecute(() -> level.setBlockAndUpdate(pos, heat.defaultBlockState())).thenWaitUntil(() -> {
        var active = ticket(helper, controller);
        helper.assertTrue(
            active.ports().isEmpty()
                && active.componentPositions(heat).equals(List.of(pos))
                && active.componentSelectorBindings().equals(Map.of("slot", "side"))
                && active.componentSelector(pos).equals("side"),
            "Heat hatch inherited the native output role");
      });
    }
    if (MachineRegistries.ME_PATTERN_PROVIDER != null) {
      for (var gateway : List
          .of(MachineRegistries.ME_PATTERN_PROVIDER.get(), MachineRegistries.ME_PATTERN_MIRROR.get())) {
        sequence.thenExecute(() -> level.setBlockAndUpdate(pos, gateway.defaultBlockState())).thenWaitUntil(() -> {
          var active = RecipeExecutionTicket.captureForSearch(controller);
          helper.assertTrue(
              active.isPresent() && active.get().hasPatternGateways() && active.get().parallelLimit() == 1,
              "Gateway not discovered or capacity survived replacement");
        });
      }
    }
    sequence.thenExecute(() -> level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState())).thenWaitUntil(() -> {
      var active = RecipeExecutionTicket.captureForSearch(controller);
      helper.assertTrue(
          active.isPresent()
              && !active.get().hasPatternGateways()
              && active.get().componentSelectorBindings().isEmpty()
              && active.get().parallelLimit() == 1,
          "Stale hardware or pattern gateway");
    }).thenSucceed();
  }

  private static RecipeExecutionTicket ticket(GameTestHelper helper, MachineControllerBlockEntity controller) {
    var result = RecipeExecutionTicket.capture(controller);
    helper.assertTrue(result.isPresent(), "Waiting for confirmed structure and component roles");
    return result.orElseThrow();
  }
}
