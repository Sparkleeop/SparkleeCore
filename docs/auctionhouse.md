# Auction House

SparkleeCore's built-in `auctionhouse` module provides a direct-buyout auction
house for Paper and Folia. It is disabled/enabled like every other built-in
feature and is single-server only. Its state is stored through the database
service: SQLite is the default, while MySQL/MariaDB are supported as ordinary
standalone storage without cross-server coordination.

## Enable

1. Enable and configure the `economy` feature first. The auction house needs an
   active economy provider for its default `shared` currency (SparkleeEconomy
   on all platforms, or Vault on Paper / VaultUnlocked on Folia when that
   provider is selected).
2. Enable `auctionhouse`. On first start the module appends every new setting
   with defaults/comments to `features/auctionhouse.yml` and bundled messages
   to `lang/auctionhouse/<locale>.yml`.

Existing v1 keys (`max-price`, `max-listings-per-player`,
`listing-fee-percent`, `listing-fee-flat`, `duration-hours`) keep their names,
defaults and behaviour. Existing `sparklee_auctionhouse_*` tables are upgraded
in place: new listing columns are added with safe defaults (`currency_id =
money`, `tax = 0`, `category = other`) and existing listings, claims and
payouts remain usable. Fresh tables do not create any lease columns; databases
upgraded from older versions that still carry unused lease columns continue to
work unchanged.

`sync.sweep-seconds` (default `60`) is the only sweep timing setting. Older
configs that still contain removed multi-server sync keys load without error
and those keys are ignored; freshly written defaults contain only
`sync.sweep-seconds`.

## Commands and permissions

The main command is `/auctionhouse`, alias `/ah`.

| Command | Permission | What it does |
| --- | --- | --- |
| `/ah` or `/ah browse` | `sparklee.auctionhouse.use` | Open the paginated browse GUI |
| `/ah sell <price> [currency]` | `sparklee.auctionhouse.use` | List the item in your main hand; prices accept `100k`, `1.5m`, `1b` |
| `/ah claims` | `sparklee.auctionhouse.use` | Deliver waiting item claims, queued payments and notifications |
| `/ah search [text]` | `sparklee.auctionhouse.use` | Browse with a smart search, or open the chat search prompt |
| `/ah sort <newest\|oldest\|price_low\|price_high\|rarity>` | `sparklee.auctionhouse.use` | Browse with the chosen sort |
| `/ah category <id>` | `sparklee.auctionhouse.use` | Browse a configured category |
| `/ah currency <id\|all>` | `sparklee.auctionhouse.use` | Filter browse by currency |
| `/ah myitems` | `sparklee.auctionhouse.use` | Cancel/manage your active listings |
| `/ah stats` | `sparklee.auctionhouse.stats` | Per-player stats by currency |
| `/ah history` | `sparklee.auctionhouse.history` | Sold history where you were seller or buyer |
| `/ah logs` | `sparklee.auctionhouse.logs` | Your action log; staff with `sparklee.auctionhouse.admin` see all |
| `/ah archive` | `sparklee.auctionhouse.admin` | Deleted/expired snapshots with recovery |
| `/ah admin [list\|cancel <id>\|delete <id>]` | `sparklee.auctionhouse.admin` | Staff listing tools |
| `/ah recover <id>` | `sparklee.auctionhouse.admin` | Recover an archived/deleted/sold item into the owner's claims |

Listing limits are permission based: the base limit is
`max-listings-per-player`; any permission
`sparklee.auctionhouse.limit.<name>` listed under `listing-limits` can raise a
player's effective limit. `global-max-listings` caps active listings server
wide (`0` disables the global cap).

## GUI

- **Browse**: listings with price/currency/seller/time, previous/next page,
  category selector, sort selector, currency filter, claims, "my items" and
  a "more" menu.
- **Purchase/cancel confirmation**: buy and cancel happen on a confirmation
  screen, never from a single raw click.
- **More/search**: chat, virtual sign and anvil search; stats, history, logs,
  archive/admin and sell prompts. Search matches seller name, material, item
  display name, lore and enchantments. Category and currency filters combine
  with search and sort.
- **My items / claims / stats / history / logs / archive / admin**: dedicated
  screens rendered from menu state. Archive/admin entries can be recovered.
- **Container preview**: right-clicking a listing with shulker/container
  contents opens a read-only preview inventory.
- **Configurable icons**: every icon under `gui.icons` can be a vanilla
  material string or a map with `material`, `material` + `texture` (base64
  skin texture) or `material` + `owner` (player name). Player-head skins are
  applied through the profile API without any resource pack.

## Currencies, fees and taxes

`currencies` defines enabled currencies. Each currency has its own `backend`,
`display-name`, `symbol`, `decimals`, `max-price`, `duration-hours`,
`listing-fee-percent`, `listing-fee-flat`, `tax-percent` and
`starting-balance` (for the built-in ledger). `default-currency` selects the
first currency shown and the fallback for rows created by v1.

| Backend | Behaviour |
| --- | --- |
| `shared` | Uses the active economy provider (`sparklee` or the selected Vault provider). |
| `sparklee` | Built-in atomic database wallet per `(uuid, currency_id)` in `sparklee_economy_currencies`. Withdrawals are conditional and can never go negative. |
| `vault` / `vaultunlocked` | Available only when that exact provider is active. |
| `placeholder` | Reported **unavailable** with a clear reason: PlaceholderAPI exposes read-only placeholders and has no atomic debit/credit API. |

A currency that is configured but unavailable stays visible with its reason
and cannot be used for a purchase or listing. Listing fees are charged in the
listing's currency before the item leaves the hand. Sale tax is deducted from
the seller's proceeds. Failed deliveries refund the buyer (immediately or via
a queued payout) and restore the listing.

## Safety, persistence and single-server operation

- **Atomic purchase**: a conditional `ACTIVE -> RESERVED -> PAID -> SOLD`
  state machine and conditional claim updates decide purchase and cancellation
  races in the database.
- **No lost items on failed delivery**: an item that cannot fit is not
  charged/delivered; a failed delivery refunds and restores the listing.
  Cancelled/expired/broken listings create a claim plus a recovery snapshot.
- **Queued payouts**: seller proceeds, fee refunds and buyer refunds stay in
  `sparklee_auctionhouse_payouts` if a deposit fails and are paid on the next
  sweep/claims. They are per-currency. A payout is marked settled before its
  row is removed, so a failed delete cannot pay it twice; a deposit whose
  settlement and compensation both fail is quarantined and hidden.
- **Exactly-once local claims/payouts**: each service instance guards an
  in-flight claim or payout so concurrent `/ah claims`, joins and sweeps cannot
  deliver the same row twice. Delivered claims write their durable settled
  marker before the claim row is removed, and failed row deletion rolls the
  granted item back. If the item cannot be rolled back, the row is quarantined
  (state `2`) and hidden from owner queries and claim reconciliation.
  Delivered claims also remove their recovery snapshots so they cannot be
  recovered a second time.
- **Local startup recovery and sweep**: on enabling, the module repairs
  unfinished `PENDING`/`RESERVED`/`PAID` rows left by a previous run of this
  server (refunding/claiming as appropriate). On SQLite or standalone
  MySQL/MariaDB, `sync.sweep-seconds` drives listing expiry, claim
  reconciliation, settled payout cleanup and online delivery. The module is
  single-server only: sharing one database between multiple live servers is not
  supported, and there is no database polling or lease coordination.
- **Notifications**: purchase, expiry, deletion and recovery notifications
  are queued in `sparklee_auctionhouse_notifications` and delivered on the
  player's next `/ah claims`, join or sweep.

Schema version metadata lives in `sparklee_auctionhouse_schema` (version `2`).
New tables: `sparklee_auctionhouse_archive`, `sparklee_auctionhouse_logs`,
`sparklee_auctionhouse_stats`, `sparklee_auctionhouse_notifications`.

## Webhooks, announcements and formatting

- Discord webhook posts for new listings and purchases are **off by default**
  and run asynchronously through the scheduler's async pool. The webhook URL
  is kept in memory only and is never logged; HTTP failures log the status
  code/exception type without the URL.
- Action-bar announcements are throttled (global interval) and are sent in a
  global scheduler task, safe on Paper and Folia. Disable
  `announcements.action-bar.enabled` or set a longer `throttle-seconds`.
- `formatting.abbreviate-numbers` renders large amounts as `k/m/b/t` above
  `abbreviate-threshold`; validation/limits use exact amounts.

## Deliberate scope limits

- Single-server only: sharing the database between multiple live servers is
  unsupported. SQLite is the default store and MySQL/MariaDB are ordinary
  standalone storage; no leases, cross-server polling, Redis, RabbitMQ or
  proxy messaging are used or required.
- Third-party auction data importers are not included.
- PlaceholderAPI-backed currencies are shown as unavailable because they
  cannot guarantee atomic debit/credit.
- Real in-game client GUI interaction (chat/sign/anvil input, inventory
  clicking) is exercised by unit tests with fake players and verified on a
  real Paper/Folia server only via startup/module/economy-failure smoke; it is
  not driven by a live game client in CI.
