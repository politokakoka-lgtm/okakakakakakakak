package com.statecraft;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;

/** Statecraft: нации, города и политика на командах. Точка входа мода. */
public class StatecraftMod implements ModInitializer {
    public static final String MOD_ID = "statecraft";

    @Override
    public void onInitialize() {
        Hub.init();

        ServerLifecycleEvents.SERVER_STARTED.register(Hub::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> Hub.markDirty());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> Hub.stop());
        ServerTickEvents.END_SERVER_TICK.register(Hub::tick);

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> Cmds.registerAll(dispatcher));

        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> Hub.canBreak(player, level, pos));
        UseBlockCallback.EVENT.register(Hub::onUseBlock);
        UseItemCallback.EVENT.register(Hub::onUseItem);
        UseEntityCallback.EVENT.register(Hub::onUseEntity);
        AttackEntityCallback.EVENT.register(Hub::onAttackEntity);
        ServerEntityEvents.ENTITY_LOAD.register(Hub::onEntityLoad);

        Hub.LOG.info("Statecraft запущен.");
    }
}
