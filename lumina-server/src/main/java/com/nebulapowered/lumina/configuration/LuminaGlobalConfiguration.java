package com.nebulapowered.lumina.configuration;

import com.nebulapowered.lumina.threadedregions.TickRegionScheduler;
import com.nebulapowered.lumina.threadedregions.TickWorlds;
import io.papermc.paper.configuration.Configuration;
import io.papermc.paper.configuration.ConfigurationPart;
import io.papermc.paper.configuration.constraint.Constraints;
import io.papermc.paper.configuration.mapping.SideEffect;
import org.spongepowered.configurate.objectmapping.meta.Setting;

@SuppressWarnings({"CanBeFinal", "FieldCanBeLocal", "FieldMayBeFinal", "NotNullFieldNotInitialized", "InnerClassMayBeStatic"})
public class LuminaGlobalConfiguration extends ConfigurationPart {
    static final int CURRENT_VERSION = 1;
    private static LuminaGlobalConfiguration instance;

    public static LuminaGlobalConfiguration get() {
        return instance;
    }

    static void set(final LuminaGlobalConfiguration instance) {
        LuminaGlobalConfiguration.instance = instance;
    }

    @Setting(Configuration.VERSION_FIELD)
    public int version = CURRENT_VERSION;

    public Async async;

    public class Async extends ConfigurationPart {
        @Constraints.Min(2)
        public int threads = 2;
        public TickRegionScheduler.SchedulerType scheduler = TickRegionScheduler.SchedulerType.EDF;

        @SideEffect
        private void apply() {
            TickWorlds.init(this);
        }
    }
}
