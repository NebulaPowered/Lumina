package com.nebulapowered.lumina.threadedregions;

import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class FoliaWatchdogThread extends Thread {

    private static final Logger LOGGER = LoggerFactory.getLogger(FoliaWatchdogThread.class);

    public static final class RunningTick {

        public final long start;
        public final TickRegionScheduler.WorldScheduleHandle handle;
        public final Thread thread;

        private long lastPrint;

        public RunningTick(final long start, final TickRegionScheduler.WorldScheduleHandle handle, final Thread thread) {
            this.start = start;
            this.handle = handle;
            this.thread = thread;
            this.lastPrint = start;
        }
    }

    private final LinkedHashSet<RunningTick> ticks = new LinkedHashSet<>();

    public FoliaWatchdogThread() {
        super("Folia Watchdog Thread");
        this.setDaemon(true);
        this.setUncaughtExceptionHandler((final Thread thread, final Throwable throwable) -> {
            LOGGER.error("Uncaught exception in thread '{}'", thread.getName(), throwable);
        });
    }

    @Override
    public void run() {
        for (;;) {
            try {
                Thread.sleep(1000L);
            } catch (final InterruptedException ignore) {}

            if (MinecraftServer.getServer() == null || MinecraftServer.getServer().hasStopped()) {
                continue;
            }

            final List<RunningTick> ticks;
            synchronized (this.ticks) {
                if (this.ticks.isEmpty()) {
                    continue;
                }
                ticks = new ArrayList<>(this.ticks);
            }

            final long now = System.nanoTime();

            for (final RunningTick tick : ticks) {
                final long elapsed = now - tick.lastPrint;
                if (elapsed <= TimeUnit.SECONDS.toNanos(5L)) {
                    continue;
                }
                tick.lastPrint = now;

                final double totalElapsedS = (double)(now - tick.start) / 1.0E9;

                if (tick.handle instanceof TickWorlds.ConcreteWorldTickHandle world) {
                    LOGGER.error("Tick region located in world '{} has not responded in {}s:", world.world.getWorld().getName(), totalElapsedS);
                } else {
                    // assume global
                    LOGGER.error("Global region has not responded in {}s:", totalElapsedS);
                }

                FoliaWatchdogThread.dumpThread(
                    ManagementFactory.getThreadMXBean().getThreadInfo(tick.thread.threadId(), Integer.MAX_VALUE)
                );
            }
        }
    }

    public void addTick(final RunningTick tick) {
        synchronized (this.ticks) {
            this.ticks.add(tick);
        }
    }

    public void removeTick(final RunningTick tick) {
        synchronized (this.ticks) {
            this.ticks.remove(tick);
        }
    }

    private static void dumpThread(ThreadInfo thread) {
        LOGGER.error("------------------------------");
        LOGGER.error("Current Thread: {}", thread.getThreadName());
        LOGGER.error("\tPID: {} | Suspended: {} | Native: {} | State: {}", thread.getThreadId(), thread.isSuspended(), thread.isInNative(), thread.getThreadState());
        if (thread.getLockedMonitors().length != 0) {
            LOGGER.error("\tThread is waiting on monitor(s):");
            for (MonitorInfo monitor : thread.getLockedMonitors()) {
                LOGGER.error("\t\tLocked on:{}", monitor.getLockedStackFrame());
            }
        }
        LOGGER.error("\tStack:");
        for (StackTraceElement stack : thread.getStackTrace()) {
            LOGGER.error("\t\t{}", stack);
        }
    }

}
