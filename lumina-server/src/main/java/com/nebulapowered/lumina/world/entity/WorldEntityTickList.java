package com.nebulapowered.lumina.world.entity;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.jspecify.annotations.NullMarked;
import java.util.function.Consumer;

@NullMarked
public class WorldEntityTickList extends EntityTickList {

    private final ServerLevel world;

    public WorldEntityTickList(ServerLevel world) {
        this.world = world;
    }

    @Override
    public void add(Entity entity) {
        ca.spottedleaf.moonrise.common.util.TickThread.ensureTickThread(entity, "Asynchronous entity ticklist addition"); // Lumina
        super.add(entity);
    }

    @Override
    public void remove(Entity entity) {
        ca.spottedleaf.moonrise.common.util.TickThread.ensureTickThread(entity, "Asynchronous entity ticklist addition"); // Lumina
        super.remove(entity);
    }

    @Override
    public void forEach(Consumer<Entity> entity) {
        ca.spottedleaf.moonrise.common.util.TickThread.ensureTickThread(this.world, "Asynchronous entity ticklist iteration"); // Lumina
        super.forEach(entity);
    }

}
