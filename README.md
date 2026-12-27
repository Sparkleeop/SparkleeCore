# SparkleeCore

One Gradle monorepo, one core jar that runs on **Paper and Folia**.

| Module | What it is |
| --- | --- |
| `sparklee-api` | The extension API: scheduler facade (global / region / entity / async), extension entry point, manifest format. |
| `sparklee-core` | The Bukkit plugin: platform detection, the scheduler facade implementation, and the jar extension loader. |
| `extensions/probe` | Example extension proving all four scheduler modes plus an async teleport. |

Java 25, Paper API 26.1+ (`compileOnly` - the server provides it at runtime).

## Build

```bash
./gradlew build
```

Outputs:

- `sparklee-core/build/libs/SparkleeCore-0.1.0.jar` - the plugin jar (API classes included).
- `extensions/probe/build/libs/probe-0.1.0.jar` - the probe extension jar.

A JDK 25 is required; the foojay resolver in `settings.gradle.kts` downloads
one automatically when none is installed.

## Run

1. Drop `SparkleeCore-*.jar` into the server's `plugins/` folder.
2. Drop extension jars into `plugins/SparkleeCore/extensions/`
   (the folder is created on first start; the probe jar goes here).
3. Start the server - the same jars work on Paper and on Folia.
4. Run `/sparklee status` (console or in game) for platform, Minecraft and
   Java versions, every extension's state and every built-in feature's state.

## Writing an extension

An extension is a plain jar - **not** a Bukkit plugin. It needs a
`sparklee-extension.properties` manifest at the jar root:

```properties
id=probe
version=0.1.0
api-version=1.0
main=dev.sparklee.extensions.probe.ProbeExtension
depends=
```

- `id` - lowercase letters, digits, `-`, `_`; unique per server.
- `version` - your extension version.
- `api-version` - Sparklee API you target (must match major 1 and not be
  newer than the core's).
- `main` - fully qualified class implementing `dev.sparklee.api.extension.SparkleeExtension`
  with a public no-argument constructor.
- `depends` - optional comma-separated ids that must load first.

Compile against `sparklee-api` as `compileOnly` and do not bundle it: each
extension jar gets its own classloader parented to the API inside the core
jar, so classes are shared with the core but never with other extensions.
`depends` only orders loading; it does not share classes between extensions.

A broken jar (bad manifest, missing class, crash on enable) disables only
itself and whatever depends on it - check `/sparklee status` for the reason.

Threading rule of thumb: touch server-wide state in global tasks, a location
in its region task, an entity in its entity task, and blocking work (files,
databases) in async tasks. See `SparkleeScheduler` in `sparklee-api`.

## Built-in module seam

First-party features (homes, warps, tpa, ...) will ship inside the
`SparkleeCore` jar as built-in modules. The seam lives in
`dev.sparklee.core.module`; the list is empty in slice 1. Modules follow the
same lifecycle as jar extensions (`onLoad`, then `onEnable` in declaration
order; `onDisable` in reverse), without classloader isolation.

Each module has a toggle file `plugins/SparkleeCore/features/<id>.yml`:

```yaml
# Set enabled to false to turn this feature off.
enabled: true
```

- `enabled` is a top-level boolean owned by the core. Missing file or missing
  key defaults to `true`; a missing file is created with `enabled: true` on
  first enable.
- Any other key in that file belongs to the module.
- Module data lives in `plugins/SparkleeCore/features/<id>/` (the context's
  `dataFolder()`), created when the module enables.
- `enabled: false` leaves the module out of `/sparklee status` as `DISABLED`
  without creating it. Invalid YAML or a non-boolean `enabled` fails only
  that module (`FAILED` with the reason). A module that throws in
  `onLoad`/`onEnable` fails only itself; later modules still enable.

Public signatures:

```java
public interface SparkleeModule {
    default void onLoad(ModuleContext context) {}
    default void onEnable(ModuleContext context) {}
    default void onDisable(ModuleContext context) {}
}

public interface ModuleContext extends SparkleeContext {
    Path configFile();          // plugins/SparkleeCore/features/<id>.yml
    <T> T service(Class<T> type); // shared core service, or null when absent
    // inherited from SparkleeContext: scheduler(), platform(), logger(),
    // dataFolder(), apiVersion()
}

public record ModuleDefinition(String id, Supplier<? extends SparkleeModule> factory) {}

public record FeatureConfig(Path file, boolean enabled) {
    public static FeatureConfig loadOrCreate(Path featuresDir, String id) throws IOException;
}

public final class ModuleManager {
    public ModuleManager(Logger logger, SparkleeScheduler scheduler, PlatformType platform,
                         Path featuresDir, String coreVersion, List<ModuleDefinition> definitions);
    public synchronized void registerService(Class<?> type, Object instance);
    public <T> T service(Class<T> type);
    public synchronized void enableAll();
    public synchronized void disableAll();
    public synchronized List<ExtensionStatus> status();
    public synchronized long enabledCount();
    public synchronized long disabledCount();
    public synchronized long failedCount();
}

public final class ModuleRegistry {
    public static List<ModuleDefinition> builtIns(); // add built-in modules here
}
```

Shared services (for example the text and database services) are created by
the plugin and handed to modules through the manager; the seam does not know
about them:

```java
modules.registerService(TextService.class, textService);
modules.registerService(DatabaseService.class, databaseService);
modules.enableAll();
```

`registerService` is called before `enableAll()`. It rejects a wrong instance
type (`IllegalArgumentException`) and a second registration for the same type
(`IllegalStateException`). Modules fetch services with
`context.service(TextService.class)`, which returns `null` when absent, and
may call it from scheduler tasks.

## Built-in modules

- `homes` (`/home [name]`, `/sethome [name]`, `/delhome <name>`, `/homes`):
  named homes stored per player in the shared database (`sparklee_homes`
  table). For players `/homes` opens a 4 x 9 chest menu instead of the chat
  list: the white banner saves the current position as `home` (it points to
  `/sethome` when `home` already exists instead of overwriting it), the blue
  bed is the primary home (`home` if present, otherwise the first by name),
  and pale beds are other saved homes or empty slots. Up to 5 bed columns fit
  on a page; higher `max-homes` adds arrow paging in the bottom row, and
  clicking a bed re-reads the home before teleporting. `features/homes.yml`
  holds `max-homes` (default 3) and a commented `menu:` section with the
  title and icon/filler materials; old configs without `menu:` get those
  defaults appended on load. Console `/homes` keeps the plain text reply.
- `chatformat` (`features/chatformat.yml`): formats player chat through Paper's `AsyncChatEvent` on Paper and Folia using the shared text service. Supports MiniMessage, legacy `&`/`§` codes, `&#RRGGBB` hex, optional PlaceholderAPI placeholders, an optional ordered `permission-formats` list, and `<player>`, `<display_name>`, `<world>`, `<message>`; the message itself is always inserted as plain text.
- `auctionhouse` (`/ah`, `/auctionhouse`): single-server direct-buyout listings
  stored through the database service (SQLite by default; MySQL/MariaDB work as
  ordinary standalone storage), with multi-currency wallets, per-currency
  fees/taxes, configurable categories and search/sort, listing limits,
  blacklist rules, expiry item claims, queued payouts, container previews,
  per-player stats/history/logs, admin cancel/delete/recovery, optional
  Discord webhooks and throttled announcements. Needs the `economy` module
  enabled; settings live in `features/auctionhouse.yml`. See
  `docs/auctionhouse.md` for commands, currency backends, schema migration and
  safety behaviour.
- `kits` (`/kits`, `/kit`, `/kit <kit>`, `/kit claim <kit>`, `/kit list`,
  `/kit preview <kit>`, `/kit help`; admin `/kit create|edit|give|delete|reset|reload`):
  configurable item kits with a direct command, a configurable main kit menu and
  multiple paged/category chest menus loaded from `plugins/SparkleeCore/kits/`,
  per-kit permissions, cooldowns, one-time claims and one-time requirements,
  PlaceholderAPI requirement comparisons and displays, prices through the shared
  economy service (priced kits fail clearly without an active provider), auto
  armor/offhand equipping, drop-on-full handling with no loss/duplication,
  claim/error actions (console, player, message, sound, title, action bar),
  per-state display items, an optional first-join kit persisted once per player,
  an instant-saving `/kit edit <kit>` admin GUI, and `/kit create` inventory capture
  with full item meta (enchants, name, lore, unbreakable, custom model data,
  NBT/PDC, etc.). Kit properties live in `features/kits.yml` (legacy v1 files
  load unchanged; file ships commented docs and `kits: {}`); claim, cooldown and
  one-time state persists in the shared database `sparklee_kits` table, plus
  `sparklee_kits_first_join` for the first-join marker. See `docs/kits.md` for
  commands, permissions, config/menu schema, actions, display states, edit GUI,
  storage and old-config/old-table compatibility.
- `shop` (`/shop`, `/sell`, `/sellgui`, `/worth`): configurable chest-menu shops
  with bundled `blocks`, `food`, `farming`, `ores`, `redstone` and `tools`
  shops (generated under `plugins/SparkleeCore/shops/`), buy/sell caps,
  permissions, per-player GLOBAL/SHOP/ITEM BUY/SELL price modifiers stored in
  the shared database, a sell GUI with safe confirm/cancel/close handling and
  an async append-only transaction log. Needs the `economy` module; settings
  live in `features/shop.yml`. See `docs/shop.md` for commands, schema,
  modifiers, reload and threading behaviour.
- `rtp` (`/rtp`, alias `/wild`, `/rtp <destination>`, `/rtp reload`,
  `/adminrtp`): random teleport with a chest menu of destinations, direct
  destination teleports, configurable warmup with action-bar countdown,
  per-player per-destination cooldowns persisted in the shared database
  (`sparklee_rtp_cooldowns`), optional economy costs with refunds on cancel or
  failure, blocked worlds, and an admin chest menu that edits ranges, enables
  destinations and changes cooldowns with instant save. Landing-spot search is
  asynchronous and safe: chunks load through `getChunkAtAsync`, block scans run
  on the column's region thread, water/lava/fire/cactus/magma/powder snow/leaves
  and other unsafe blocks, blacklisted biomes (oceans by default) and the
  Nether roof are never chosen. Needs text and database services; economy is
  optional unless a destination has a cost. Settings live in
  `features/rtp.yml`. See `docs/rtp.md` for commands, schema, permissions and
  threading behaviour.

## Slice 1 scope

Walking skeleton plus the built-in module seam: platform detection, scheduler
facade, jar extension loader, probe extension, `/sparklee status`. No built-in
module implementations, economy / auction house / PlaceholderAPI / Vault
adapters, text or database services, and no NMS in this slice.
