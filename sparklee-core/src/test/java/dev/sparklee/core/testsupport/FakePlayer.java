package dev.sparklee.core.testsupport;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Dynamic-proxy {@link Player} for command tests without a server: records
 * rendered messages and teleport targets, answers permissions and location
 * from the test, and never touches Bukkit globals.
 */
public final class FakePlayer {

    private final UUID id = UUID.randomUUID();
    private final String name;
    private final List<String> permissions = new ArrayList<>();
    private final List<Component> messages = Collections.synchronizedList(new ArrayList<>());
    private final List<Location> teleports = Collections.synchronizedList(new ArrayList<>());
    private final Player proxy;
    private Location location;
    private CompletableFuture<Boolean> teleportResult = CompletableFuture.completedFuture(true);

    public FakePlayer(String name) {
        this.name = name;
        this.proxy = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "sendMessage" -> {
                        capture(messages, args);
                        yield null;
                    }
                    case "getUniqueId" -> id;
                    case "getName" -> this.name;
                    case "getLocation" -> location == null ? null : location.clone();
                    case "getWorld" -> location == null ? null : location.getWorld();
                    case "teleportAsync" -> {
                        if (args != null && args.length > 0 && args[0] instanceof Location target) {
                            teleports.add(target);
                        }
                        yield teleportResult;
                    }
                    case "hasPermission", "isPermissionSet" -> hasPermission((String) args[0]);
                    case "isOnline" -> true;
                    case "isOp" -> permissions.contains("*");
                    case "toString" -> "FakePlayer(" + this.name + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    public UUID id() {
        return id;
    }

    public Player player() {
        return proxy;
    }

    public FakePlayer grant(String... permissions) {
        for (String permission : permissions) {
            this.permissions.add(permission);
        }
        return this;
    }

    public boolean hasPermission(String permission) {
        return permissions.contains("*") || permissions.contains(permission);
    }

    public FakePlayer at(Location location) {
        this.location = location.clone();
        return this;
    }

    public FakePlayer teleportResult(CompletableFuture<Boolean> teleportResult) {
        this.teleportResult = teleportResult;
        return this;
    }

    public List<Location> teleports() {
        return teleports;
    }

    /** Plain text of everything sent to this player, clearing the recorded messages. */
    public List<String> takeMessages() {
        synchronized (messages) {
            List<String> out = new ArrayList<>();
            for (Component component : messages) {
                out.add(PlainTextComponentSerializer.plainText().serialize(component));
            }
            messages.clear();
            return out;
        }
    }

    private static void capture(List<Component> target, Object[] args) {
        if (args == null) {
            return;
        }
        for (Object arg : args) {
            if (arg instanceof Component component) {
                target.add(component);
                return;
            }
        }
    }

    /** Dynamic-proxy {@link CommandSender} that is not a player and records messages. */
    public static final class Sender {
        private final List<Component> messages = Collections.synchronizedList(new ArrayList<>());
        private final List<String> permissions = new ArrayList<>();
        private final String name;
        private final CommandSender proxy;

        public Sender(String name) {
            this.name = name;
            this.proxy = (CommandSender) Proxy.newProxyInstance(
                    CommandSender.class.getClassLoader(),
                    new Class<?>[] {CommandSender.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "sendMessage" -> {
                            capture(messages, args);
                            yield null;
                        }
                        case "getName" -> this.name;
                        case "hasPermission", "isPermissionSet" -> permissions.contains("*")
                                || permissions.contains((String) args[0]);
                        case "toString" -> "FakeSender(" + this.name + ")";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    });
        }

        public Sender grant(String... permissions) {
            for (String permission : permissions) {
                this.permissions.add(permission);
            }
            return this;
        }

        public CommandSender sender() {
            return proxy;
        }

        public List<String> takeMessages() {
            synchronized (messages) {
                List<String> out = new ArrayList<>();
                for (Component component : messages) {
                    out.add(PlainTextComponentSerializer.plainText().serialize(component));
                }
                messages.clear();
                return out;
            }
        }
    }
}
