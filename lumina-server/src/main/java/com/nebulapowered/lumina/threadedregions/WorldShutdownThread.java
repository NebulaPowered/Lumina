package com.nebulapowered.lumina.threadedregions;

import ca.spottedleaf.moonrise.common.util.TickThread;
import ca.spottedleaf.moonrise.common.util.WorldUtil;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import java.util.List;
import java.util.concurrent.TimeUnit;

@NullMarked
public final class WorldShutdownThread extends TickThread {

    private static final Logger LOGGER = LogUtils.getClassLogger();

    @Nullable ServerLevel shuttingDown;

    public WorldShutdownThread(final String name) {
        super(name);
        this.setUncaughtExceptionHandler((thread, thr) -> {
            LOGGER.error("Error shutting down server", thr);
        });
    }

    static @Nullable ServerLevel getWorld() {
        final Thread currentThread = Thread.currentThread();
        if (currentThread instanceof WorldShutdownThread shutdownThread) {
            return shutdownThread.shuttingDown;
        }
        return null;
    }

    static @Nullable RegionizedWorldData getWorldData() {
        final Thread currentThread = Thread.currentThread();
        if (currentThread instanceof WorldShutdownThread shutdownThread) {
            // no fast path for shutting down
            if (shutdownThread.shuttingDown != null) {
                return shutdownThread.shuttingDown.lumina$regionizedWorldData;
            }
        }
        return null;
    }

    // The region shutdown thread bypasses all tick thread checks, which will allow us to execute global saves
    // it will not however let us perform arbitrary sync loads, arbitrary world state lookups simply because
    // the data required to do that is regionised, and we can only access it when we OWN the region, and we do not.
    // Thus, the only operation that the shutdown thread will perform

    private void saveLevelData(final ServerLevel world) {
        try {
            world.saveLevelData(true);
        } catch (final Throwable thr) {
            LOGGER.error("Failed to save level data for " + world.getWorld().getName(), thr);
        }
    }

    private void finishTeleportations(final ServerLevel world) {
        try {
            this.shuttingDown = world;
            final List<ServerLevel.PendingTeleport> pendingTeleports = world.removeAllRegionTeleports();
            if (pendingTeleports.isEmpty()) {
                return;
            }
            LOGGER.info("Completing " + pendingTeleports.size() + " pending teleports in world '" + world.getWorld().getName() + "'");
            for (final ServerLevel.PendingTeleport pendingTeleport : pendingTeleports) {
                LOGGER.info("Completing teleportation to target position " + pendingTeleport.to());

                // first, add entities to entity chunk so that they will be saved
                for (final Entity.EntityTreeNode node : pendingTeleport.rootVehicle().getFullTree()) {
                    // assume that world and position are set to destination here
                    node.root.setLevel(world); // in case the pending teleport is from a portal before it finds the exact destination
                    world.moonrise$getEntityLookup().addEntityForShutdownTeleportComplete(node.root);
                }

                // then, rebuild the passenger tree so that when saving only the root vehicle will be written - and if
                // there are any player passengers, that the later player saving will save the tree
                pendingTeleport.rootVehicle().restore();

                // now we are finished
                LOGGER.info("Completed teleportation to target position " + pendingTeleport.to());
            }
        } catch (final Throwable thr) {
            LOGGER.error("Failed to complete pending teleports", thr);
        } finally {
            this.shuttingDown = null;
        }
    }

    private void saveWorldChunks(final ServerLevel world) {
        try {
            this.shuttingDown = world;
            LOGGER.info("Saving chunks in world '" + world.getWorld().getName() + "'");
            // Lumina - the world is the only "region" of its chunk holder manager, so this save is always the last one
            world.moonrise$getChunkTaskScheduler().chunkHolderManager.close(true, true, false, true, false);
        } catch (final Throwable thr) {
            LOGGER.error("Failed to save chunks for world '" + world.getWorld().getName() + "'", thr);
        } finally {
            this.shuttingDown = null;
        }
    }

    private void haltChunkSystem(final ServerLevel world) {
        try {
            world.moonrise$getChunkTaskScheduler().chunkHolderManager.close(false, true, true, false, false);
        } catch (final Throwable thr) {
            LOGGER.error("Failed to halt chunk system for world '" + world.getWorld().getName() + "'", thr);
        }
    }

    private void closePlayerInventories(final ServerLevel world) {
        try {
            this.shuttingDown = world;

            final RegionizedWorldData worldData = world.lumina$regionizedWorldData;

            for (final ServerPlayer player : worldData.getLocalPlayers()) {
                try {
                    // close inventory
                    if (player.containerMenu != player.inventoryMenu) {
                        player.closeContainer(InventoryCloseEvent.Reason.DISCONNECT);
                    }

                    // drop carried item
                    if (!player.containerMenu.getCarried().isEmpty()) {
                        ItemStack carried = player.containerMenu.getCarried();
                        player.containerMenu.setCarried(ItemStack.EMPTY);
                        player.drop(carried, false, net.minecraft.util.Prediction.SERVER_ONLY);
                    }
                } catch (final Throwable thr) {
                    LOGGER.error("Failed to close player inventory for player: " + player, thr);
                }
            }
        } catch (final Throwable thr) {
            LOGGER.error("Failed to close player inventories for world '" + world.getWorld().getName() + "'", thr);
        } finally {
            this.shuttingDown = null;
        }
    }

    @Override
    public final void run() {
        // await scheduler termination
        LOGGER.info("Awaiting scheduler termination for 60s...");
        if (TickWorlds.getScheduler().halt(true, TimeUnit.SECONDS.toNanos(60L))) {
            LOGGER.info("Scheduler halted");
        } else {
            LOGGER.warn("Scheduler did not terminate within 60s, proceeding with shutdown anyways");
            TickWorlds.getScheduler().dumpAliveThreadTraces("Did not shut down in time");
        }

        MinecraftServer.getServer().stopServer(); // stop part 1: most logic, kicking players, plugins, etc
        // halt all chunk systems first so that any in-progress chunk generation stops
        LOGGER.info("Halting chunk systems...");
        for (final ServerLevel world : MinecraftServer.getServer().getAllLevels()) {
            try {
                world.moonrise$getChunkTaskScheduler().halt(false, 0L);
            } catch (final Throwable throwable) {
                LOGGER.error("Failed to soft halt chunk system for world '" + world.getWorld().getName() + "'", throwable);
            }
        }
        for (final ServerLevel world : MinecraftServer.getServer().getAllLevels()) {
            this.haltChunkSystem(world);
        }
        LOGGER.info("Halted chunk systems");

        LOGGER.info("Finishing pending teleports...");
        for (final ServerLevel world : MinecraftServer.getServer().getAllLevels()) {
            this.finishTeleportations(world);
        }
        LOGGER.info("Finished pending teleports");

        LOGGER.info("Saving all worlds");
        for (final ServerLevel world : MinecraftServer.getServer().getAllLevels()) {
            LOGGER.info("Saving world data for world '" + WorldUtil.getWorldName(world) + "'");

            LOGGER.info("Closing player inventories...");
            this.closePlayerInventories(world);
            LOGGER.info("Closed player inventories");

            LOGGER.info("Saving chunks...");
            this.saveWorldChunks(world);
            LOGGER.info("Saved chunks");

            LOGGER.info("Saving level data...");
            this.saveLevelData(world);
            LOGGER.info("Saved level data");

            LOGGER.info("Saved world data for world '" + WorldUtil.getWorldName(world) + "'");
        }
        LOGGER.info("Saved all worlds");

        LOGGER.info("Saving global world data...");
        MinecraftServer.getServer().saveGlobalData(true);
        LOGGER.info("Saved global world data.");
        // Note: only save after world data and pending teleportations
        LOGGER.info("Saving all player data...");
        MinecraftServer.getServer().getPlayerList().saveAll();
        LOGGER.info("Saved all player data");

        MinecraftServer.getServer().stopPart2(); // stop part 2: close other resources (io thread, etc)
        // done, part 2 should call exit()
    }
}
