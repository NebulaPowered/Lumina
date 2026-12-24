package com.nebulapowered.lumina.threadedregions;

import ca.spottedleaf.moonrise.common.list.ReferenceList;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import io.papermc.paper.threadedregions.EntityScheduler;
import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@NullMarked
public class RegionizedWorldData {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegionizedWorldData.class);

    public final EntityScheduler.EntitySchedulerTickList entitySchedulerTickList = new EntityScheduler.EntitySchedulerTickList();
    private final ServerLevel world;

    // connections
    public final List<Connection> connections = new ArrayList<>();

    private static final LevelChunk[] EMPTY_CHUNK_ARRAY = new LevelChunk[0];
    private final ReferenceList<LevelChunk> entityTickingChunks = new ReferenceList<>(EMPTY_CHUNK_ARRAY);
    private final ReferenceList<LevelChunk> tickingChunks = new ReferenceList<>(EMPTY_CHUNK_ARRAY);
    private final ReferenceList<LevelChunk> chunks = new ReferenceList<>(EMPTY_CHUNK_ARRAY);

    // Paper start - Optimize Hoppers
    public boolean skipPullModeEventFire = false;
    public boolean skipPushModeEventFire = false;
    public boolean skipHopperEvents = false;
    // Paper end - Optimize Hoppers

    public long lastMidTickExecute;
    public long lastMidTickExecuteFailure;

    public RegionizedWorldData(final ServerLevel world) {
        this.world = world;
    }

    public List<ServerPlayer> getLocalPlayers() {
        return this.world.players();
    }

    // connections
    public void tickConnections() {
        final List<Connection> connections = new ArrayList<>(this.connections);
        Collections.shuffle(connections);
        for (final Connection conn : connections) {
            if (!conn.isConnected()) {
                conn.handleDisconnection();
                // global tick thread will not remove connections not owned by it, so we need to
                RegionizedServer.getInstance().removeConnection(conn);
                this.connections.remove(conn);
                cleanUpConnection(conn);
                continue;
            }
            if (!this.connections.contains(conn)) {
                // removed by connection tick?
                continue;
            }

            try {
                conn.tick();
            } catch (final Exception exception) {
                if (conn.isMemoryConnection()) {
                    throw new ReportedException(CrashReport.forThrowable(exception, "Ticking memory connection"));
                }

                LOGGER.warn("Failed to handle packet for {}", conn.getLoggableAddress(MinecraftServer.getServer().logIPs()), exception);
                MutableComponent ichatmutablecomponent = Component.literal("Internal server error");

                conn.send(new ClientboundDisconnectPacket(ichatmutablecomponent), PacketSendListener.thenRun(() -> {
                    conn.disconnect(ichatmutablecomponent);
                }));
                conn.setReadOnly();
                continue;
            }
        }
    }

    private static void cleanUpConnection(final Connection conn) {
        throw new UnsupportedOperationException("Not implemented"); // FIXME: Lumina
        // // note: ALL connections HERE have a player
        // final ServerPlayer player = conn.getPlayer();
        // // now that the connection is removed, we can allow this region to die
        // player.level().moonrise$getChunkTaskScheduler().chunkHolderManager.removeTicketAtLevel( // FIXME: Likely not required since there's no regions
        //     ServerGamePacketListenerImpl.DISCONNECT_TICKET, player.connection.disconnectPos,
        //     ChunkHolderManager.MAX_TICKET_LEVEL,
        //     player.connection.disconnectTicketId
        // );
    }

    public int getEntityCount() {
        return this.world.getEntityCount();
    }

    public int getPlayerCount() {
        return this.world.players().size();
    }

    public int getChunkCount() {
        return this.world.moonrise$getLoadedChunks().size();
    }

    public void updateTickData() {
        this.skipHopperEvents = this.world.paperConfig().hopper.disableMoveEvent || org.bukkit.event.inventory.InventoryMoveItemEvent.getHandlerList().getRegisteredListeners().length == 0; // Paper - Perf: Optimize Hoppers
    }

}
