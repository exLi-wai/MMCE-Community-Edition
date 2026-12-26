package com.lw.modularmachine.command;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.controller.MachineControllerApi;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.minecraft.text.MachineDiagnosticText;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import com.mojang.brigadier.CommandDispatcher;

import java.util.Objects;

public final class MachineCommands {

    private MachineCommands() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                Commands.literal(ModularMachine.MODID).requires(source -> source.hasPermission(2))
                        .then(
                                Commands.literal("diagnose").then(
                                        Commands.argument("pos", BlockPosArgument.blockPos()).executes(
                                                context -> diagnose(context.getSource(), BlockPosArgument.getLoadedBlockPos(context, "pos")))))
                        .then(
                                Commands.literal("performance").then(
                                        Commands.argument("pos", BlockPosArgument.blockPos()).executes(
                                                context -> performance(
                                                        context.getSource(),
                                                        BlockPosArgument.getLoadedBlockPos(context, "pos")))))
                        .then(BlueprintCommands.tree()).then(FactoryCommands.tree())
                        .then(Commands.literal("held").executes(context -> held(context.getSource())))
                        .then(Commands.literal("reload").executes(context -> reload(context.getSource()))));
    }

    private static int diagnose(CommandSourceStack source, BlockPos position) {
        ServerLevel level = source.getLevel();
        if (!(level.getBlockEntity(position) instanceof MachineControllerBlockEntity controller)) {
            source.sendFailure(Component.translatable("commands.mmcece.diagnose.not_controller", position.toShortString()));
            return 0;
        }
        var snapshot = MachineControllerApi.inspect(level, position);
        if (snapshot.isEmpty()) {
            source.sendFailure(Component.translatable("commands.mmcece.diagnose.unavailable"));
            return 0;
        }
        var value = snapshot.orElseThrow();
        source.sendSuccess(
                () -> Component.translatable(
                        "commands.mmcece.diagnose.header",
                        value.machineId(),
                        value.structureState().name(),
                        value.structureFailure().name()),
                false);
        source.sendSuccess(
                () -> Component.translatable(
                        "commands.mmcece.diagnose.orientation",
                        value.orientation().front().getSerializedName(),
                        value.orientation().roll(),
                        value.definitionEpoch()),
                false);
        source.sendSuccess(
                () -> Component.translatable(
                        "commands.mmcece.diagnose.production",
                        value.productionAllowed(),
                        value.recipeRunStatus().name()),
                false);
        value.structureDiagnostic().ifPresent(
                diagnostic -> source.sendSuccess(
                        () -> Component.translatable(
                                "commands.mmcece.diagnose.structure_detail",
                                diagnostic.partId(),
                                diagnostic.position().toShortString(),
                                MachineDiagnosticText.localized(diagnostic.expected()),
                                MachineDiagnosticText.localized(diagnostic.actual())),
                        false));
        value.recipeInputDiagnostic().ifPresent(diagnostic -> {
            source.sendSuccess(() -> Component.translatable("commands.mmcece.diagnose.recipe", diagnostic.recipeId()), false);
            if (diagnostic.shortages().isEmpty()) {
                source.sendSuccess(() -> Component.translatable("commands.mmcece.diagnose.inputs_ready"), false);
            } else {
                for (var shortage : diagnostic.shortages()) {
                    source.sendSuccess(
                            () -> Component.translatable(
                                    "commands.mmcece.diagnose.input_shortage",
                                    shortage.missing(),
                                    shortage.key(),
                                    shortage.available(),
                                    shortage.required()),
                            false);
                }
            }
        });
        return 1;
    }

    private static int performance(CommandSourceStack source, BlockPos position) {
        if (!(source.getLevel().getBlockEntity(position) instanceof MachineControllerBlockEntity controller)) {
            source.sendFailure(Component.translatable("commands.mmcece.diagnose.not_controller", position.toShortString()));
            return 0;
        }
        var snapshot = MachineControllerApi.inspect(source.getLevel(), position);
        if (snapshot.isEmpty()) {
            source.sendFailure(Component.translatable("commands.mmcece.diagnose.unavailable"));
            return 0;
        }
        var value = snapshot.orElseThrow();
        source.sendSuccess(
                () -> Component.translatable(
                        "commands.mmcece.performance.telemetry",
                        StructureService.pendingWorkCount(controller),
                        value.successfulTransfers(),
                        value.bindingRebuilds(),
                        controller.conservativeChecks()),
                false);
        source.sendSuccess(
                () -> Component.translatable("commands.mmcece.performance.budget", MachineConfig.RECIPE_OUTPUT_WORK.get()),
                false);
        return 1;
    }

    private static int held(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("commands.mmcece.held.player_only"));
            return 0;
        }
        var stack = player.getMainHandItem();
        if (stack.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("commands.mmcece.held.empty"), false);
            return 1;
        }
        source.sendSuccess(
                () -> Component.translatable(
                        "commands.mmcece.held.item",
                        BuiltInRegistries.ITEM.getKey(stack.getItem()),
                        stack.getHoverName(),
                        stack.getCount()),
                false);
        return 1;
    }

    private static int reload(CommandSourceStack source) {
        if (DedicatedControllerCatalog.restartRequired()) {
            source.sendSuccess(() -> Component.translatable("commands.mmcece.controllers.restart_required"), false);
        }
        var server = source.getServer();
        source.sendSuccess(() -> Component.translatable("commands.mmcece.reload.started"), false);
        var request = new MachineReloadRequest(server.getPackRepository().getSelectedIds());
        try {
            server.reloadResources(request).whenCompleteAsync(
                    (ignored, failure) -> reportReload(source, request.result(), failure),
                    server::executeIfPossible);
        } catch (RuntimeException failure) {
            reportReload(source, request.result(), failure);
            return 0;
        }
        return 1;
    }

    private static void reportReload(CommandSourceStack source, MachineReloadRequest.Result result, Throwable failure) {
        if (failure != null) {
            source.sendFailure(
                    Component.translatable(
                            "commands.mmcece.reload.failed",
                            Objects.toString(failure.getMessage(), failure.getClass().getSimpleName())));
            return;
        }
        if (result.definitionRejection().isPresent()) {
            source.sendFailure(
                    Component.translatable("commands.mmcece.reload.definitions_rejected", result.definitionRejection().get()));
            return;
        }
        if (result.counts().isEmpty()) {
            source.sendFailure(Component.translatable("commands.mmcece.reload.unpublished"));
            return;
        }
        var counts = result.counts().get();
        source.sendSuccess(() -> Component.translatable("commands.mmcece.reload.machines", counts.machines()), false);
        source.sendSuccess(() -> Component.translatable("commands.mmcece.reload.recipes", counts.recipes()), false);
        source.sendSuccess(() -> Component.translatable("commands.mmcece.reload.success"), false);
    }
}
