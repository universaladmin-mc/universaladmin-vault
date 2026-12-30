<img src="assets/icon.png" alt="UniversalAdmin Vault" width="96" align="right">

# UniversalAdmin Vault

[![Build](https://github.com/universaladmin-mc/universaladmin-vault/actions/workflows/build.yml/badge.svg)](https://github.com/universaladmin-mc/universaladmin-vault/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/universaladmin-mc/universaladmin-vault?label=release)](https://github.com/universaladmin-mc/universaladmin-vault/releases/latest)

A player's money and group from
[Vault](https://www.spigotmc.org/resources/vault.34315/) on their profile in
UniversalAdmin, and an answer to "who gave them that much money, and why?".

An official extension for
[UniversalAdmin](https://github.com/universaladmin-mc/UniversalAdmin), the free
all-in-one admin plugin for Paper.

## What it does

- **On the profile:** balance, group and prefix of a player, online or not,
  from whatever economy and permission plugin works with Vault. If there is
  none, or it does not answer, the profile says so.
- **Give, take and set money:** from the menu or with a command, each with a
  permission of its own. Large amounts are asked about first, nobody ends up
  below zero, and staff only reach players their rank lets them.
- **In the audit log:** who, how much, why, and the balance before and after.
  The player's money page lists the last changes by staff.

## Requirements

| | Supported versions |
|---|---|
| Paper | 1.21.7 - 1.21.11, 26.1.1 - 26.4.1 |
| Java | the one your Paper version needs (21 or newer) |
| UniversalAdmin | 2.3 or newer |
| Vault | 1.7 or newer |
| Economy plugin | any that works with Vault, e.g. EssentialsX |
| Permission plugin | any that works with Vault and has groups, e.g. LuckPerms; not required |

Vault itself keeps no money and no groups. It only passes on what other plugins
know.

Tried on Paper 1.21.7, 1.21.11 and 26.4.1 with Vault 1.7.3 and EssentialsX
2.22.1. LuckPerms, other economy plugins and VaultUnlocked are not tested.
Purpur is built on Paper and can run it, too, but is not tested either. Spigot,
CraftBukkit and Folia are not supported.

## Installation

1. Put `universaladmin-vault-<version>.jar` from the
   [releases](https://github.com/universaladmin-mc/universaladmin-vault/releases)
   next to UniversalAdmin, Vault and your economy plugin into `plugins/`.
2. Restart the server. `/admin modules` lists the extension.

There is nothing to set up. UniversalAdmin looks for new versions of the
extension along with its own.

## Menu

**Money & group** on a player's profile (`/admin` → **Players**) shows the
balance, the group and the prefix. A click opens the money page: the same at a
glance, buttons to give, take and set money, and the last changes by staff with
their reasons. That last row is for those who may read the audit log.

## Commands

| Command | What it does |
|---|---|
| `/admin money <player>` | Opens the money page; in the console it prints balance, group and prefix |
| `/admin money <player> give <amount> [reason]` | Adds to the balance |
| `/admin money <player> take <amount> [reason]` | Subtracts from it |
| `/admin money <player> set <amount> [reason]` | Makes it this amount |

`/admin balance` and `/admin eco` do the same. `/money` and `/eco` stay with
your economy plugin. A large amount needs `confirm` as the last word.

Amounts are plain digits with a point or a comma before the decimals: `1250`,
`12.50`, `12,50`. `1.000` and `1,000` are refused rather than guessed: half of
the world reads a thousand there, the other half a one. `10 000` is refused as
well, and with it a reason that starts with three digits right behind a short
amount: write `give 5 for 100 kills` instead of `give 5 100 kills`. The largest
amount is just below 1,000,000,000,000,000 - Vault passes on numbers that cannot
tell one cent from the next beyond that.

## Permissions

| Permission | Default | Allows |
|---|---|---|
| `universaladmin.vault.view` | operators, and everybody with `universaladmin.players.view` | Seeing balance, group and prefix |
| `universaladmin.vault.give` | operators | Giving money |
| `universaladmin.vault.take` | operators | Taking money |
| `universaladmin.vault.set` | operators | Setting a balance |

Whoever may open player profiles sees the balance there; UniversalAdmin's staff
ranks all can. To hide it from somebody, set `universaladmin.vault.view` to
`false` for them. The last three include the first.

With UniversalAdmin 2.6 or newer the
[staff ranks](https://universaladmin-mc.github.io/UniversalAdmin/user/team/#in-the-extensions)
bring them along, but only owners change a balance. On an updated server that
starts once `ranks.rights-version` is `"2.6"`. Before that, give them out with
your permission plugin.

## Settings

In `/admin` → **Settings** → **vault**, or under `vault:` in UniversalAdmin's
`config.yml`. They count at once.

| Setting | Default | Meaning |
|---|---|---|
| `vault.confirm-above` | `10000` | Ask before more money than this is given, taken or set at once; `0`: never ask |
| `vault.require-reason` | `false` | No change without a reason |
| `vault.allow-debt` | `false` | Staff can take more than a player has, if the economy plugin allows a negative balance |
| `vault.timeout` | `5s` | How long to wait for the economy or permission plugin (1s - 60s) |

## Good to know

- **A slow economy plugin** does not slow down the server: it is asked outside of
  the main thread and with a time limit, unless it insists on the main thread.
  Only the change itself happens there, one after the other, so that none gets
  lost between those of shops and jobs.
- **Setting a balance** adds or subtracts the difference, because Vault has no
  "set". If the balance has changed since staff confirmed it in the menu, nothing
  happens and they see the new one.
- **The economy plugin has the last word.** Its limits stay in force, its
  reasons for refusing are shown, and the balance is read again after every
  change. If it is not what it should be, staff are told, and the audit log has
  the real one.
- **If the economy plugin breaks off in the middle of a change**, nobody can say
  whether the money has moved. Staff are told so, and the audit log has an entry
  with the balance before and `unclear` instead of the one after.
- **Groups can differ from world to world.** What is shown is the group in the
  world the player is in, or in the main world if they are offline. Vanished
  staff are looked up like offline players for everybody who may not see them,
  and so is somebody with a nick who is looked up by their own name, for
  everybody who may not look behind nicks.
- **Looking never opens an account.** Giving and setting do, if the player has
  none - except for somebody who has only been on other servers of the network:
  their name is unknown here, and many economy plugins keep accounts by name.
- **Left out on purpose: a list of the richest players.** Vault cannot answer
  that. It would mean asking for every player who was ever on the server, one by
  one. Your economy plugin has a command for it, usually `/baltop`.
- **Left out on purpose: changing groups.** Permission plugins have better tools
  for that, with worlds, servers and expiry dates.
- **Left out on purpose: several currencies and banks.** What is shown and
  changed is the main currency, the one every plugin gets from Vault.

## Support

- Documentation:
  [UniversalAdmin Vault](https://universaladmin-mc.github.io/UniversalAdmin/extensions/vault/)
- Bugs and ideas:
  [issues of UniversalAdmin](https://github.com/universaladmin-mc/UniversalAdmin/issues),
  the one place for all extensions

## Building

```bash
./gradlew build   # build/libs/universaladmin-vault-<version>.jar
```

It compiles against the UniversalAdmin release named in `gradle.properties`
(from Modrinth's Maven repository) and Vault's API (from JitPack);
`-PuniversaladminJar=<path>` builds against a local UniversalAdmin build
instead. The build also checks the jar against the oldest and newest supported
Paper, UniversalAdmin and Vault (`binaryCompatibility`). Releases: bump
`version` in `build.gradle.kts`, add a `CHANGELOG.md` section, tag
`v<version>` - the release workflow publishes to GitHub.

## License

[GNU GPL v3.0 or later](LICENSE).
