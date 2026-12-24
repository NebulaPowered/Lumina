package com.nebulapowered.lumina.threadedregions;

public final class ThreadedRegionizer {

    public static interface ThreadedWorldData<R extends ThreadedWorldData<R, S>, S extends ThreadedRegionSectionData> {
    }

    public static interface ThreadedRegionSectionData {}

}
