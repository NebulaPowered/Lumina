package com.nebulapowered.lumina.configuration;

import com.mojang.logging.LogUtils;
import io.papermc.paper.configuration.Configuration;
import io.papermc.paper.configuration.ConfigurationLoaders;
import io.papermc.paper.configuration.ConfigurationPart;
import io.papermc.paper.configuration.constraint.Constraint;
import io.papermc.paper.configuration.constraint.Constraints;
import io.papermc.paper.configuration.mapping.InnerClassFieldDiscoverer;
import io.papermc.paper.configuration.mapping.LoadMethodProcessor;
import io.papermc.paper.configuration.mapping.SideEffect;
import io.papermc.paper.configuration.serializer.EnumValueSerializer;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import org.geysermc.configurate.yaml.YamlConfigurationLoader;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.ConfigurationOptions;
import org.spongepowered.configurate.objectmapping.ObjectMapper;

import static io.leangen.geantyref.GenericTypeReflector.erase;

@NullMarked
public final class LuminaConfigurations {

    private static final Logger LOGGER = LogUtils.getClassLogger();
    static final String GLOBAL_CONFIG_FILE_NAME = "lumina-global.yml";

    private static final String GLOBAL_HEADER = """
        This is the global configuration file for Lumina.
        Make sure you know what each option does before configuring.

        Website: https://nebulapowered.com""";

    private final Path globalFolder;

    private LuminaConfigurations(final Path globalFolder) {
        this.globalFolder = globalFolder;
    }

    public static LuminaConfigurations setup(final Path configDir) {
        try {
            if (!Files.isDirectory(configDir)) {
                Files.createDirectories(configDir);
            }
            return new LuminaConfigurations(configDir);
        } catch (final IOException ex) {
            throw new RuntimeException("Could not setup LuminaConfigurations", ex);
        }
    }

    private static boolean isConfigType(final Type type) {
        return ConfigurationPart.class.isAssignableFrom(erase(type));
    }

    private static ObjectMapper.Factory createGlobalObjectMapperFactory(final MinecraftServer server) {
        return ObjectMapper.factoryBuilder()
            .addPostProcessor(new LoadMethodProcessor<>(SideEffect.class, MinecraftServer.class, server))
            .addConstraint(Constraint.class, new Constraint.Factory())
            .addConstraint(Constraints.Min.class, new Constraints.Min.Factory())
            .addConstraint(Constraints.Max.class, new Constraints.Max.Factory())
            .addDiscoverer(InnerClassFieldDiscoverer.globalConfig(List.of()))
            .build();
    }

    private static ConfigurationOptions defaultGlobalOptions(final ConfigurationOptions options, final MinecraftServer server) {
        final ObjectMapper.Factory factory = createGlobalObjectMapperFactory(server);
        return options
            .header(GLOBAL_HEADER)
            .serializers(builder -> builder
                .register(new EnumValueSerializer())
                .register(LuminaConfigurations::isConfigType, factory.asTypeSerializer())
                .registerAnnotatedObjects(factory));
    }

    public LuminaGlobalConfiguration initializeGlobalConfiguration(final MinecraftServer server) throws ConfigurateException {
        final Path configFile = this.globalFolder.resolve(GLOBAL_CONFIG_FILE_NAME);
        final YamlConfigurationLoader loader = ConfigurationLoaders.naturallySorted()
            .defaultOptions(options -> defaultGlobalOptions(options, server))
            .path(configFile)
            .build();
        final ConfigurationNode node;
        if (Files.notExists(configFile)) {
            node = CommentedConfigurationNode.root(loader.defaultOptions());
            node.node(Configuration.VERSION_FIELD).raw(LuminaGlobalConfiguration.CURRENT_VERSION);
        } else {
            node = loader.load();
            this.verifyGlobalConfigVersion(node);
        }
        final LuminaGlobalConfiguration instance = node.require(LuminaGlobalConfiguration.class);
        node.set(LuminaGlobalConfiguration.class, instance); // write out missing defaults
        this.trySaveFileNode(loader, node, configFile.toString());
        LuminaGlobalConfiguration.set(instance);
        return instance;
    }

    private void verifyGlobalConfigVersion(final ConfigurationNode globalNode) {
        final ConfigurationNode version = globalNode.node(Configuration.VERSION_FIELD);
        if (version.virtual()) {
            LOGGER.warn("The global config file didn't have a version set, assuming latest");
            version.raw(LuminaGlobalConfiguration.CURRENT_VERSION);
        } else if (version.getInt() > LuminaGlobalConfiguration.CURRENT_VERSION) {
            LOGGER.error("Loading a newer configuration than is supported ({} > {})! You may have to backup & delete your global config file to start the server.", version.getInt(), LuminaGlobalConfiguration.CURRENT_VERSION);
        }
    }

    private void trySaveFileNode(final YamlConfigurationLoader loader, final ConfigurationNode node, final String filename) throws ConfigurateException {
        // The header is read as the comment of the first node, don't write it out a second time
        if (node.node(Configuration.VERSION_FIELD) instanceof final CommentedConfigurationNode version) {
            version.comment(null);
        }
        try {
            loader.save(node);
        } catch (final ConfigurateException ex) {
            if (ex.getCause() instanceof AccessDeniedException) {
                LOGGER.warn("Could not save {}: Lumina could not persist the full set of configuration settings in the configuration file. Any setting missing from the configuration file will be set with its default value in memory.", filename, ex);
            } else {
                throw ex;
            }
        }
    }
}
