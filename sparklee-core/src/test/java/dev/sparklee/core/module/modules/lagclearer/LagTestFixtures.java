package dev.sparklee.core.module.modules.lagclearer;

import java.lang.reflect.Proxy;
import java.util.List;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;

/** Dynamic-proxy World, Chunk, Item and Entity doubles for lag clearer tests. */
final class LagTestFixtures {

    private LagTestFixtures() {
    }

    static World world(String name, List<Chunk> loadedChunks) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "getLoadedChunks" -> loadedChunks.toArray(new Chunk[0]);
                    case "toString" -> "FakeWorld(" + name + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    static Chunk chunk(World world, int x, int z, Entity... entities) {
        return chunk(world, x, z, false, entities);
    }

    static Chunk failingChunk(World world, int x, int z) {
        return chunk(world, x, z, true);
    }

    private static Chunk chunk(World world, int x, int z, boolean fail, Entity... entities) {
        return (Chunk) Proxy.newProxyInstance(
                Chunk.class.getClassLoader(),
                new Class<?>[] {Chunk.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getX" -> x;
                    case "getZ" -> z;
                    case "getWorld" -> world;
                    case "getEntities" -> {
                        if (fail) {
                            throw new IllegalStateException("chunk boom");
                        }
                        yield entities.clone();
                    }
                    case "toString" -> "FakeChunk(" + x + "," + z + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    static FakeItem item() {
        return new FakeItem();
    }

    static FakeEntity otherEntity() {
        return new FakeEntity();
    }

    static final class FakeItem {
        boolean removed;
        final Entity entity;

        FakeItem() {
            this.entity = (Entity) Proxy.newProxyInstance(
                    Item.class.getClassLoader(),
                    new Class<?>[] {Item.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "remove" -> {
                            removed = true;
                            yield null;
                        }
                        case "isDead" -> removed;
                        case "toString" -> "FakeItem";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    });
        }
    }

    static final class FakeEntity {
        boolean removed;
        final Entity entity;

        FakeEntity() {
            this.entity = (Entity) Proxy.newProxyInstance(
                    Entity.class.getClassLoader(),
                    new Class<?>[] {Entity.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "remove" -> {
                            removed = true;
                            yield null;
                        }
                        case "isDead" -> removed;
                        case "toString" -> "FakeEntity";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    });
        }
    }
}
