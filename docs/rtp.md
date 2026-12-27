# RTP module

The built-in `rtp` module adds configurable random teleport destinations with
a chest menu (`/rtp`, alias `/wild`), direct destination teleports
(`/rtp <destination>`), an admin menu (`/adminrtp`) and `/rtp reload`. It needs
the shared `TextService` and `DatabaseService`. Economy is optional: when no
active economy provider is published by the `economy` module the module still
enables and skips costs, unless an enabled destination sets `cost` above zero,
in which case the feature fails with a clear missing-economy-provider message
while unrelated modules stay enabled.

> Live client GUI clicks and audible sounds are covered by fake-player unit
> tests and headless Paper/Folia smoke runs only. The smoke runs prove module
> wiring, generated files, command responses, reload, admin open and clean
> shutdown; click routing and sounds are verified through the fake-player
> tests in `RtpControllerTest` and `RtpListenerTest`, and the command/module
> wiring in `RtpCommandsTest` and `RtpModuleTest`.

## Commands and permissions

| Command | Permission | Default | What it does |
| --- | --- | --- | --- |
| `/rtp`, `/wild` | `sparklee.rtp.use` | true | Opens the chest menu of destinations. |
| `/rtp <destination>` | `sparklee.rtp.use` (plus optional per-destination permission) | true | Teleports to the destination directly. |
| `/rtp reload` | `sparklee.rtp.admin` | op | Reloads `features/rtp.yml`, `lang/rtp/*` and the safety rules atomically. Works from console and players. |
| `/adminrtp` | `sparklee.rtp.admin` | op | Opens the admin menu: destination list, then an edit screen to toggle destinations, change min/max radius and cooldown with instant save. |

Bypass permissions (all default `op`):

- `sparklee.rtp.bypass.cooldown` ignores cooldowns.
- `sparklee.rtp.bypass.warmup` skips the warmup countdown.
- `sparklee.rtp.bypass.cost` skips teleport costs.
- `sparklee.rtp.bypass.worlds` ignores `blocked-worlds`.

Each destination may also set a `permission`; players need both that node and
`sparklee.rtp.use`. In the admin edit screen left-click decreases (or turns the
toggle off) and right-click increases; fillers do nothing.

## Configuration

`features/rtp.yml` is generated with commented defaults; a missing file, an
empty file or a file holding only the core `enabled` toggle is replaced with
the full template, and older files keep their values with any missing
top-level section appended. Invalid YAML or values throw before the file is
written, which fails only the rtp module (or keeps the previous state on
reload).

- `settings`:
  - `default-cooldown-seconds` (300), `warmup-seconds` (5), `cancel-on-move`,
    `cancel-on-damage`, `move-tolerance` (0.5 blocks).
  - `search-attempts` (64) caps how many random columns are tried before the
    player gets a "no safe spot" message.
  - `default-min-radius` (100), `default-max-radius` (1500) for destinations
    that do not set their own.
  - `min-y` (-64), `max-y` (320): search bounds, clamped to the world build
    height. In Nether worlds the scan never goes above `nether-max-y` (127),
    keeping it below the bedrock roof.
  - `blocked-worlds`: players standing in these worlds cannot use RTP; a
    destination mapped to a blocked world is refused as disabled with an
    explanation. Empty by default.
  - `unsafe-materials` (water, lava, fire, soul fire, cactus, magma, powder
    snow, sweet berry bush, campfires and every leaves block including
    `PALE_OAK_LEAVES`), `blacklisted-biomes` (all ocean variants by default;
    `namespace:path` or just the path; `minecraft:` is assumed when missing).
  - `sounds` (`tick`, `cancel`, `teleport`, `error`, `click`): sound enum
    names; unknown or blank entries are silent.
  - `warmup-action-bar`: action bar shown each second of the warmup.
- `menu`: main `/rtp` title, size (27/36/45/54) and filler icon.
- `admin-menu`: list title/size/filler, edit title/size/filler, and the
  toggle/min-radius/max-radius/cooldown/back buttons (slot, material,
  disabled-material for toggle, name, lore, step).
- `destinations.<id>`: `display-name`, `world` (any loaded world), `enabled`,
  `slot`, optional `permission`, `min-radius`, `max-radius`, optional
  `center-x`/`center-z` pair (defaults to the world spawn), `cooldown-seconds`
  (-1 uses the global default, 0 disables), `warmup-seconds` (-1 uses the
  global default, 0 skips), `cost` (0 is free) and `icon` (material, name,
  lore).

Defaults ship `overworld` (`world`), `nether` (`world_nether`) and `end`
(`world_the_end`) at slots 11, 13 and 15 with `GRASS_BLOCK`, `NETHERRACK` and
`END_STONE` icons. Icon name and lore support `<destination>`, `<id>`,
`<world>`, `<min_radius>`, `<max_radius>`, `<range>`, `<cooldown>`,
`<cooldown_left>`, `<cooldown_seconds>`, `<status>`, `<cost>`, `<player>`; the admin edit screen
adds `<value>`, `<step>` and `<state>`.

`lang/rtp/en.yml` and `lang/rtp/pl.yml` are copied to
`plugins/SparkleeCore/lang/rtp/` on first use and never overwritten; every
message falls back to English when a key is missing in the active language.

## Behaviour and threading

Teleport flow: pre-checks (use permission, blocked world, destination enabled,
destination world not blocked, per-destination permission) -> cooldown lookup
(memory plus `sparklee_rtp_cooldowns` via the shared database) -> optional
economy charge -> warmup countdown on the player's entity thread (action bar
plus tick sound, cancelled on configured move/damage, quit or module disable,
always refunding a charged cost) -> landing search -> `teleportAsync` ->
success message, teleport sound, cost-charged message and cooldown persisted.
Only one attempt per player runs at a time, registered before the async
cooldown lookup so spamming cannot double-charge. A cooldown read failure sends
`cooldown-error` and does not charge or teleport. A cooldown write failure logs
a warning and the cooldown stays enforced in memory until restart. Failure and
cancellation refund a charge exactly once; a failed refund tells the player via
`cost.refund-failed`.

Landing search: each attempt picks a uniform random point in the annulus
between `min-radius` and `max-radius` around the destination center, loads the
chunk asynchronously with `World#getChunkAtAsync`, then runs
`SafetyInspector` on the column's region thread through the scheduler facade.
Blocks and biomes are read there only. A spot is safe when feet and head are
non-solid and not unsafe materials, the block below is solid and not unsafe,
the biome is not blacklisted, and the scan starts at the configured top (never
above `nether-max-y` in the Nether) while respecting the world's build height.
The scan stops after `search-attempts` and reports `search.failed`. Teleport
and entity operations run on the player's entity thread; only plain values and
copied locations cross threads.

Menus use a marker `RtpMenuHolder`: every click in a view whose top inventory
carries that holder is cancelled, only top-inventory clicks are routed,
drags are cancelled and closes are cleaned up.
Clicks, drags and closes in any other inventory are left alone. Movement and
damage listeners do nothing unless the player is actually in a warmup. Admin
edits write `features/rtp.yml` asynchronously (preserving unrelated keys and
comments), rebuild and validate the config and language bundle, then swap the
module state atomically and reopen the edit screen; a failed write or invalid
result keeps the old state and tells the admin why.

Cooldowns live in `sparklee_rtp_cooldowns`
(`database.table("rtp", "cooldowns")`, created automatically): columns
`player`, `destination`, `player_name`, `expires_at`. Storage is single-server
through the shared database service; there is no Redis or cross-server sync.

## Files

- Config: `plugins/SparkleeCore/features/rtp.yml`
- Language: `plugins/SparkleeCore/lang/rtp/en.yml`, `pl.yml`
- Cooldowns: shared database table `sparklee_rtp_cooldowns`
- Tests: `sparklee-core/src/test/java/dev/sparklee/core/module/modules/rtp/`
  (`RtpConfigTest`, `SafetyInspectorTest`, `RtpStoreTest`, `RtpControllerTest`,
  `RtpCommandsTest`, `RtpListenerTest`, `RtpModuleTest`)
- Smoke: `smoke-rig/smoke-rtp.py` (normal and `invalid-config` / `disabled`
  isolation modes)
