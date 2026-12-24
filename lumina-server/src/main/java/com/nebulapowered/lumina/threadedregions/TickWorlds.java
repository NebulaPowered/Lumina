package com.nebulapowered.lumina.threadedregions;

import ca.spottedleaf.common.util.TimeUtil;
import ca.spottedleaf.concurrentutil.executor.queue.PrioritisedTaskQueue;
import ca.spottedleaf.concurrentutil.numa.OSNuma;
import com.mojang.logging.LogUtils;
import io.papermc.paper.configuration.GlobalConfiguration;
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

    private static int getTickThreads(final LuminaGlobalConfiguration config) {
        int tickThreads;
        if (config.async.threads <= 0) {
            tickThreads = OSNuma.getNativeInstance().getTotalCores() / 2;
            if (tickThreads <= 4) {
                tickThreads = 1;
            } else {
                tickThreads =  tickThreads / 4;
            }
        } else {
            tickThreads = config.async.threads;
        }

        return tickThreads;
    }

    public static void init(final LuminaGlobalConfiguration config) {
        final int tickThreads = getTickThreads(config);
        if (initialised) {
            if (started) {
                scheduler.setThreads(tickThreads);
            }
            return;
        }
        initialised = true;
        scheduler = new TickRegionScheduler(config.async.scheduler, tickThreads);
        LOGGER.info("Initialised {} Folia scheduler with initial {} target thread(s)", config.async.scheduler, tickThreads);
    }

    public static void start() {
        if (started) {
            throw new IllegalStateException("Already started");
        }
        started = true;
        scheduler.setThreads(getTickThreads(LuminaGlobalConfiguration.get()));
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

    }

    public static final class TickWorldData {

        public final ServerLevel world;
        private ConcreteWorldTickHandle tickHandle;

        private final PrioritisedTaskQueue taskQueueData;
        private final RegionStats regionStats;
        private final AtomicBoolean hasPackets = new AtomicBoolean(false);

        public TickWorldData(final ServerLevel world) {
            this.world = world;
            this.tickHandle = new ConcreteWorldTickHandle(world, TimeUtil.DEADLINE_NOT_SET);
            this.taskQueueData = new PrioritisedTaskQueue(); // FIXME: Probably will have to delete it
            this.regionStats = new RegionStats();
        }

        public void setHasTasks() {
            // TODO: Implement
        }

        public void setHasPackets() {
            if (!this.hasPackets.get() && !this.hasPackets.compareAndExchange(false, true)) {
                this.setHasTasks();
            }
        }

    }

    public static final class ConcreteWorldTickHandle extends TickRegionScheduler.WorldScheduleHandle {

        private static final long MILLISECONDS_10 = TimeUnit.MILLISECONDS.toMillis(10L);

        public final ServerLevel world;

        public ConcreteWorldTickHandle(final ServerLevel world, final long start) {
            super(world, start);
            this.world = world;
        }

        @Override
        protected boolean tryMarkTicking() {
            return false;
        }

        @Override
        protected boolean markNotTicking() {
            return false;
        }

        @Override
        protected void tickRegion(final long tickCount, final long startTime, final long scheduledEnd) {
            MinecraftServer.getServer().tickServer(startTime, scheduledEnd, MILLISECONDS_10, this.world);
        }

        @Override
        protected void runRegionTasks(final BooleanSupplier canContinue) {
        }

        @Override
        protected boolean hasIntermediateTasks() {
            return false;
        }
    }

}
