package dev.sparklee.core.testsupport;

import java.lang.reflect.Proxy;
import java.util.List;
import org.bukkit.World;

/** Dynamic-proxy {@link World} carrying only its name, enough for command tests. */
public final class FakeWorld {

    private FakeWorld() {
    }

    public static World named(String name) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "toString" -> "FakeWorld(" + name + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "getPlayers" -> List.of();
                    case "getEntities" -> List.of();
                    default -> null;
                });
    }
}
