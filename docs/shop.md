# Shop module

The built-in `shop` module adds configurable chest-menu shops, item selling,
sell storage GUI, `/worth` valuation, price modifiers and an append-only
transaction log. It needs the shared `TextService`, `DatabaseService` and an
active economy provider published by the `economy` module; when no provider is
active, the shop feature fails with a clear missing-economy message and the
unrelated modules stay enabled.

> Live client GUI clicks are covered by fake-player unit tests and headless
> Paper/Folia smoke runs only. The smoke runs prove module wiring, generated
> files, commands, status, reload and clean shutdown; click-by-click behavior
> (cursor, shift-click, drags, double-clicks and deposits) is verified through
> the fake-player controller/listener tests in `ShopControllerTest` and
> `ShopCommandsTest`.

## Commands and permissions

All permissions use the `sparklee.shop` prefix.

| Command | Permission | Default | What it does |
| --- | --- | --- | --- |
| `/shop` (aliases `/shops`, `/shopgui`) | `sparklee.shop.use` | true | Opens the main shop menu. |
| `/shop <shop-id>` | `sparklee.shop.use` | true | Opens a configured shop directly. |
| `/shop <player> [shop-id]` | `sparklee.shop.others` (plus shop permissions for the target) | op | Opens the main menu or a shop for another online player. |
| `/shop help` | none | - | Lists the shop commands in chat. |
| `/shop worth` | `sparklee.shop.worth` | true | Shows the sell value of the held stack. |
| `/shop check` | `sparklee.shop.check` | true | Shows base/adjusted buy and sell prices for the held item. |
| `/shop reload` | `sparklee.shop.reload` | op | Reloads `features/shop.yml`, `lang/shop/*` and `shops/*.yml` atomically. |
| `/shop addmodifier ...` | `sparklee.shop.modifiers` | op | Sets a GLOBAL/SHOP/ITEM BUY/SELL/BOTH price multiplier. |
| `/shop resetmodifier ...` | `sparklee.shop.modifiers` | op | Removes matching modifiers (mode omitted removes all modes). |
| `/shop checkmodifiers <player>` | `sparklee.shop.modifiers` | op | Lists a player's modifiers. |
| `/sell hand [quantity\|all]` | `sparklee.shop.sell` | true | Sells the held stack; quantity defaults to `all`. |
| `/sell handall` | `sparklee.shop.sell` | true | Sells the whole held stack. |
| `/sell all` | `sparklee.shop.sell` | true | Sells every sellable item in storage. |
| `/sellgui` | `sparklee.shop.sellgui` | true | Opens the sell storage GUI. |
| `/worth [hand]` | `sparklee.shop.worth` | true | Opens the worth overview menu or values the held stack. |

`sparklee.shop.bypass` (op) ignores `disabled-worlds` and `disabled-gamemodes`
restrictions. Shop files can also require a `permission` for the whole shop or
for individual items.

## Configuration

`features/shop.yml` is generated with commented defaults; missing top-level
sections are appended for older configs. Key settings:

- `default-shop` (default `blocks`), `shops-folder` (default `shops`).
- `disabled-worlds`, `disabled-gamemodes`: case-normalized world/gamemode names
  blocked for use unless the player has `sparklee.shop.bypass`.
- `confirmations.purchases` / `confirmations.sales`: whether preset clicks in
  the amount menu execute immediately or wait for the confirm button.
- `sounds.buy` / `sell` / `error`: sound enum names; unknown names are silent.
- `main-menu`: title, size, layout rows, filler and paging/back/close icons.
- `shop-menu.size`, `amount-menu` (title, slots/icons, preset bundles),
  `sell` (rows, confirm slot/icon, auto-sell-on-close), `worth` (title, size,
  filler), `transaction-log` (enabled, path, line format), `number-format`
  (decimals, abbreviations).

Shops live in `plugins/SparkleeCore/shops/<id>.yml`. When the folder is missing
or contains no `.yml` files, six bundled default shops are generated:
`blocks` (2 pages, 28 items), `food` (20), `farming` (20), `ores` (18),
`redstone` (20) and `tools` (18). Reload re-reads the folder, so edits and new
files take effect after `/shop reload`.

### Shop file schema

Top-level keys: `id`, `title`, `icon`, `slot`, `size` (27/36/45/54),
`permission`, `disabled-worlds`, `disabled-gamemodes`, `layout`, `filler`,
`items`. Unknown keys and invalid values fail strictly with the shop/key name.

Each item supports: `id`, `page`, `slot`, `display`, `product`, `buy-price`,
`sell-price`, `permission`, `commands`, `buy-cap`, `sell-cap`. `display` and
`product` are item specs (`material`, `amount`, optional `name`, `lore`,
`enchantments`, `damage`, `unbreakable`, `custom-model-data`, `color`); one of
`display`/`product` may be omitted and is derived from the other. Layout
characters place shops/items (`I`), fillers (`F`), previous/next/back/close
(`P`/`N`/`B`/`C`); item `slot` values override generated item slots. Prices
accept plain numbers or abbreviations such as `1k`, `2m`, with per-unit prices
rounded to the configured decimals.

## Price modifiers

Modifiers are stored per player in `sparklee_shop_modifiers` through the
shared `DatabaseService` (SQLite by default; MySQL/MariaDB use plain storage
only — there is no multi-server synchronization or cache invalidation). The
multiplier is applied to the unit price before totals are calculated.
Precedence is item > shop > global; a mode omitted in commands means `BOTH`.
`resetmodifier` with an omitted mode removes matching rows for all modes.

```
/shop addmodifier global <player> <multiplier> [buy|sell]
/shop addmodifier shop <player> <shop> <multiplier> [buy|sell]
/shop addmodifier item <player> <shop> <item> <multiplier> [buy|sell]
/shop resetmodifier global <player> [buy|sell]
/shop resetmodifier shop <player> <shop> [buy|sell]
/shop resetmodifier item <player> <shop> <item> [buy|sell]
/shop checkmodifiers <player>
```

## Selling and the sell GUI

`/sell hand` sells the held stack (`all` default), `/sell hand <quantity>`
sells part of it, `/sell handall` sells the whole stack and `/sell all` sells
every matching storage item, leaving unsellable stacks untouched. `/sellgui`
opens a storage menu with confirm/cancel buttons. Storage slots can be clicked
with the cursor, shift-clicked back, filled by shift-clicking player inventory
items, and dragged/double-clicked safely (all vanilla actions are cancelled and
handled manually on the entity thread). Confirm, cancel, close and quit return
unsellable items or restore everything on deposit failure; auto-sell-on-close
can sell storage on close. `/worth` and `/worth hand` show values without
mutating items; `/shop check` shows base and modified buy/sell prices.

## Transaction log, threading and failures

Completed buys and sells append to `logs/shop-transactions.log` (configurable
path/format) asynchronously through the scheduler; log scheduling or write
failures are logged and never break a transaction. All live inventory/player
changes run on entity/global tasks, blocking file and database work runs async,
and scheduler use is Folia-safe. On reload, `features/shop.yml`, language
bundles (a fresh `TextService`) and shop files are parsed into a candidate
state and swapped atomically; any failure keeps the previous state active and
reports the reason.

## Tests and smoke evidence

Unit tests cover config defaults/validation, bundled shops, loader/paging and
layouts, number parsing/formatting, modifiers/DB storage, transaction logging,
buy/sell accounting with a fake economy (insufficient funds, full inventory,
refund, deposit-failure restore), `/sell` and `/sellgui` flows, worth/check,
permissions/restrictions, reload success/failure, log writes, module enable,
missing services/profile and plugin wiring. `smoke-rig` drives real Paper
26.1.2-74 and Folia 26.1.2-8 servers to verify all built-in modules enable,
default files are generated, `/shop help`, `sparklee status`, `/shop reload`,
a forced economy failure (shop fails with a clear provider detail while
unrelated modules stay enabled), zero thread errors and clean shutdown.
