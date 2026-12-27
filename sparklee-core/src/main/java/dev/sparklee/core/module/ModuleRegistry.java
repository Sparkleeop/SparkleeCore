package dev.sparklee.core.module;

import dev.sparklee.core.module.modules.auctionhouse.AuctionHouseModule;
import dev.sparklee.core.module.modules.broadcast.BroadcastModule;
import dev.sparklee.core.module.modules.chatformat.ChatFormatModule;
import dev.sparklee.core.module.modules.economy.EconomyModule;
import dev.sparklee.core.module.modules.homes.HomesModule;
import dev.sparklee.core.module.modules.kits.KitsModule;
import dev.sparklee.core.module.modules.lagclearer.LagClearerModule;
import dev.sparklee.core.module.modules.rtp.RtpModule;
import dev.sparklee.core.module.modules.shop.ShopModule;
import dev.sparklee.core.module.modules.spawn.SpawnModule;
import dev.sparklee.core.module.modules.tpa.TpaModule;
import dev.sparklee.core.module.modules.warps.WarpsModule;
import java.util.List;

/**
 * Single declaration point for built-in modules.
 *
 * <p>Built-in modules ship inside the SparkleeCore jar and are enabled only
 * when their {@code features/<id>.yml} allows it. Add new modules to the
 * list below, in the order they should enable; they disable in reverse.
 */
public final class ModuleRegistry {

    private ModuleRegistry() {
    }

    /** Built-in module definitions in enable order. */
    public static List<ModuleDefinition> builtIns() {
        return List.of(
                new ModuleDefinition(HomesModule.ID, HomesModule::new),
                new ModuleDefinition(WarpsModule.ID, WarpsModule::new),
                new ModuleDefinition(TpaModule.ID, TpaModule::new),
                new ModuleDefinition(BroadcastModule.ID, BroadcastModule::new),
                new ModuleDefinition(LagClearerModule.ID, LagClearerModule::new),
                new ModuleDefinition(SpawnModule.ID, SpawnModule::new),
                new ModuleDefinition(EconomyModule.ID, EconomyModule::new),
                new ModuleDefinition(ChatFormatModule.ID, ChatFormatModule::new),
                new ModuleDefinition(AuctionHouseModule.ID, AuctionHouseModule::new),
                new ModuleDefinition(KitsModule.ID, KitsModule::new),
                new ModuleDefinition(ShopModule.ID, ShopModule::new),
                new ModuleDefinition(RtpModule.ID, RtpModule::new));
    }
}
