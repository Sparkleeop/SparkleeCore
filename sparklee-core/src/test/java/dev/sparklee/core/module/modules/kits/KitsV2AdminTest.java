package dev.sparklee.core.module.modules.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.database.DatabaseConfig;
import dev.sparklee.core.database.DatabaseService;
import dev.sparklee.core.module.modules.economy.EconomyService;
import dev.sparklee.core.module.modules.kits.KitsV2TestSupport.FakeBank;
import dev.sparklee.core.module.modules.kits.KitsV2TestSupport.RecordingGuiView;
import dev.sparklee.core.testsupport.FakePlayer;
import dev.sparklee.core.testsupport.StubItem;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.Messages;
import dev.sparklee.core.text.TextService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitsV2AdminTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.kits.v2admin");
    private static final long START = 1_700_000_000_000L;

    static {
        LOGGER.setUseParentHandlers(false);
    }

    /**
     * Serializable ItemStack double carrying the metadata stored by
     * {@code /kit create}: name, lore, enchantments, unbreakable, custom model
     * data and a nested persistent-data style map.
     */
    @org.bukkit.configuration.serialization.SerializableAs("MetaItem")
    public static final class MetaItem extends ItemStack {

        static {
            ConfigurationSerialization.registerClass(MetaItem.class);
        }

        private final Material material;
        private int amount;
        private String name;
        private List<String> lore;
        private Map<String, Integer> enchantments;
        private boolean unbreakable;
        private Integer customModelData;
        private Map<String, String> pdc;

        public MetaItem(Material material, int amount) {
            super();
            this.material = material;
            this.amount = amount;
            this.lore = List.of();
            this.enchantments = Map.of();
            this.pdc = Map.of();
        }

        MetaItem named(String name) {
            this.name = name;
            return this;
        }

        MetaItem lored(String... lines) {
            this.lore = List.of(lines);
            return this;
        }

        MetaItem enchanted(Map<String, Integer> values) {
            this.enchantments = new LinkedHashMap<>(values);
            return this;
        }

        MetaItem unbreakable(boolean value) {
            this.unbreakable = value;
            return this;
        }

        MetaItem customModelData(Integer value) {
            this.customModelData = value;
            return this;
        }

        MetaItem pdc(Map<String, String> values) {
            this.pdc = new LinkedHashMap<>(values);
            return this;
        }

        String metaName() {
            return name;
        }

        List<String> loreLines() {
            return lore;
        }

        Map<String, Integer> enchantmentMap() {
            return enchantments;
        }

        boolean unbreakableFlag() {
            return unbreakable;
        }

        Integer modelData() {
            return customModelData;
        }

        Map<String, String> pdcValues() {
            return pdc;
        }

        @Override
        public Material getType() {
            return material;
        }

        @Override
        public int getAmount() {
            return amount;
        }

        @Override
        public void setAmount(int amount) {
            this.amount = amount;
        }

        @Override
        public boolean isEmpty() {
            return amount <= 0;
        }

        @Override
        public int getMaxStackSize() {
            return 64;
        }

        @Override
        public MetaItem clone() {
            MetaItem copy = new MetaItem(material, amount)
                    .named(name)
                    .lored(lore.toArray(String[]::new))
                    .enchanted(enchantments)
                    .unbreakable(unbreakable)
                    .customModelData(customModelData)
                    .pdc(pdc);
            return copy;
        }

        @Override
        public boolean isSimilar(ItemStack other) {
            return other instanceof MetaItem item && equals(item);
        }

        @Override
        public Map<String, Object> serialize() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("material", material.name());
            out.put("amount", amount);
            if (name != null) {
                out.put("display-name", name);
            }
            if (!lore.isEmpty()) {
                out.put("lore", new ArrayList<>(lore));
            }
            if (!enchantments.isEmpty()) {
                out.put("enchantments", new LinkedHashMap<>(enchantments));
            }
            out.put("unbreakable", unbreakable);
            if (customModelData != null) {
                out.put("custom-model-data", customModelData);
            }
            if (!pdc.isEmpty()) {
                out.put("pdc", new LinkedHashMap<>(pdc));
            }
            return out;
        }

        @SuppressWarnings("unchecked")
        public static MetaItem deserialize(Map<String, Object> args) {
            Material material = Material.matchMaterial(String.valueOf(args.get("material")));
            int amount = args.get("amount") instanceof Number n ? n.intValue() : 1;
            MetaItem item = new MetaItem(material, amount);
            Object name = args.get("display-name");
            if (name != null) {
                item.name = String.valueOf(name);
            }
            if (args.get("lore") instanceof List<?> lines) {
                item.lore = lines.stream().map(String::valueOf).toList();
            }
            if (args.get("enchantments") instanceof Map<?, ?> map) {
                Map<String, Integer> parsed = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    parsed.put(String.valueOf(entry.getKey()),
                            ((Number) entry.getValue()).intValue());
                }
                item.enchantments = parsed;
            }
            item.unbreakable = Boolean.TRUE.equals(args.get("unbreakable"));
            if (args.get("custom-model-data") instanceof Number n) {
                item.customModelData = n.intValue();
            }
            if (args.get("pdc") instanceof Map<?, ?> map) {
                Map<String, String> parsed = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    parsed.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                }
                item.pdc = parsed;
            }
            return item;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof MetaItem item)) {
                return false;
            }
            return material == item.material
                    && amount == item.amount
                    && java.util.Objects.equals(name, item.name)
                    && lore.equals(item.lore)
                    && enchantments.equals(item.enchantments)
                    && unbreakable == item.unbreakable
                    && java.util.Objects.equals(customModelData, item.customModelData)
                    && pdc.equals(item.pdc);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(material, amount, name, lore, enchantments,
                    unbreakable, customModelData, pdc);
        }

        @Override
        public String toString() {
            return "MetaItem(" + material + "," + amount + "," + name + ",unbreakable="
                    + unbreakable + ")";
        }
    }

    private static final String CONFIG_YAML = """
            enabled: true
            settings:
              short-commands: true
              drop-on-full: false
            defaults:
              cooldown-seconds: 45
              one-time: false
              permission: "sparklee.kits.<kit>"
              drop-on-full: false
            kits:
              starter:
                name: "&6Starter"
                icon: CHEST
                permission: ""
                order: 1
                cooldown-seconds: 60
                items:
                  - { material: STONE_SWORD, amount: 1 }
              daily:
                name: Daily
                icon: DIAMOND
                permission: ""
                order: 2
                cooldown-seconds: 3600
                one-time: true
                items:
                  - { material: APPLE, amount: 2 }
              vip:
                name: VIP
                icon: GOLD_INGOT
                permission: "sparklee.kits.vip"
                order: 3
                cooldown-seconds: 3600
                one-time: true
                price: 50
                requirements:
                  - "%player_level% >= 100"
                items:
                  - { material: GOLD_INGOT, amount: 1 }
            """;

    private static final String MAIN_MENU = """
            title: "&6Kits"
            size: 27
            content-slots: [10, 11, 12]
            kits:
              category: ""
            items: []
            """;

    @TempDir
    Path dataFolder;

    private Path configFile;
    private DatabaseService database;
    private KitStore store;
    private KitsConfig config;
    private TextService text;
    private Messages messages;
    private EconomyService economy;
    private FakeBank bank;
    private AtomicLong clock;
    private List<String> dispatched;
    private List<String> playerCommands;
    private List<String> reloadRequests;
    private TestScheduler scheduler;
    private KitsService service;
    private RecordingGuiView view;
    private KitMenus menus;
    private KitsGuiController gui;
    private KitsAdminService admin;
    private KitsEditor editor;
    private KitsCommands commands;
    private Map<String, Player> onlinePlayers;
    private FakePlayer adminPlayer;
    private FakePlayer alice;
    private FakePlayer target;
    private FakePlayer.Sender console;

    @BeforeEach
    void setUp() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        configFile = features.resolve("kits.yml");
        Files.writeString(configFile, CONFIG_YAML);
        config = KitsConfig.loadOrCreate(configFile);
        Path menusFolder = dataFolder.resolve("kits");
        Files.createDirectories(menusFolder);
        Files.writeString(menusFolder.resolve("main.yml"), MAIN_MENU);
        menus = KitsMenusLoader.load(dataFolder, config, false);

        text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        messages = text.bundle(KitsModule.ID);
        database = new DatabaseService(dataFolder.resolve("db"), LOGGER, DatabaseConfig.defaults(),
                new TestScheduler());
        database.start();
        store = new KitStore(database);
        store.ready().get(5, TimeUnit.SECONDS);
        clock = new AtomicLong(START);
        dispatched = Collections.synchronizedList(new ArrayList<>());
        playerCommands = Collections.synchronizedList(new ArrayList<>());
        reloadRequests = Collections.synchronizedList(new ArrayList<>());
        economy = new EconomyService();
        bank = new FakeBank();
        bank.balance = 50;
        economy.publish(bank);
        scheduler = new TestScheduler();
        service = new KitsService(config, store, itemFactory(), scheduler, LOGGER, clock::get,
                command -> {
                    dispatched.add(command);
                    return true;
                }, new KitsService.Extras(text, economy, messages, (who, command) -> {
                    playerCommands.add(command);
                    return true;
                }));
        view = new RecordingGuiView();
        gui = new KitsGuiController(service, messages, scheduler, LOGGER, menus, view);
        admin = new KitsAdminService(configFile, service::config, service::updateConfig,
                KitsConfigWriter::write, economy, itemFactory(), LOGGER);
        editor = new KitsEditor(service, admin, messages, view, LOGGER);
        adminPlayer = new FakePlayer("Admin").grant(KitsModule.PERMISSION_ADMIN, KitsModule.PERMISSION_USE);
        alice = new FakePlayer("Alice").grant(KitsModule.PERMISSION_USE,
                "sparklee.kits.vip", "sparklee.kits.captured");
        target = new FakePlayer("Target");
        console = new FakePlayer.Sender("Console").grant(KitsModule.PERMISSION_ADMIN);
        onlinePlayers = new LinkedHashMap<>();
        onlinePlayers.put("Target", target.player());
        onlinePlayers.put("Alice", alice.player());
        commands = new KitsCommands(service, gui, messages, scheduler, LOGGER,
                () -> List.copyOf(onlinePlayers.keySet()),
                admin, editor,
                sender -> {
                    reloadRequests.add(sender.getName());
                    return true;
                },
                name -> onlinePlayers.get(name));
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.close();
        }
    }

    static KitItemFactory itemFactory() {
        return (kit, ignored) -> {
            List<ItemStack> out = new ArrayList<>();
            for (KitItem item : kit.items()) {
                if (item.hasCapturedItem()) {
                    out.add(KitItemSerialization.restore(item.itemData()));
                } else {
                    out.add(new StubItem(kit.id() + ":" + item.material().name(), item.amount()));
                }
            }
            return out;
        };
    }

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                return false;
            }

            @Override
            public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
                return List.of();
            }
        };
    }

    private boolean run(CommandSender sender, String name, String... args) {
        return commands.onCommand(sender, command(name), name, args);
    }

    private KitsConfig reloadedFromDisk() throws Exception {
        return KitsConfig.loadOrCreate(configFile);
    }

    private KitEditSession lastEdit() {
        return view.edits.get(view.edits.size() - 1).session();
    }

    // ---- /kit create ------------------------------------------------------

    @Test
    void createCapturesFullItemMetadataAppliesDefaultsAndPersistsRoundTrip() throws Exception {
        MetaItem sword = new MetaItem(Material.DIAMOND_SWORD, 1)
                .named("&6Excalibur")
                .lored("&7Line one", "&7Line two")
                .enchanted(Map.of("sharpness", 5, "unbreaking", 3))
                .unbreakable(true)
                .customModelData(12345)
                .pdc(Map.of("sparklee:tag", "boss"));
        MetaItem gems = new MetaItem(Material.DIAMOND, 2)
                .named("&bGems")
                .unbreakable(false);
        adminPlayer.player().getInventory().setItem(0, sword);
        adminPlayer.player().getInventory().setItem(9, gems);

        assertTrue(run(adminPlayer.player(), "kit", "create", "captured"));
        assertEquals(List.of("Saved kit captured with 2 item stack(s) from your inventory."),
                adminPlayer.takeMessages());

        // Live config receives defaults for a new kit and full captured data.
        KitDefinition live = service.config().find("captured").orElseThrow();
        assertEquals(45, live.cooldownSeconds());
        assertFalse(live.oneTime());
        assertEquals("sparklee.kits.captured", live.permission());
        assertEquals(Material.DIAMOND_SWORD, live.icon().material());
        assertEquals(2, live.items().size());
        KitItem liveSword = live.items().get(0);
        assertTrue(liveSword.hasCapturedItem());
        assertEquals(Material.DIAMOND_SWORD, liveSword.material());
        assertEquals(1, liveSword.amount());
        assertEquals("MetaItem", liveSword.itemData().get("=="));
        assertEquals(Boolean.TRUE, liveSword.itemData().get("unbreakable"));
        assertEquals("&6Excalibur", liveSword.itemData().get("display-name"));
        assertEquals(List.of("&7Line one", "&7Line two"), liveSword.itemData().get("lore"));
        assertEquals(Map.of("sharpness", 5, "unbreaking", 3), liveSword.itemData().get("enchantments"));
        assertEquals(12345, liveSword.itemData().get("custom-model-data"));
        assertEquals(Map.of("sparklee:tag", "boss"), liveSword.itemData().get("pdc"));

        // Disk file holds the captured data; reloading it keeps every field.
        String written = Files.readString(configFile);
        assertTrue(written.contains("captured:"), written);
        assertTrue(written.contains("unbreakable: true"), written);
        assertTrue(written.contains("custom-model-data: 12345"), written);
        KitsConfig disk = reloadedFromDisk();
        KitDefinition diskKit = disk.find("captured").orElseThrow();
        assertEquals(2, diskKit.items().size());
        MetaItem restored = (MetaItem) KitItemSerialization.restore(diskKit.items().get(0).itemData());
        assertEquals(Material.DIAMOND_SWORD, restored.getType());
        assertEquals("&6Excalibur", restored.metaName());
        assertEquals(List.of("&7Line one", "&7Line two"), restored.loreLines());
        assertEquals(Map.of("sharpness", 5, "unbreaking", 3), restored.enchantmentMap());
        assertTrue(restored.unbreakableFlag());
        assertEquals(12345, restored.modelData());
        assertEquals(Map.of("sparklee:tag", "boss"), restored.pdcValues());
        MetaItem restoredGems = (MetaItem) KitItemSerialization.restore(diskKit.items().get(1).itemData());
        assertEquals(Material.DIAMOND, restoredGems.getType());
        assertEquals(2, restoredGems.getAmount());
        assertEquals("&bGems", restoredGems.metaName());

        // Claiming the created kit delivers the captured item with its metadata intact.
        assertEquals(KitsService.ClaimOutcome.CLAIMED,
                service.claim(alice.player(), "captured").get(5, TimeUnit.SECONDS).outcome());
        ItemStack delivered = null;
        for (ItemStack stack : alice.storage()) {
            if (stack instanceof MetaItem meta && meta.getType() == Material.DIAMOND_SWORD) {
                delivered = meta;
                break;
            }
        }
        assertNotNull(delivered, "captured sword was delivered");
        MetaItem deliveredSword = (MetaItem) delivered;
        assertTrue(deliveredSword.unbreakableFlag());
        assertEquals("&6Excalibur", deliveredSword.metaName());
        assertEquals(Map.of("sharpness", 5, "unbreaking", 3), deliveredSword.enchantmentMap());

        // Overwriting an existing kit keeps its configured properties.
        adminPlayer.player().getInventory().clear();
        adminPlayer.player().getInventory().setItem(0,
                new MetaItem(Material.EMERALD, 1).named("&aReward"));
        assertTrue(run(adminPlayer.player(), "kit", "create", "starter"));
        assertEquals(List.of("Saved kit starter with 1 item stack(s) from your inventory."),
                adminPlayer.takeMessages());
        KitDefinition overwritten = service.config().find("starter").orElseThrow();
        assertEquals("&6Starter", overwritten.name());
        assertEquals(60, overwritten.cooldownSeconds());
        assertEquals("", overwritten.permission());
        assertEquals(1, overwritten.order());
        assertEquals(1, overwritten.items().size());
        assertEquals(Material.EMERALD, overwritten.items().get(0).material());
        assertTrue(overwritten.items().get(0).hasCapturedItem());
        assertEquals(1, reloadedFromDisk().find("starter").orElseThrow().items().size());
    }

    @Test
    void createCommandGuardsAdminPermissionPlayerSenderAndEmptyInventory() throws Exception {
        String before = Files.readString(configFile);

        assertTrue(run(alice.player(), "kit", "create", "nope"));
        assertEquals(List.of("You do not have permission to manage kits."), alice.takeMessages());
        assertTrue(run(console.sender(), "kit", "create", "nope"));
        assertEquals(List.of("Only players can use kit commands."), console.takeMessages());
        assertTrue(run(adminPlayer.player(), "kit", "create", "reset"));
        assertTrue(adminPlayer.takeMessages().get(0).contains("invalid"), adminPlayer.takeMessages().toString());
        assertTrue(run(adminPlayer.player(), "kit", "create", "empty"));
        assertEquals(List.of("Could not save kit empty: the admin inventory has no items to capture"),
                adminPlayer.takeMessages());
        assertEquals(before, Files.readString(configFile));
        assertTrue(service.config().find("nope").isEmpty());
        assertTrue(service.config().find("empty").isEmpty());
        assertEquals(3, service.config().kits().size());
    }

    // ---- /kit edit GUI ----------------------------------------------------

    @Test
    void editGuiTogglesPromptsAndEveryPropertyPersistImmediatelyToDisk() throws Exception {
        {
            // Initial session renders all editable buttons.
            editor.open(adminPlayer.player(), "starter");
            assertEquals(1, view.edits.size());
            KitEditSession session = lastEdit();
            assertEquals("starter", session.kitId());
            assertEquals("Edit kit: Starter", KitsV2TestSupport.plain(session.title()));
            assertEquals(54, session.size());
            assertEquals("false", session.slotAt(13).label());
            assertEquals("60s", session.slotAt(11).label());
            assertEquals("0", session.slotAt(20).label());
            assertEquals("none", session.slotAt(21).label());
            assertEquals("none", session.slotAt(23).label());

            // Boolean toggle saves instantly, refreshes the GUI and reaches disk.
            editor.handleClick(adminPlayer.player(), session, 13);
            assertEquals(List.of("Saved one-time for kit starter."), adminPlayer.takeMessages());
            assertTrue(service.config().find("starter").orElseThrow().oneTime());
            assertTrue(reloadedFromDisk().find("starter").orElseThrow().oneTime());
            assertEquals("true", lastEdit().slotAt(13).label());

            // Auto armor/offhand toggles.
            editor.handleClick(adminPlayer.player(), lastEdit(), 14);
            assertEquals(List.of("Saved auto-armor for kit starter."), adminPlayer.takeMessages());
            assertTrue(service.config().find("starter").orElseThrow().autoArmor());
            assertTrue(reloadedFromDisk().find("starter").orElseThrow().autoArmor());
            editor.handleClick(adminPlayer.player(), lastEdit(), 15);
            assertEquals(List.of("Saved auto-offhand for kit starter."), adminPlayer.takeMessages());
            assertTrue(service.config().find("starter").orElseThrow().autoOffhand());
            assertTrue(reloadedFromDisk().find("starter").orElseThrow().autoOffhand());

            // drop-on-full cycles false -> inherit(null) -> true -> false.
            editor.handleClick(adminPlayer.player(), lastEdit(), 19);
            assertEquals(List.of("Saved drop-on-full for kit starter."), adminPlayer.takeMessages());
            assertNull(service.config().find("starter").orElseThrow().dropOnFull());
            assertEquals("inherit", lastEdit().slotAt(19).label());
            assertFalse(reloadedFromDisk().find("starter").orElseThrow().dropOnFull(),
                    "omitted property inherits defaults.drop-on-full=false");
            editor.handleClick(adminPlayer.player(), lastEdit(), 19);
            adminPlayer.takeMessages();
            assertEquals(Boolean.TRUE, service.config().find("starter").orElseThrow().dropOnFull());
            assertEquals(Boolean.TRUE, reloadedFromDisk().find("starter").orElseThrow().dropOnFull());
            editor.handleClick(adminPlayer.player(), lastEdit(), 19);
            adminPlayer.takeMessages();
            assertEquals(Boolean.FALSE, service.config().find("starter").orElseThrow().dropOnFull());
            assertEquals(Boolean.FALSE, reloadedFromDisk().find("starter").orElseThrow().dropOnFull());

            // Chat prompt edits: cooldown.
            int closed = adminPlayer.closedInventoryCount();
            editor.handleClick(adminPlayer.player(), lastEdit(), 11);
            assertEquals(closed + 1, adminPlayer.closedInventoryCount());
            assertEquals(List.of("Type the new value for cooldown in chat, or 'cancel'."),
                    adminPlayer.takeMessages());
            assertTrue(editor.hasPendingPrompt(adminPlayer.player()));
            editor.handleChatInput(adminPlayer.player(), " 180 ");
            assertFalse(editor.hasPendingPrompt(adminPlayer.player()));
            assertEquals(List.of("Saved cooldown for kit starter."), adminPlayer.takeMessages());
            assertEquals(180, service.config().find("starter").orElseThrow().cooldownSeconds());
            assertEquals(180, reloadedFromDisk().find("starter").orElseThrow().cooldownSeconds());
            assertEquals("180s", lastEdit().slotAt(11).label());

            // Invalid input reports the reason and keeps old live/disk state.
            editor.handleClick(adminPlayer.player(), lastEdit(), 11);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "not-a-number");
            assertEquals(List.of("Could not save kit starter: cooldown must be a whole number of seconds"),
                    adminPlayer.takeMessages());
            assertEquals(180, service.config().find("starter").orElseThrow().cooldownSeconds());
            assertEquals(180, reloadedFromDisk().find("starter").orElseThrow().cooldownSeconds());
            assertEquals("starter", lastEdit().kitId(), "editor reopens the unchanged kit");

            // Cancel returns to the editor without changing anything.
            int editsBefore = view.edits.size();
            editor.handleClick(adminPlayer.player(), lastEdit(), 10);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "cancel");
            assertEquals(List.of("Edit of kit starter cancelled."), adminPlayer.takeMessages());
            assertEquals("&6Starter", service.config().find("starter").orElseThrow().name());
            assertEquals(editsBefore + 1, view.edits.size());

            // Name and permission chat edits.
            editor.handleClick(adminPlayer.player(), lastEdit(), 10);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "&bRenamed");
            assertEquals(List.of("Saved name for kit starter."), adminPlayer.takeMessages());
            assertEquals("&bRenamed", service.config().find("starter").orElseThrow().name());
            assertEquals("&bRenamed", reloadedFromDisk().find("starter").orElseThrow().name());
            editor.handleClick(adminPlayer.player(), lastEdit(), 12);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "sparklee.kits.custom");
            assertEquals(List.of("Saved permission for kit starter."), adminPlayer.takeMessages());
            assertEquals("sparklee.kits.custom", service.config().find("starter").orElseThrow().permission());
            assertEquals("sparklee.kits.custom", reloadedFromDisk().find("starter").orElseThrow().permission());

            // Price edit uses the economy gate and persists when available.
            editor.handleClick(adminPlayer.player(), lastEdit(), 20);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "12.5");
            assertEquals(List.of("Saved price for kit starter."), adminPlayer.takeMessages());
            assertEquals(12.5, service.config().find("starter").orElseThrow().price());
            assertEquals(12.5, reloadedFromDisk().find("starter").orElseThrow().price());

            // Without an economy provider the edit fails clearly and keeps old state.
            economy.clear(bank);
            String beforeFailed = Files.readString(configFile);
            editor.handleClick(adminPlayer.player(), lastEdit(), 20);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "20");
            List<String> failure = adminPlayer.takeMessages();
            assertEquals(1, failure.size());
            assertTrue(failure.get(0).startsWith("Could not save kit starter: "), failure.toString());
            assertTrue(failure.get(0).contains("no active economy provider"), failure.toString());
            assertEquals(12.5, service.config().find("starter").orElseThrow().price());
            assertEquals(beforeFailed, Files.readString(configFile));
            economy.publish(bank);

            // Requirements and one-time requirements are edited separately and merged.
            editor.handleClick(adminPlayer.player(), lastEdit(), 21);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "%player_level% >= 5; %player_name% == Alice");
            assertEquals(List.of("Saved requirements for kit starter."), adminPlayer.takeMessages());
            List<KitRequirement> requirements = service.config().find("starter").orElseThrow().requirements();
            assertEquals(2, requirements.size());
            assertEquals("%player_level% >= 5", KitRequirement.describe(
                    requirements.get(0).expression(), requirements.get(0).operator(), requirements.get(0).expected()));
            assertFalse(requirements.get(0).oneTime());

            editor.handleClick(adminPlayer.player(), lastEdit(), 22);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "[one-time] %player_level% >= 50");
            assertEquals(List.of("Saved one-time-requirements for kit starter."), adminPlayer.takeMessages());
            KitDefinition withReqs = service.config().find("starter").orElseThrow();
            assertEquals(3, withReqs.requirements().size());
            assertEquals(2, withReqs.requirements().stream().filter(r -> !r.oneTime()).count());
            assertEquals(1, withReqs.requirements().stream().filter(KitRequirement::oneTime).count());
            KitsConfig diskReqs = reloadedFromDisk();
            List<KitRequirement> diskRequirements = diskReqs.find("starter").orElseThrow().requirements();
            assertEquals(3, diskRequirements.size());
            assertTrue(diskRequirements.stream().anyMatch(r -> r.oneTime()
                    && r.expected().equals("50")));

            // Claim and error actions.
            editor.handleClick(adminPlayer.player(), lastEdit(), 23);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "message &aHi <player>; console give <player> stone 1");
            assertEquals(List.of("Saved claim-actions for kit starter."), adminPlayer.takeMessages());
            List<KitAction> claimActions = service.config().find("starter").orElseThrow().claimActions();
            assertEquals(2, claimActions.size());
            assertEquals(KitAction.Type.MESSAGE, claimActions.get(0).type());
            assertEquals("&aHi <player>", claimActions.get(0).value());
            assertEquals(KitAction.Type.CONSOLE, claimActions.get(1).type());
            assertEquals("give <player> stone 1", claimActions.get(1).value());
            List<KitAction> diskClaimActions = reloadedFromDisk().find("starter").orElseThrow().claimActions();
            assertEquals(2, diskClaimActions.size());
            assertEquals(KitAction.Type.CONSOLE, diskClaimActions.get(1).type());

            editor.handleClick(adminPlayer.player(), lastEdit(), 24);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "sound ENTITY_VILLAGER_NO; actionbar &cNope <kit>");
            assertEquals(List.of("Saved error-actions for kit starter."), adminPlayer.takeMessages());
            List<KitAction> errorActions = service.config().find("starter").orElseThrow().errorActions();
            assertEquals(2, errorActions.size());
            assertEquals(KitAction.Type.SOUND, errorActions.get(0).type());
            assertEquals("entity_villager_no", actionKey(errorActions.get(0)));
            assertEquals(KitAction.Type.ACTIONBAR, errorActions.get(1).type());
            assertEquals("&cNope <kit>", errorActions.get(1).value());
            List<KitAction> diskErrorActions = reloadedFromDisk().find("starter").orElseThrow().errorActions();
            assertEquals(2, diskErrorActions.size());
            assertEquals("entity_villager_no", actionKey(diskErrorActions.get(0)));

            // Display state editing: each state stores material, name, status and lore.
            editor.handleClick(adminPlayer.player(), lastEdit(), 28);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "CLOCK | &e<kit> | &cWait | &7Line one; &7Line two");
            assertEquals(List.of("Saved display:default for kit starter."), adminPlayer.takeMessages());
            KitDisplay display = service.config().find("starter").orElseThrow()
                    .displayFor(KitDisplayState.DEFAULT);
            assertEquals(Material.CLOCK, display.material());
            assertEquals("&e<kit>", display.name());
            assertEquals(List.of("&7Line one", "&7Line two"), display.lore());
            assertEquals("&cWait", display.status());
            KitDisplay diskDisplay = reloadedFromDisk().find("starter").orElseThrow()
                    .displayFor(KitDisplayState.DEFAULT);
            assertEquals(Material.CLOCK, diskDisplay.material());
            assertEquals("&e<kit>", diskDisplay.name());
            assertEquals(List.of("&7Line one", "&7Line two"), diskDisplay.lore());
            assertEquals("&cWait", diskDisplay.status());

            // Invalid display input fails cleanly and keeps the previous display.
            editor.handleClick(adminPlayer.player(), lastEdit(), 28);
            adminPlayer.takeMessages();
            editor.handleChatInput(adminPlayer.player(), "NOT_A_MATERIAL | x");
            List<String> displayFailure = adminPlayer.takeMessages();
            assertTrue(displayFailure.get(0).startsWith("Could not save kit starter: "), displayFailure.toString());
            assertEquals(Material.CLOCK, service.config().find("starter").orElseThrow()
                    .displayFor(KitDisplayState.DEFAULT).material());
            assertEquals(Material.CLOCK, reloadedFromDisk().find("starter").orElseThrow()
                    .displayFor(KitDisplayState.DEFAULT).material());

            // Close button closes without saving and non-edit slots are ignored.
            int closedBeforeClose = adminPlayer.closedInventoryCount();
            editor.handleClick(adminPlayer.player(), lastEdit(), 49);
            assertEquals(closedBeforeClose + 1, adminPlayer.closedInventoryCount());
            assertTrue(adminPlayer.takeMessages().isEmpty());
        }
    }

    private static String actionKey(KitAction action) {
        return String.valueOf(action.value()).toLowerCase(java.util.Locale.ROOT);
    }

    @Test
    void editAndDeleteKeepFileAndLiveStateOnWriterFailure() throws Exception {
        String before = Files.readString(configFile);
        KitsAdminService.ConfigWriter failing = (path, cfg) -> {
            throw new IOException("disk full");
        };
        KitsAdminService failingAdmin = new KitsAdminService(
                configFile, service::config, service::updateConfig, failing, economy, itemFactory(), LOGGER);
        KitsEditor failingEditor = new KitsEditor(service, failingAdmin, messages, view, LOGGER);

        failingEditor.open(adminPlayer.player(), "starter");
        failingEditor.handleClick(adminPlayer.player(), lastEdit(), 13);
        assertEquals(List.of("Could not save kit starter: disk full"), adminPlayer.takeMessages());
        assertFalse(service.config().find("starter").orElseThrow().oneTime());
        assertEquals(before, Files.readString(configFile));
        assertEquals("false", lastEdit().slotAt(13).label(), "editor reopens the unchanged kit");

        failingEditor.handleClick(adminPlayer.player(), lastEdit(), 11);
        adminPlayer.takeMessages();
        failingEditor.handleChatInput(adminPlayer.player(), "999");
        assertEquals(List.of("Could not save kit starter: disk full"), adminPlayer.takeMessages());
        assertEquals(60, service.config().find("starter").orElseThrow().cooldownSeconds());
        assertEquals(before, Files.readString(configFile));

        KitDefinition edited = service.config().find("starter").orElseThrow().withName("Changed");
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> failingAdmin.saveKit(edited));
        assertEquals("&6Starter", service.config().find("starter").orElseThrow().name());
        assertEquals(before, Files.readString(configFile));

        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> failingAdmin.deleteKit("starter"));
        assertTrue(service.config().find("starter").isPresent());
        assertEquals(before, Files.readString(configFile));
        try (var files = Files.list(configFile.getParent())) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().endsWith(".tmp")),
                    "temporary files are cleaned up on failure");
        }
    }

    // ---- admin commands: give / delete / reset / reload -------------------

    @Test
    void giveBypassesEveryRestrictionAndReportsFullInventoriesAndErrors() throws Exception {
        // Target has no permissions and fails the level requirement; still receives VIP.
        assertTrue(run(adminPlayer.player(), "kit", "give", "vip", "Target"));
        assertEquals(List.of("Gave kit vip to Target."), adminPlayer.takeMessages());
        assertEquals(1, target.countTag("vip:GOLD_INGOT"));
        assertTrue(bank.withdraws.isEmpty(), "price is not charged by give");
        assertEquals(50.0, bank.balance);
        assertEquals(0, target.countTag("junk"));
        assertTrue(store.find(target.id(), "vip").get(5, TimeUnit.SECONDS).isEmpty(),
                "give does not write claim state");

        // Daily is one-time and on cooldown after a normal claim; give still works.
        target.grant(KitsModule.PERMISSION_USE);
        assertEquals(KitsService.ClaimOutcome.CLAIMED,
                service.claim(target.player(), "daily").get(5, TimeUnit.SECONDS).outcome());
        assertEquals(2, target.countTag("daily:APPLE"));
        KitsReplies.sendClaim(messages, target.player(),
                new KitsService.ClaimResult(KitsService.ClaimOutcome.CLAIMED,
                        service.config().find("daily").orElseThrow(), 0, "daily"));
        target.takeMessages();
        assertTrue(run(adminPlayer.player(), "kit", "give", "daily", "Target"));
        assertEquals(List.of("Gave kit daily to Target."), adminPlayer.takeMessages());
        assertEquals(4, target.countTag("daily:APPLE"));
        KitClaim unchanged = store.find(target.id(), "daily").get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals(START, unchanged.claimedAt());

        // Console admins can give too.
        assertTrue(run(console.sender(), "kit", "give", "starter", "Alice"));
        assertEquals(List.of("Gave kit starter to Alice."), console.takeMessages());
        assertEquals(1, alice.countTag("starter:STONE_SWORD"));

        // Unknown kit, unknown player, usage and permission checks.
        assertTrue(run(adminPlayer.player(), "kit", "give", "missing", "Target"));
        assertEquals(List.of("There is no kit with id missing."), adminPlayer.takeMessages());
        assertTrue(run(adminPlayer.player(), "kit", "give", "vip", "Nobody"));
        assertEquals(List.of("Player Nobody is not online."), adminPlayer.takeMessages());
        assertTrue(run(adminPlayer.player(), "kit", "give"));
        assertEquals(List.of("Usage: /kit give <kit> <player>"), adminPlayer.takeMessages());
        assertTrue(run(alice.player(), "kit", "give", "starter", "Target"));
        assertEquals(List.of("You do not have permission to manage kits."), alice.takeMessages());

        // Full inventory and drop-on-full disabled: deny without losing or duplicating items.
        target.fillInventory(new StubItem("junk"));
        assertTrue(run(adminPlayer.player(), "kit", "give", "starter", "Target"));
        assertEquals(List.of("Could not give kit starter to Target: their inventory is full."),
                adminPlayer.takeMessages());
        assertEquals(36, target.countTag("junk"));
        assertEquals(0, target.countTag("starter:STONE_SWORD"));
    }

    @Test
    void deleteResetPreviewHelpAndReloadCommandsGuardAdminAndPersistChanges() throws Exception {
        // Delete requires admin, removes kit from live config and disk.
        assertTrue(run(alice.player(), "kit", "delete", "starter"));
        assertEquals(List.of("You do not have permission to manage kits."), alice.takeMessages());
        assertTrue(service.config().find("starter").isPresent());
        assertTrue(run(adminPlayer.player(), "kit", "delete", "missing"));
        assertEquals(List.of("There is no kit with id missing."), adminPlayer.takeMessages());
        assertTrue(run(adminPlayer.player(), "kit", "delete", "starter"));
        assertEquals(List.of("Deleted kit starter."), adminPlayer.takeMessages());
        assertTrue(service.config().find("starter").isEmpty());
        assertTrue(reloadedFromDisk().find("starter").isEmpty());
        assertTrue(run(adminPlayer.player(), "kit", "delete", "starter"));
        assertEquals(List.of("There is no kit with id missing."), adminPlayer.takeMessages().stream()
                .map(message -> message.replace("starter", "missing")).toList(),
                "second delete reports the kit as missing");

        // Reset accepts both orders and UUIDs, requires admin and reports missing rows.
        alice.grant("sparklee.kits.starter");
        assertEquals(KitsService.ClaimOutcome.CLAIMED,
                service.claim(alice.player(), "daily").get(5, TimeUnit.SECONDS).outcome());
        KitsReplies.sendClaim(messages, alice.player(),
                new KitsService.ClaimResult(KitsService.ClaimOutcome.CLAIMED,
                        service.config().find("daily").orElseThrow(), 0, "daily"));
        alice.takeMessages();
        assertTrue(run(alice.player(), "kit", "reset", "daily", "Alice"));
        assertEquals(List.of("You do not have permission to reset kit claims."), alice.takeMessages());
        assertTrue(store.find(alice.id(), "daily").get(5, TimeUnit.SECONDS).isPresent());
        assertTrue(run(adminPlayer.player(), "kit", "reset", "daily", "Alice"));
        assertEquals(List.of("Reset kit daily for Alice (1 stored claim(s) removed)."),
                adminPlayer.takeMessages());
        assertTrue(store.find(alice.id(), "daily").get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(run(adminPlayer.player(), "kit", "reset", "daily", "Alice"));
        assertEquals(List.of("Kit daily has no stored claim for Alice."), adminPlayer.takeMessages());
        assertTrue(run(adminPlayer.player(), "kit", "reset"));
        assertEquals(List.of("Usage: /kit reset <player> <kit>"), adminPlayer.takeMessages());

        assertEquals(KitsService.ClaimOutcome.CLAIMED,
                service.claim(alice.player(), "daily").get(5, TimeUnit.SECONDS).outcome());
        alice.takeMessages();
        assertTrue(run(adminPlayer.player(), "kit", "reset", "Alice", "daily"));
        assertEquals(List.of("Reset kit daily for Alice (1 stored claim(s) removed)."),
                adminPlayer.takeMessages());
        assertTrue(store.find(alice.id(), "daily").get(5, TimeUnit.SECONDS).isEmpty());

        assertEquals(KitsService.ClaimOutcome.CLAIMED,
                service.claim(alice.player(), "daily").get(5, TimeUnit.SECONDS).outcome());
        alice.takeMessages();
        assertTrue(run(adminPlayer.player(), "kit", "reset", "daily", alice.id().toString()));
        assertEquals(List.of("Reset kit daily for " + alice.id() + " (1 stored claim(s) removed)."),
                adminPlayer.takeMessages());
        assertTrue(store.find(alice.id(), "daily").get(5, TimeUnit.SECONDS).isEmpty());

        // Preview is read-only and works through the command.
        int previewsBefore = view.previews.size();
        assertTrue(run(alice.player(), "kit", "preview", "vip"));
        assertEquals(previewsBefore + 1, view.previews.size());
        assertEquals("vip", view.previews.get(view.previews.size() - 1).kit().id());
        assertEquals(0, alice.countTag("vip:GOLD_INGOT"));
        assertTrue(store.find(alice.id(), "vip").get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(run(alice.player(), "kit", "preview", "missing"));
        assertEquals(List.of("There is no kit named missing."), alice.takeMessages());
        FakePlayer noUse = new FakePlayer("NoUse");
        assertTrue(run(noUse.player(), "kit", "preview", "vip"));
        assertEquals(List.of("You do not have permission to use kits."), noUse.takeMessages());

        // Edit command opens the editor and enforces admin/player checks.
        int editsBefore = view.edits.size();
        assertTrue(run(alice.player(), "kit", "edit", "daily"));
        assertEquals(List.of("You do not have permission to manage kits."), alice.takeMessages());
        assertEquals(editsBefore, view.edits.size());
        assertTrue(run(console.sender(), "kit", "edit", "daily"));
        assertEquals(List.of("Only players can use kit commands."), console.takeMessages());
        assertTrue(run(adminPlayer.player(), "kit", "edit", "missing"));
        assertEquals(List.of("There is no kit with id missing."), adminPlayer.takeMessages());
        assertTrue(run(adminPlayer.player(), "kit", "edit", "daily"));
        assertEquals(editsBefore + 1, view.edits.size());
        assertEquals("daily", lastEdit().kitId());
        assertTrue(adminPlayer.takeMessages().isEmpty());

        // Help shows admin lines only to admins.
        assertTrue(run(alice.player(), "kit", "help"));
        List<String> playerHelp = alice.takeMessages();
        assertTrue(playerHelp.contains("Kits help:"));
        assertTrue(playerHelp.contains("/kit claim <kit> - claim a kit"));
        assertFalse(playerHelp.stream().anyMatch(line -> line.contains("/kit create")));
        assertTrue(run(adminPlayer.player(), "kit", "help"));
        List<String> adminHelp = adminPlayer.takeMessages();
        assertTrue(adminHelp.contains("/kit create <kit> - save your inventory as a kit"));
        assertTrue(adminHelp.contains("/kit reload - reload kits, menus and language"));

        // Reload command forwards to the module reloader only for admins.
        assertTrue(run(alice.player(), "kit", "reload"));
        assertEquals(List.of("You do not have permission to manage kits."), alice.takeMessages());
        assertTrue(reloadRequests.isEmpty());
        assertTrue(run(adminPlayer.player(), "kit", "reload"));
        assertEquals(List.of("Admin"), reloadRequests);
        assertTrue(run(adminPlayer.player(), "kit", "reload", "extra"));
        assertEquals(List.of("Usage: /kit reload"), adminPlayer.takeMessages());

        // /kit claim and short /kit <kit> still claim; cooldowns still apply; short commands can be disabled.
        alice.clearInventory();
        assertTrue(run(alice.player(), "kit", "claim", "daily"));
        assertEquals(List.of("You claimed kit Daily."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
        assertTrue(run(alice.player(), "kit", "claim", "daily"));
        assertEquals(List.of("You have already claimed kit Daily."), alice.takeMessages());
        assertEquals(2, alice.countTag("daily:APPLE"));
        // Clear the cooldown, then use the short claim form.
        store.reset(alice.id().toString(), "daily").get(5, TimeUnit.SECONDS);
        assertTrue(run(alice.player(), "kit", "daily"));
        assertEquals(List.of("You claimed kit Daily."), alice.takeMessages());
        assertEquals(4, alice.countTag("daily:APPLE"));

        String shortDisabled = CONFIG_YAML.replace("short-commands: true", "short-commands: false");
        Files.writeString(configFile, shortDisabled);
        KitsConfig updated = KitsConfig.loadOrCreate(configFile);
        service.updateConfig(updated);
        store.reset(alice.id().toString(), "daily").get(5, TimeUnit.SECONDS);
        assertTrue(run(alice.player(), "kit", "daily"));
        assertEquals(List.of("Direct claiming with /kit daily is disabled; use /kit claim daily."),
                alice.takeMessages());
        assertEquals(4, alice.countTag("daily:APPLE"));
        assertTrue(run(alice.player(), "kit", "claim", "daily"));
        assertEquals(List.of("You claimed kit Daily."), alice.takeMessages());
        assertEquals(6, alice.countTag("daily:APPLE"));
    }
}
