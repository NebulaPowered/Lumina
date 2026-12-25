package com.nebulapowered.lumina.threadedregions;

import ca.spottedleaf.common.util.TimeUtil;
import ca.spottedleaf.concurrentutil.numa.OSNuma;
import com.mojang.logging.LogUtils;
import com.nebulapowered.lumina.configuration.LuminaGlobalConfiguration;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class TickWorlds {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static boolean initialised;
    private static boolean started;
    private static TickRegionScheduler scheduler;

    public static TickRegionScheduler getScheduler() {
        return scheduler;
    }

    private static int getTickThreads(final LuminaGlobalConfiguration.Async config) {
        int tickThreads;
        if (config.threads <= 0) {
            tickThreads = OSNuma.getNativeInstance().getTotalCores() / 2;
            if (tickThreads <= 4) {
                tickThreads = 1;
            } else {
                tickThreads =  tickThreads / 4;
            }
        } else {
            tickThreads = config.threads;
        }

        return tickThreads;
    }

    public static void init(final LuminaGlobalConfiguration.Async config) {
        final int tickThreads = getTickThreads(config);
        if (initialised) {
            if (started) {
                scheduler.setThreads(tickThreads);
            }
            return;
        }
        initialised = true;
        scheduler = new TickRegionScheduler(config.scheduler, tickThreads);
        LOGGER.info("Initialised {} Lumina scheduler with initial {} target thread(s)", config.scheduler, tickThreads);
    }

    public static void start() {
        if (started) {
            throw new IllegalStateException("Already started");
        }
        started = true;
        scheduler.setThreads(getTickThreads(LuminaGlobalConfiguration.get().async));
        scheduler.start();
    }

    public static final class RegionStats {

        private final AtomicInteger entityCount = new AtomicInteger();
        private final AtomicInteger playerCount = new AtomicInteger();
        private final AtomicInteger chunkCount = new AtomicInteger();

        public int getEntityCount() {
            return this.entityCount.get();
        }

        public int getPlayerCount() {
            return this.playerCount.get();
        }

        public int getChunkCount() {
            return this.chunkCount.get();
        }

        void updateFrom(final RegionizedWorldData data) {
            this.entityCount.setRelease(data == null ? 0 : data.getEntityCount());
            this.playerCount.setRelease(data == null ? 0 : data.getPlayerCount());
            this.chunkCount.setRelease(data == null ? 0 : data.getChunkCount());
        }

        static void updateCurrentRegion() {
            final RegionizedWorldData worldData = TickRegionScheduler.getCurrentRegionizedWorldData();
            worldData.regionData.getRegionStats().updateFrom(worldData);
        }
    }

    public static final class TickWorldData {

        public final ServerLevel world;

        // tick data
        private final ConcreteWorldTickHandle tickHandle;

        // async-safe read-only region data
        private final RegionStats regionStats;

        private final AtomicBoolean hasPackets = new AtomicBoolean(false);

        public TickWorldData(final ServerLevel world) {
            this.world = world;
            this.tickHandle = new ConcreteWorldTickHandle(this, TimeUtil.DEADLINE_NOT_SET);
            this.regionStats = new RegionStats();
        }

        public void setHasTasks() {
            TickWorlds.getScheduler().setHasTasks(this.tickHandle);
        }

        public void setHasPackets() {
            if (!this.hasPackets.get() && !this.hasPackets.compareAndExchange(false, true)) {
                this.setHasTasks();
            }
        }

        public boolean drainOnePacket() {
            // FIXME: Lumina - Folia drains the per-player packet processors of the region's players here
            //  (TickRegions.TickRegionData#drainOnePacket), those are not ported yet
            return false;
        }

        public RegionStats getRegionStats() {
            return this.regionStats;
        }

        public RegionizedTaskQueue.WorldRegionTaskData getTaskQueueData() {
            return this.world.taskQueueRegionData;
        }

        public TickRegionScheduler.WorldScheduleHandle getRegionSchedulingHandle() {
            return this.tickHandle;
        }

        public long getCurrentTick() {
            return this.tickHandle.getCurrentTick();
        }
    }

    public static final class ConcreteWorldTickHandle extends TickRegionScheduler.WorldScheduleHandle {

        private final TickWorldData region;
        // Folia's region handle takes the regioniser's READY -> TICKING state as its ticking lock, which
        //  is also what stops a region from merging or splitting mid-tick. Worlds have no regioniser, so this is
        //  the same lock Folia's global tick handle uses (RegionizedServer.GlobalTickTickHandle)
        private final AtomicBoolean ticking = new AtomicBoolean();

        private ConcreteWorldTickHandle(final TickWorldData region, final long start) {
            super(region, start);
            this.region = region;
        }

        void checkInitialSchedule() {
            if (this.getScheduledStart() == TimeUtil.DEADLINE_NOT_SET) {
                this.updateScheduledStart(System.nanoTime() + TickRegionScheduler.TIME_BETWEEN_TICKS);
            }
        }

        @Override
        protected boolean tryMarkTicking() {
            return !this.ticking.getAndSet(true);
        }

        @Override
        protected boolean markNotTicking() {
            return this.ticking.getAndSet(false);
        }

        @Override
        protected void tickRegion(final long tickCount, final long startTime, final long scheduledEnd) {
            MinecraftServer.getServer().tickServer(startTime, scheduledEnd, TimeUnit.MILLISECONDS.toMillis(10L), this.region);
        }

        @Override
        protected void runRegionTasks(final BooleanSupplier canContinue) {
            final RegionizedTaskQueue.WorldRegionTaskData queue = this.region.getTaskQueueData();

            boolean processedChunkTask = false;

            boolean executeChunkTask;
            boolean executeTickTask;
            boolean executePacketTask;
            do {
                executeTickTask = queue.executeTickTask();
                executeChunkTask = queue.executeChunkTask();
                executePacketTask = this.region.drainOnePacket();

                processedChunkTask |= executeChunkTask;
            } while ((executeChunkTask | executeTickTask | executePacketTask) && canContinue.getAsBoolean());

            if (processedChunkTask) {
                // if we processed any chunk tasks, try to process ticket level updates for full status changes
                this.region.world.moonrise$getChunkTaskScheduler().chunkHolderManager.processTicketUpdates();
            }
        }

        @Override
        protected boolean hasIntermediateTasks() {
            return this.region.getTaskQueueData().hasTasks() || this.region.hasPackets.get();
        }
    }

    /**
     * Schedules the world's tick handle. Called once, when the world is added to the server.
     */
    static void scheduleWorld(final ServerLevel world) {
        final TickWorldData data = world.lumina$tickData;

        data.tickHandle.checkInitialSchedule();
        scheduler.scheduleRegion(data.tickHandle);
    }

}
