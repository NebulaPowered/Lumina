package com.nebulapowered.lumina.threadedregions;

import ca.spottedleaf.concurrentutil.executor.PrioritisedExecutor;
import ca.spottedleaf.concurrentutil.executor.queue.PrioritisedTaskQueue;
import ca.spottedleaf.concurrentutil.util.Priority;
import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.server.level.ServerLevel;
import java.util.concurrent.atomic.AtomicLong;

public final class RegionizedTaskQueue {

    public PrioritisedExecutor.PrioritisedTask createChunkTask(final ServerLevel world, final int chunkX, final int chunkZ,
                                                               final Runnable run) {
        return this.createChunkTask(world, chunkX, chunkZ, run, Priority.NORMAL);
    }

    public PrioritisedExecutor.PrioritisedTask createChunkTask(final ServerLevel world, final int chunkX, final int chunkZ,
                                                               final Runnable run, final Priority priority) {
        return world.taskQueueRegionData.chunkQueue.createTask(run, priority);
    }

    public PrioritisedExecutor.PrioritisedTask createTickTaskQueue(final ServerLevel world, final int chunkX, final int chunkZ,
                                                                   final Runnable run) {
        return this.createTickTaskQueue(world, chunkX, chunkZ, run, Priority.NORMAL);
    }

    public PrioritisedExecutor.PrioritisedTask createTickTaskQueue(final ServerLevel world, final int chunkX, final int chunkZ,
                                                                   final Runnable run, final Priority priority) {
        return world.taskQueueRegionData.tickTaskQueue.createTask(run, priority);
    }

    public PrioritisedExecutor.PrioritisedTask queueChunkTask(final ServerLevel world, final int chunkX, final int chunkZ,
                                                              final Runnable run) {
        return this.queueChunkTask(world, chunkX, chunkZ, run, Priority.NORMAL);
    }

    public PrioritisedExecutor.PrioritisedTask queueChunkTask(final ServerLevel world, final int chunkX, final int chunkZ,
                                                              final Runnable run, final Priority priority) {
        final PrioritisedExecutor.PrioritisedTask ret = this.createChunkTask(world, chunkX, chunkZ, run, priority);

        ret.queue();

        return ret;
    }

    public PrioritisedExecutor.PrioritisedTask queueTickTaskQueue(final ServerLevel world, final int chunkX, final int chunkZ,
                                                                  final Runnable run) {
        return this.queueTickTaskQueue(world, chunkX, chunkZ, run, Priority.NORMAL);
    }

    public PrioritisedExecutor.PrioritisedTask queueTickTaskQueue(final ServerLevel world, final int chunkX, final int chunkZ,
                                                                  final Runnable run, final Priority priority) {
        final PrioritisedExecutor.PrioritisedTask ret = this.createTickTaskQueue(world, chunkX, chunkZ, run, priority);

        ret.queue();

        return ret;
    }

    public PrioritisedExecutor.PrioritisedTask queueOrExecuteTickTask(final ServerLevel world, final int chunkX, final int chunkZ,
                                                                      final Runnable run) {
        return this.queueOrExecuteTickTask(world, chunkX, chunkZ, run, Priority.NORMAL);
    }

    public PrioritisedExecutor.PrioritisedTask queueOrExecuteTickTask(final ServerLevel world, final int chunkX, final int chunkZ,
                                                                      final Runnable run, final Priority priority) {
        if (TickThread.isTickThreadFor(world, chunkX, chunkZ)) {
            run.run();
            return null;
        }

        return this.queueTickTaskQueue(world, chunkX, chunkZ, run, priority);
    }

    public static final class WorldRegionTaskData {
        private final ServerLevel world;
        // queuing a task must wake the world's tick handle, or the task would only run on the next tick
        private final PrioritisedTaskQueue tickTaskQueue;
        private final PrioritisedTaskQueue chunkQueue;

        public WorldRegionTaskData(final ServerLevel world) {
            this.world = world;
            this.tickTaskQueue = new PrioritisedTaskQueue(new AtomicLong(), 0L, (final PrioritisedExecutor.PrioritisedTask task) -> {
                WorldRegionTaskData.this.setHasTasks();
            });
            this.chunkQueue = new PrioritisedTaskQueue(new AtomicLong(), 0L, (final PrioritisedExecutor.PrioritisedTask task) -> {
                WorldRegionTaskData.this.setHasTasks();
            });
        }

        private void setHasTasks() {
            this.world.lumina$tickData.setHasTasks();
        }

        public boolean executeTickTask() {
            return this.tickTaskQueue.executeTask();
        }

        public boolean executeChunkTask() {
            return this.chunkQueue.executeTask();
        }

        public void drainTasks() {
            final PrioritisedTaskQueue tickTaskQueue = this.tickTaskQueue;
            final PrioritisedTaskQueue chunkTaskQueue = this.chunkQueue;

            // run only tasks queued before this function was invoked
            // note: order of retrieval is important to avoid race conditions
            long allowedTickTasks = getScheduledTasks(tickTaskQueue);
            long allowedChunkTasks = getScheduledTasks(chunkTaskQueue);

            boolean executeTickTasks = allowedTickTasks > 0;
            boolean executeChunkTasks = allowedChunkTasks > 0;

            do {
                executeTickTasks = executeTickTasks && allowedTickTasks-- > 0 && tickTaskQueue.executeTask();
                executeChunkTasks = executeChunkTasks && allowedChunkTasks-- > 0 && chunkTaskQueue.executeTask();
            } while (executeTickTasks | executeChunkTasks);

            if (allowedChunkTasks > 0) {
                // if we executed chunk tasks, we should try to process ticket updates for full status changes
                this.world.moonrise$getChunkTaskScheduler().chunkHolderManager.processTicketUpdates();
            }
        }

        private static long getScheduledTasks(final PrioritisedTaskQueue queue) {
            final long executed = queue.getTotalTasksExecuted();
            final long scheduled = queue.getTotalTasksScheduled();

            return scheduled - executed;
        }

        public boolean hasTasks() {
            return !this.tickTaskQueue.hasNoScheduledTasks() || !this.chunkQueue.hasNoScheduledTasks();
        }
    }

}
