package com.lw.modularmachine.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("mmcece_i4_factory_fluid_rows_diag")
@PrefixGameTestTemplate(false)
public final class FactoryFluidRowsIsolatedGameTest {

    private FactoryFluidRowsIsolatedGameTest() {}

    @GameTest(template = "empty16", timeoutTicks = 280)
    public static void ordinary_fluid_rows_route_independently(GameTestHelper helper) {
        FluidRowRoutingGameTests.ordinary_fluid_rows_route_independently(helper);
    }

    @GameTest(template = "empty16", timeoutTicks = 280)
    public static void factory_fluid_rows_route_independently(GameTestHelper helper) {
        FluidRowRoutingGameTests.factory_fluid_rows_route_independently(helper);
    }
}
