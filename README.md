# FunOrders

FunOrders is a Paper plugin for player-created item purchase orders. Buyers pre-fund the full order value through Vault; suppliers deliver items from their main hand through a confirmation inventory and receive payment through the same economy provider.

## Features

- Persistent SQLite order book with UUID player identities, delivery, transaction and refund-outbox records.
- Full upfront reservation, partial delivery, cancellation and expiry refunds.
- Inventory GUI built with standard Bukkit inventories for Java and Bedrock clients (Geyser/Floodgate), including guided chat input for creating orders.
- Configurable limits, prices, expiry, material filters and MiniMessage messages.
- Vault economy integration; no separate currency.

## Requirements

- Paper 26.4.1 and Java 25
- Vault and a Vault-compatible economy provider (FunEconomy)

## Installation

1. Build with `mvn -B clean verify`.
2. Copy `target/FunOrders.jar` into the server's `plugins` directory.
3. Install Vault and FunEconomy.
4. Restart the server and configure `plugins/FunOrders/config.yml`.

The database is stored at `plugins/FunOrders/orders.db` using SQLite WAL mode.

## Commands

| Command | Description |
|---|---|
| `/orders` | Open the order market |
| `/orders create <amount> <price-per-item>` | Create an order for the item in your main hand |
| `/orders own` | List your orders |\n| `/orders search <material>` | Find open orders for a material |
| `/orders cancel <id>` | Cancel an open order and refund its remaining reserve |
| `/orders reload` | Reload configuration and messages |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `funorders.use` | true | Open the market |
| `funorders.create` | true | Create orders |
| `funorders.admin` | op | Administrative access |
| `funorders.admin.reload` | op | Reload configuration |

## Vault

Vault is a soft dependency at runtime. A Vault-compatible provider is required for monetary operations. The plugin withdraws the full order budget at creation, then deposits payouts and refunds through Vault. Vault exposes double-based transactions rather than an idempotent transaction API, so no plugin can guarantee mathematically exactly-once settlement across a process crash between a successful Vault deposit and the SQLite state update. Refunds and supplier payouts use durable PENDING/PROCESSING/PAID states. A durable PROCESSING state prevents automatic replays after an ambiguous crash. Review server logs and the SQLite `deliveries` table after an economy-provider failure; do not retry a PROCESSING payout until the provider balance has been checked.

## Configuration

See `config.yml` for open-order limits, price bounds, maximum quantity, expiry, fees, material allow/deny lists, GUI title, and sounds. Messages use MiniMessage in `messages.yml`.

## Build

Java 25 and Maven are required:

```bash
mvn -B clean verify
```

The shaded output is `target/FunOrders.jar`.
