package dev.sparklee.core.testsupport;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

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
    private final List<Component> actionBars = Collections.synchronizedList(new ArrayList<>());
    private final List<Location> teleports = Collections.synchronizedList(new ArrayList<>());
    private final List<String> performedCommands = Collections.synchronizedList(new ArrayList<>());
    private final List<String> sounds = Collections.synchronizedList(new ArrayList<>());
    private final List<Title> titles = Collections.synchronizedList(new ArrayList<>());
    private final ItemStack[] storage = new ItemStack[36];
    private final ItemStack[] equipment = new ItemStack[5];
    private boolean playedBefore;
    private final List<Inventory> openedInventories = Collections.synchronizedList(new ArrayList<>());
    private final PlayerInventory inventoryProxy;
    private final Player proxy;
    private Location location;
    private int closedInventoryCount;
    private ItemStack mainHand;
    private ItemStack cursor;
    private GameMode gameMode = GameMode.SURVIVAL;
    private CompletableFuture<Boolean> teleportResult = CompletableFuture.completedFuture(true);

    public FakePlayer(String name) {
        this.name = name;
        this.inventoryProxy = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[] {PlayerInventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getItemOnCursor" -> cursor;
                    case "setItemOnCursor" -> {
                        cursor = args == null || args.length == 0 ? null : (ItemStack) args[0];
                        yield null;
                    }
                    case "getItemInMainHand" -> mainHand;
                    case "setItemInMainHand" -> {
                        mainHand = args == null || args.length == 0 ? null : (ItemStack) args[0];
                        yield null;
                    }
                    case "getStorageContents", "getContents" -> storage.clone();
                    case "getSize" -> storage.length;
                    case "getArmorContents" -> new ItemStack[] {
                            equipment[0], equipment[1], equipment[2], equipment[3]};
                    case "setArmorContents" -> {
                        if (args != null && args[0] instanceof ItemStack[] armor) {
                            for (int i = 0; i < 4; i++) {
                                equipment[i] = i < armor.length ? armor[i] : null;
                            }
                        }
                        yield null;
                    }
                    case "getItemInOffHand" -> equipment[4];
                    case "setItemInOffHand" -> {
                        equipment[4] = args == null || args.length == 0 ? null : (ItemStack) args[0];
                        yield null;
                    }
                    case "getItem" -> getSlot(args);
                    case "setItem" -> {
                        setSlot(args);
                        yield null;
                    }
                    case "clear" -> {
                        Arrays.fill(storage, null);
                        Arrays.fill(equipment, null);
                        mainHand = null;
                        cursor = null;
                        yield null;
                    }
                    case "addItem" -> addItem(args == null || args.length == 0 ? null : (ItemStack[]) args[0]);
                    case "toString" -> "FakeInventory(" + this.name + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        this.proxy = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getInventory" -> inventoryProxy;
                    case "openInventory" -> {
                        if (args != null && args.length > 0 && args[0] instanceof Inventory opened) {
                            openedInventories.add(opened);
                        }
                        yield null;
                    }
                    case "closeInventory" -> {
                        closedInventoryCount++;
                        yield null;
                    }
                    case "sendMessage" -> {
                        capture(messages, args);
                        yield null;
                    }
                    case "sendActionBar" -> {
                        capture(actionBars, args);
                        yield null;
                    }
                    case "showTitle" -> {
                        if (args != null && args.length > 0 && args[0] instanceof Title title) {
                            titles.add(title);
                        }
                        yield null;
                    }
                    case "playSound" -> {
                        recordSound(args);
                        yield null;
                    }
                    case "performCommand" -> {
                        if (args != null && args.length > 0 && args[0] instanceof String command) {
                            performedCommands.add(command);
                        }
                        yield true;
                    }
                    case "hasPlayedBefore" -> playedBefore;
                    case "getUniqueId" -> id;
                    case "getItemOnCursor" -> cursor;
                    case "setItemOnCursor" -> {
                        cursor = args == null || args.length == 0 ? null : (ItemStack) args[0];
                        yield null;
                    }
                    case "getName" -> this.name;
                    case "getLocation" -> location == null ? null : location.clone();
                    case "getWorld" -> location == null ? null : location.getWorld();
                    case "getGameMode" -> gameMode;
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

    /** Main-hand item used by inventory proxy calls. */
    public ItemStack mainHand() {
        return mainHand;
    }

    public FakePlayer mainHand(ItemStack item) {
        this.mainHand = item;
        return this;
    }

    /** Cursor item used by the sell GUI tests. */
    public ItemStack cursor() {
        return cursor;
    }

    public FakePlayer cursor(ItemStack item) {
        this.cursor = item;
        return this;
    }

    public GameMode gameMode() {
        return gameMode;
    }

    public FakePlayer gameMode(GameMode mode) {
        this.gameMode = mode == null ? GameMode.SURVIVAL : mode;
        return this;
    }

    /** Direct storage slots, for assertions and setup. */
    public ItemStack[] storage() {
        return storage;
    }

    public void clearInventory() {
        Arrays.fill(storage, null);
        Arrays.fill(equipment, null);
        mainHand = null;
        cursor = null;
    }

    /** Marks whether this player is a returning player for first-join tests. */
    public FakePlayer playedBefore(boolean value) {
        this.playedBefore = value;
        return this;
    }

    /** Equipment slots: boots, leggings, chestplate, helmet, offhand. */
    public ItemStack[] equipment() {
        return equipment;
    }

    public ItemStack offHand() {
        return equipment[4];
    }

    public List<String> performedCommands() {
        return List.copyOf(performedCommands);
    }

    public List<String> sounds() {
        return List.copyOf(sounds);
    }

    public List<Title> titles() {
        return List.copyOf(titles);
    }

    /** Fills every storage slot with a copy of {@code template}, leaving no room. */
    public FakePlayer fillInventory(ItemStack template) {
        for (int slot = 0; slot < storage.length; slot++) {
            storage[slot] = template.clone();
        }
        return this;
    }

    /** Number of stacks of {@code tag} in storage plus the main hand. */
    public int countTag(String tag) {
        int count = 0;
        if (mainHand instanceof StubItem item && item.tag().equals(tag)) {
            count += item.getAmount();
        }
        for (ItemStack slot : storage) {
            if (slot instanceof StubItem item && item.tag().equals(tag)) {
                count += item.getAmount();
            }
        }
        for (ItemStack slot : equipment) {
            if (slot instanceof StubItem item && item.tag().equals(tag)) {
                count += item.getAmount();
            }
        }
        return count;
    }

    private ItemStack getSlot(Object[] args) {
        if (args == null || args.length == 0 || !(args[0] instanceof Integer slot)) {
            return null;
        }
        if (slot >= 0 && slot < storage.length) {
            return storage[slot];
        }
        if (slot >= 36 && slot < 41) {
            return equipment[slot - 36];
        }
        return null;
    }

    private void setSlot(Object[] args) {
        if (args == null || args.length < 2 || !(args[0] instanceof Integer slot)) {
            return;
        }
        ItemStack value = (ItemStack) args[1];
        if (slot >= 0 && slot < storage.length) {
            storage[slot] = value;
        } else if (slot >= 36 && slot < 41) {
            equipment[slot - 36] = value;
        }
    }

    private void recordSound(Object[] args) {
        if (args == null || args.length == 0) {
            return;
        }
        String name = null;
        for (Object arg : args) {
            if (arg instanceof org.bukkit.Sound sound) {
                name = sound.name();
            } else if (arg instanceof String text && name == null) {
                name = text;
            }
        }
        if (name == null) {
            return;
        }
        float volume = 1f;
        float pitch = 1f;
        if (args.length >= 2 && args[args.length - 2] instanceof Float f1 && args[args.length - 1] instanceof Float f2) {
            volume = f1;
            pitch = f2;
        }
        sounds.add(name + "@" + volume + "," + pitch);
    }

    public List<Inventory> openedInventories() {
        return List.copyOf(openedInventories);
    }

    public Inventory lastOpenedInventory() {
        synchronized (openedInventories) {
            return openedInventories.isEmpty() ? null : openedInventories.get(openedInventories.size() - 1);
        }
    }

    public int closedInventoryCount() {
        return closedInventoryCount;
    }

    private Map<Integer, ItemStack> addItem(ItemStack[] items) {
        Map<Integer, ItemStack> leftover = new HashMap<>();
        if (items == null) {
            return leftover;
        }
        for (ItemStack item : items) {
            if (item == null || item.isEmpty() || item.getAmount() <= 0) {
                continue;
            }
            int remaining = item.getAmount();
            int maxStack = Math.max(1, item.getMaxStackSize());
            // Top up similar stacks first, like a player inventory does.
            for (int slot = 0; slot < storage.length && remaining > 0; slot++) {
                ItemStack existing = storage[slot];
                if (existing != null && !existing.isEmpty() && existing.isSimilar(item)
                        && existing.getAmount() < maxStack) {
                    int add = Math.min(remaining, maxStack - existing.getAmount());
                    existing.setAmount(existing.getAmount() + add);
                    remaining -= add;
                }
            }
            // Then empty slots.
            for (int slot = 0; slot < storage.length && remaining > 0; slot++) {
                ItemStack existing = storage[slot];
                if (existing == null || existing.isEmpty()) {
                    int add = Math.min(remaining, maxStack);
                    ItemStack placed = item.clone();
                    placed.setAmount(add);
                    storage[slot] = placed;
                    remaining -= add;
                }
            }
            if (remaining > 0) {
                ItemStack rest = item.clone();
                rest.setAmount(remaining);
                leftover.put(-1, rest);
            }
        }
        return leftover;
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

    /** Plain text of action-bar messages sent to this player, clearing the recorded list. */
    public List<String> takeActionBars() {
        synchronized (actionBars) {
            List<String> out = new ArrayList<>();
            for (Component component : actionBars) {
                out.add(PlainTextComponentSerializer.plainText().serialize(component));
            }
            actionBars.clear();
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
