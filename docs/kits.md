# Kits module

The built-in `kits` module provides configurable item kits through a direct
command and multi-menu chest GUIs: per-kit permissions, cooldowns, one-time
claims, one-time requirements, PlaceholderAPI comparisons, prices through the
shared economy service, auto armor/offhand equipping, drop-on-full handling,
claim/error actions, per-state display items, a first-join kit, an edit GUI and
an admin create/edit/give/delete/reset/reload command set. It needs the shared
`TextService` and `DatabaseService`. Economy is optional for free kits; when a
kit has a positive `price` and no active provider is published by the `economy`
module, enabling or reloading fails with a clear missing-economy-provider reason
while unrelated modules stay up. A priced kit can also be denied at claim time
with `claim.no-economy` if the provider disappears after enable.

> Live client GUI clicks and audible sounds are covered by fake-player unit
> tests and headless Paper/Folia smoke runs only. The smoke runs prove module
> wiring, generated files, command responses, reload, failure isolation and
> clean shutdown; click routing, editing, requirements, actions, item delivery,
> cooldowns and first-join state are verified by the fake-player/SQLite tests
> listed under [Files and tests](#files-and-tests).

## Commands and permissions

| Command | Permission | Default | What it does |
| --- | --- | --- | --- |
| `/kits` | `sparklee.kits.use` | true | Opens the configured main kit menu (same as `/kit` with no arguments). |
| `/kit` | `sparklee.kits.use` | true | Opens the configured main kit menu. |
| `/kit <kit>` | `sparklee.kits.use` (plus optional per-kit permission) | true | Claims the kit directly when `settings.short-commands` is true (the default). |
| `/kit claim <kit>` | `sparklee.kits.use` (plus optional per-kit permission) | true | Claims a kit; always available even when short commands are off. |
| `/kit list` | `sparklee.kits.use` | true | Lists kits the player may claim with available/cooldown/already-claimed states. |
| `/kit preview <kit>` | `sparklee.kits.use` (plus optional per-kit permission) | true | Opens a read-only preview of the kit's items without claiming or charging. |
| `/kit help` | none | - | Lists player commands, plus admin commands when the sender has `sparklee.kits.admin`. |
| `/kit create <kit>` | `sparklee.kits.admin` | op | Saves the admin player's non-empty inventory stacks as a kit, overwriting an existing kit's items while keeping its properties. |
| `/kit edit <kit>` | `sparklee.kits.admin` | op | Opens the 6 x 9 edit GUI for the kit; every change saves immediately. |
| `/kit give <kit> <player>` | `sparklee.kits.admin` | op | Gives the kit to an online player, ignoring permission, cooldown, one-time state, requirements and price. Does not write claim/cooldown state. |
| `/kit delete <kit>` | `sparklee.kits.admin` | op | Deletes the kit from the live config and `features/kits.yml`. |
| `/kit reset <kit> <player>` | `sparklee.kits.admin` | op | Clears stored claim/cooldown rows for `player` (name or UUID) and kit. The historical order `/kit reset <player> <kit>` is also accepted. |
| `/kit preview <kit>` | as above | - | Read-only preview, also reachable from menus and via shift-click. |
| `/kit reload` | `sparklee.kits.admin` | op | Atomically reloads `features/kits.yml`, language bundles and the menus folder. |

Player-only responses for `/kits`, `/kit`, claim, preview and edit are sent to
console/command-block senders. `sparklee.kits.use` is the base permission;
each kit may add its own `permission` node (checked in addition to the base
permission). Admin commands use `sparklee.kits.admin` (op by default; `/kit
reset` reports its own "reset kit claims" denial message). `create` saves the
full serialized item data of each captured stack — enchantments, display name,
lore, unbreakable, custom model data, persistent-data/NBT and every other meta
value — under the item's `item:` section in `features/kits.yml`, so reloading
keeps the captured data. The captured kit's `icon` uses the first item's
material and other properties receive the configured `defaults`.

`/kit list` reports only kits the player has permission to claim. `give` still
respects inventory space / the kit's drop-on-full rule: items that do not fit
are dropped only when drop-on-full is effective, otherwise the give is denied
with a full-inventory message and nothing is lost or duplicated.

## Configuration

`features/kits.yml` is generated with a commented schema and `kits: {}`, so no
kit grants items until configured. Older v1 files (`kits`, optional `commands`,
`cooldown-seconds`, `one-time`, `permission`, `order`, `slot`) keep loading
unchanged; missing optional v2 properties receive the built-in or `defaults`
section values. Unknown keys and invalid values fail with a path-prefixed
reason; an invalid file is left untouched and fails only the kits module.

Top-level keys: `enabled` (owned by the core feature toggle), `kits`,
`settings`, `defaults`.

### `settings`

- `short-commands` (default `true`): whether `/kit <kit>` claims directly.
  `/kit claim <kit>` always works.
- `first-join-kit` (default `""`): kit id delivered once to first-time joining
  players; blank disables it.
- `drop-on-full` (default `false`): module fallback when neither the kit nor
  `defaults.drop-on-full` sets a value.
- `menus-folder` (default `kits`): folder under `plugins/SparkleeCore/`
  containing `*.yml` menu files.
- `main-menu` (default `main`): menu id opened by `/kit` and `/kits`.

### `defaults`

Applied to new kits created with `/kit create`, and to kits that omit the
optional key (or omit `actions.claim` / `actions.error` individually). Displays
from `defaults` are merged under a kit's own `display` entries.

- `cooldown-seconds` (default `0`; `0` = no cooldown)
- `one-time` (default `false`)
- `permission` (default `"sparklee.kits.<kit>"`; `<kit>` is replaced by the
  kit id; empty string means base `sparklee.kits.use` only)
- `auto-armor` (default `false`), `auto-offhand` (default `false`)
- `drop-on-full` (unset by default; a boolean here overrides
  `settings.drop-on-full` for kits without their own value)
- `price` (default `0.0`)
- `requirements`, `one-time-requirements` (default empty)
- `actions` (`claim` / `error`, default empty)
- `display` (per-state displays, default empty)

### `kits.<id>`

A kit id matches lowercase letters, digits, `_` and `-` (1–32 characters) and
must not be a reserved command word (`reset`, `list`, `claim`, `create`, `edit`,
`give`, `delete`, `preview`, `reload`, `help`). Required keys are `name`,
`icon` and a non-empty `items` list.

- `name`: display name (legacy/MiniMessage/hex/PlaceholderAPI text).
- `icon`: a material string or a section with `material`, optional `name` and
  `lore`. This is the fallback display when a display state has no override.
- `items`: list of item sections (see below).
- `commands`: legacy console commands run on claim with `<player>`, `<kit>`
  and `<kit_id>` placeholders (kept for v1 compatibility).
- `cooldown-seconds` (0–315360000; default from `defaults`), `one-time`
  (default from `defaults`), `permission` (default from `defaults`).
- `order` (integer, default `0`): lower values sort first in menus/lists.
- `slot` (0–53, optional): explicit slot in the legacy single-menu layout and
  for explicitly placed kit entries; paginated configured menus use
  `content-slots`.
- `category` (default `default`): category matched by menus' `kits.category`.
- `auto-armor`, `auto-offhand`, `drop-on-full` (optional override; `drop-on-full`
  left unset means inherit the defaults/settings fallback).
- `price` (non-negative number, default from `defaults`): charged through the
  shared economy service; can also be raised through price entries in
  `requirements`.
- `requirements`, `one-time-requirements`: list of comparison strings or
  sections. `one-time-requirements` forces every entry to be one-time.
- `actions`: `claim` and `error` action lists. If one key is omitted, only
  that key inherits from `defaults.actions`; an explicitly empty list disables
  that group for the kit.
- `display`: map of per-state display overrides keyed `default`,
  `no-permission`, `cooldown`, `one-time-claimed`, `one-time-requirements`.
  Each entry accepts `material`, optional `name`, `lore` and `status`.

### Item sections

Each entry in `items` supports:

- `material` (required), `amount` (1–64, default `1`)
- `name`, `lore` (optional display text)
- `enchantments`: map of vanilla enchantment key to level (for example
  `sharpness: 5`; unknown keys fail config validation)
- `damage` (non-negative durability damage for damageable items)
- `unbreakable` (boolean)
- `custom-model-data` (non-negative integer)
- `offhand` (boolean): marks the item for auto-offhand placement
- `item`: complete serialized `ItemStack` data captured by `/kit create`.
  Hand-written items omit this and use the declarative fields; captured items
  keep the declarative summary fields plus `item` for full metadata fidelity.

### Requirements

A requirement is `%placeholder% <operator> <value>` (for example
`%player_level% >= 10`), or a section with `expression` (or `placeholder`),
optional `operator` and `value`/`expected`, optional `one-time`,
`message`/`error` (custom deny text), and optional `type: placeholder`.
Supported operators are `>=`, `<=`, `>`, `<`, `==`, `!=` (and `=` normalized
to `==`). The left value is expanded through the shared text service's
PlaceholderAPI hook; comparisons are numeric when both sides parse as numbers,
otherwise equality/inequality compare text case-insensitively. Ordering
operators on non-numeric text fail, and an unresolved placeholder (no
PlaceholderAPI, unknown placeholder or empty expansion) never passes.
Requirements are checked on every claim. A requirement marked `one-time` is
skipped once the player has a stored claim row for the kit ("held" only until
the first claim); normal requirements are still checked on later claims.

A price requirement can be written as `price: 25` / `price 25` in the list or
as a section `{ type: price, amount: 25 }` (also `money`/`economy`). It adds to
the kit's effective price and is charged through the shared economy service.

### Claim and error actions

`actions.claim` runs after a successful delivery; `actions.error` runs when a
claim is denied (cooldown, one-time already claimed, missing permission,
requirements, price/no economy, full inventory, state changed, etc.). Both are
ordered lists of action sections with a `type`:

- `console` / `player`: `command` (a leading `/` is stripped), run as console
  or as the claiming player.
- `message`: `text`, sent with MiniMessage/legacy/hex and PlaceholderAPI.
- `sound`: `sound` (Bukkit enum name or sound key), optional `volume`
  (0–10, default 1) and `pitch` (0.5–2, default 1).
- `title`: `title` and optional `subtitle`.
- `actionbar`: `text`.

Text actions and sound/title/action bar effects run on the player's entity
thread; command placeholders are literal `<player>` (or `%player%`), `<kit>`
(plain kit name, or `%kit%`) and `<kit_id>` (or `%kit_id%`). Text actions also
expand PlaceholderAPI through the shared text service. A failing action is
logged and does not abort the remaining actions or the claim.

### Displays and states

A kit entry rendered in a menu uses one of five states, selected in this order:

1. `NO_PERMISSION`: the player lacks `sparklee.kits.use` or the kit's
   `permission`.
2. `ONE_TIME_CLAIMED`: the kit is one-time and the player has a stored claim.
3. `COOLDOWN`: the player has a stored claim within the kit's cooldown.
4. `ONE_TIME_REQUIREMENTS`: requirements are unmet and the kit is one-time or
   has at least one one-time requirement.
5. `DEFAULT`.

The selected state's display entry overrides the default display; a state with
no entry falls back to the `default` entry, then to the kit `icon`. A display
has `material`, optional `name`, optional `lore` lines and an optional
`status` line. Missing status falls back to the language bundle's status for
that state (`gui.status-available`, `gui.status-no-permission`,
`gui.status-cooldown`, `gui.status-claimed`, `gui.status-requirements`), and the
default state adds the click-to-claim hint. Display text supports
MiniMessage, legacy `&`/`§` codes, `&#RRGGBB` hex, PlaceholderAPI and the
placeholders `<kit>` (plain name), `<kit_id>`, `<player>`, `<time>`/`<cooldown>`
(formatted remaining time), `<state>` (state key) and `<requirements>`.

## Menus

Menu files live in `settings.menus-folder` under the plugin data folder
(`plugins/SparkleeCore/kits/` by default). On first enable, a missing folder or
missing main menu generates the folder and a commented `main.yml` with a 54-slot
paged kit layout and previous/next buttons. Every `*.yml` in the folder is one
menu; extra menus can be category views or static-button targets. Reload
re-reads the folder, so new/edited menus take effect after `/kit reload`.
Invalid menu files fail only the kits module on enable (no tables or claims are
created) and preserve the previous menus/live state on reload.

Top-level menu keys:

- `title` (required): supports MiniMessage/legacy/hex/PlaceholderAPI and
  `<page>`, `<pages>`, `<menu>`, `<player>` (1-based page in title/buttons).
- `size` (9, 18, 27, 36, 45 or 54; default 54).
- `filler`: optional material string or section (`material`, optional `name`,
  `lore`) filling every slot not otherwise rendered.
- `content-slots`: list of slots (0 to size-1) used for the paginated kit list.
  Alternatively `kits.slots`; the two cannot both be set.
- `kits.category`: kit category filter; blank/omitted, `all` or `*` includes all
  kits, otherwise only kits whose `category` matches (case-insensitive). A menu
  with a `kits` section and neither `content-slots` nor `kits.slots` uses the
  whole chest as the paginated kit area.
- `items`: static buttons and explicit kit entries.

`items` entries are sections. Static buttons need `slot` and `material`
(optional `name`, `lore`, optional `permission`); a `kit: <id>` entry renders
that kit using the player's current state and must not set `material`/`name`/
`lore`, and may omit `slot` to participate in the paginated list in item order.
An explicit `kit` slot is not repeated in the paginated list. `action` selects
one of:

| Action | What it does |
| --- | --- |
| `kit` / `kit-item` | Claim the referenced kit on left-click (default for `kit:` entries). |
| `claim` / `claim-kit` | Claim the referenced kit. |
| `preview` / `preview-kit` | Open a read-only preview of the referenced kit. |
| `open-menu` / `menu` | Open `menu: <id>` (validated cross-reference); page resets to 0. |
| `prev-page`, `previous-page`, `prev` | Move to the previous page (clamped). |
| `next-page`, `next-page`, `next` | Move to the next page (clamped). |
| `page` / `open-page` | Open `page: <number>` (0-based; out of range clamps), optionally in `menu`. |
| `run-command` / `command` / `run` | Run each string in `commands` (leading `/` stripped) as `player` or `console` per `run-as`. |
| `close` | Close the menu. |
| `none` / `static` | Informational button only. |

Button/title text supports MiniMessage/legacy/hex/PlaceholderAPI and
`<page>`, `<pages>`, `<menu>`, `<player>`; command strings additionally replace
`<player>`, `<kit>`, `<kit_id>`, `<menu>`, `<page>`, `<pages>`. Buttons with a
`permission` node are hidden (and the slot falls back to the filler) when the
player lacks it. Unknown menu keys, duplicate/unknown ids, bad references and
bad sizes/actions fail with a file-path-prefixed error.

Every click in a top inventory held by a kits menu, preview or edit GUI is
cancelled, including player-inventory clicks inside those views; drags are
cancelled. Only a top-inventory click on a rendered slot is routed. A normal
click claims/activates the configured action; shift-click on a kit/preview/claim
item opens the read-only preview without claiming or charging. Preview clicks
and drags are cancelled and never mutate items or claim state. Foreign
inventories are untouched.

## Edit GUI

`/kit edit <kit>` opens a 54-slot GUI. Boolean and cycle buttons save
immediately (atomically to disk, then live config refresh and reopen); text
buttons close the GUI and open a chat prompt. Any pending prompt captures the
player's next chat message (cancelled from public chat), `cancel` aborts and
reopens the kit, and quitting clears the prompt. Saving failure reports
`Could not save kit <kit>: <reason>`, leaves the old live state and config file
unchanged and reopens the previous kit.

| Slot | Property | Input behavior |
| --- | --- | --- |
| 10 | `name` | Chat: non-blank kit name (formatting allowed). |
| 11 | `cooldown` | Chat: whole seconds, 0–315360000. |
| 12 | `permission` | Chat: permission node; empty, `-` or `none` clears it. |
| 13 | `one-time` | Toggle, instant save. |
| 14 | `auto-armor` | Toggle, instant save. |
| 15 | `auto-offhand` | Toggle, instant save. |
| 19 | `drop-on-full` | Cycle `false` → `inherit` → `true` → `false`, instant save. |
| 20 | `price` | Chat: non-negative number; fails if no economy provider and price > 0 (checked by the shared save gate). |
| 21 | `requirements` | Chat: `;`-separated comparisons for non-one-time requirements (preserves one-time requirements); empty/`-`/`none` clears this group. |
| 22 | `one-time-requirements` | Chat: `;`-separated comparisons forced one-time (preserves normal requirements); empty/`-`/`none` clears this group. |
| 23 | `claim-actions` | Chat: `;`-separated `<type> <value>` entries, e.g. `message &aHi <player>; console give <player> stone 1`; empty/`-`/`none` clears. |
| 24 | `error-actions` | Same syntax; e.g. `sound ENTITY_VILLAGER_NO; actionbar &cNo <kit>`. |
| 28–32 | displays `default`, `no-permission`, `cooldown`, `one-time-claimed`, `one-time-requirements` | Chat: `MATERIAL | name | status | lore1; lore2` (`-` leaves name/status/lore empty; 2–4 `|` fields). |
| 49 | `close` | Close the editor without changing anything. |

Action chat input accepts `console`, `player`, `message`, `sound` (with
optional volume and pitch), `title` (optional `| subtitle`) and `actionbar`.
Display material/name/status/lore and requirement parsing mirror the config
schema; editing a display replaces that state's display entry.

## Behaviour and data

Claim flow: use permission and per-kit permission -> kit lookup -> configured
requirements (one-time requirements skipped only when a stored claim row exists)
-> one-time check -> cooldown check -> price charge through the shared economy
service (positive-price kits without a provider deny with `claim.no-economy`;
failed withdraw denies with `claim.payment-failed`; no claim state is recorded
and no items are delivered) -> serialized per-player/per-kit claim attempt
(conditional database write, so concurrent clicks cannot double-claim) ->
entity-thread delivery plan -> atomic apply. The claim row is reverted (previous
timestamp restored or fresh row deleted) if delivery fails, and any charged
price is refunded; a failed refund is logged and reported with the failure
message. Claim/error actions run on the entity thread after the outcome.

Inventory delivery is planned before touching the player: auto-armor places
armor pieces into free matching empty equipment slots (helmet, chestplate or
elytra in the chest slot, leggings, boots); auto-offhand places items marked
`offhand: true` into a free offhand slot. Equipped pieces are removed from the
remaining list; everything else goes through `KitInventoryUtil`. If all
remaining items fit, the kit is delivered. If they do not fit and drop-on-full
is effective for the kit (per-kit override, else `defaults.drop-on-full`, else
`settings.drop-on-full`), fitting items go to inventory and leftovers are
added/dropped at the player's feet; a drop failure restores inventory and
equipment and removes already-dropped stacks. With drop-on-full disabled, a full
inventory deny leaves the original inventory untouched. Either path guarantees
no loss and no duplication.

Cooldown and one-time state is stored per player/kit in `sparklee_kits`
through the shared `DatabaseService` (`database.table("kits")`, SQLite by
default; MySQL/MariaDB use the same plain storage, no Redis or cross-server
cache). The historical v1 schema is preserved: columns `player`,
`player_name`, `kit`, `claimed_at`, primary key `(player, kit)`. A kit with
`cooldown-seconds: 0` keeps a claim row for one-time/list state but has no
cooldown. Cooldown formatting uses compact `d`/`h`/`m`/`s` components and is
covered by unit tests.

First join: when `settings.first-join-kit` names an existing kit, the
`PlayerJoinEvent` listener checks `player.hasPlayedBefore()` (only never-joined
players), writes a marker row to `sparklee_kits_first_join`
(`database.table("kits", "first_join")`, primary key `player`) before delivery,
and delivers the kit once using the same atomic delivery/actions path as a
claim. Concurrent joins or a repeated event see the existing marker and skip;
a failed delivery removes the fresh marker so a later join can retry. Returning
players are skipped without writing a marker.

Reload builds candidate config, language bundle (`TextService`), item factory,
menus and validation before swapping; on success it installs fresh service/GUI/
editor/admin/commands/listeners, deactivates the previous service and reopens
menus on next use. On any failure (invalid config, menu, economy gate, item
builder, text) it reports `reload.failed` and leaves the previous config,
service, menus and language active; the file on disk is not rewritten. On
disable the service is deactivated, listeners are unregistered and command
executors are released. All module enable/reload/claim storage uses the shared
scheduler and database async pool; entity-facing work hops to the player's
entity thread.

## Compatibility and migration

- Existing `features/kits.yml` files with v1 keys load unchanged; adding v2
  keys is optional and defaults fill missing settings/defaults. Invalid files
  (including unknown v2 keys) are rejected untouched.
- Existing `sparklee_kits` rows keep working with the same table and columns;
  no schema migration is needed. The first-join marker uses the new
  `sparklee_kits_first_join` table created alongside it.
- `/kit reset` accepts both `<kit> <player>` and the old `<player> <kit>`
  order; legacy `commands` and the old single-menu `/kits` path remain
  available alongside configured multi-menus. `/kits` keeps usage `/kits` and
  permission `sparklee.kits.use`; kits remains registered as the third built-in
  module after `auctionhouse`.

## Files and tests

- Config: `plugins/SparkleeCore/features/kits.yml`
- Menus: `plugins/SparkleeCore/kits/*.yml` (`settings.menus-folder`)
- Language: `plugins/SparkleeCore/lang/kits/en.yml`, `pl.yml`
- Tables: shared database `sparklee_kits` and `sparklee_kits_first_join`
- Unit tests: `sparklee-core/src/test/java/dev/sparklee/core/module/modules/kits/`
  — `KitsConfigTest`, `KitStoreTest`, `KitsServiceTest`,
  `KitsCommandsAndGuiTest`, `KitsMessagesTest`, `KitsModuleTest` (v1/legacy
  coverage) plus `KitsV2ConfigTest`, `KitsV2ServiceTest`,
  `KitsV2MenuGuiTest`, `KitsV2AdminTest`, `KitsV2ListenerTest`,
  `KitsV2ModuleTest` (v2 coverage, including full item meta capture, edit GUI
  persistence/failure, display states, multi-menu routing, requirements,
  actions, auto-equip, no-loss/no-dupe paths, preview, first join, give/reset/
  delete/reload and SQLite restart).
- Smoke: `smoke-rig/smoke-kits.py` — modes `normal`, `invalid-config` and
  `economy-gated` on Paper 26.1.2-74 and Folia 26.1.2-8.
