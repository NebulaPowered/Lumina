package com.nebulapowered.lumina.threadedregions;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@NullMarked
public class WorldShutdownThread extends TickThread {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorldShutdownThread.class);

    @Nullable ServerLevel shuttingDown = null;

    public WorldShutdownThread(final String name) {
        super(name);
        this.setUncaughtExceptionHandler((thread, thr) -> {
            LOGGER.error("Error shutting down server", thr);
        });
    }

    protected static @Nullable ServerLevel getWorld() {
        if (Thread.currentThread() instanceof WorldShutdownThread shutdownThread) {
            return shutdownThread.shuttingDown;
        }
        return null;
    }

}
