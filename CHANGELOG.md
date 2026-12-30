# Changelog

Format follows [Keep a Changelog](https://keepachangelog.com/).

## [1.0.1] - 2026-12-30

### Fixed

- The audit log and the list of changes on the money page left out the
  currency: "Alex gave Steve 350". They write amounts like everything else now,
  the way your economy plugin does: "$350". Older entries stay as they are.
- Whoever has the money page open and loses `universaladmin.vault.view` can no
  longer go on using it: the menu closes with the next click or update
  (UniversalAdmin 2.5 or newer).
- Where groups differ from world to world, the group of somebody with a nick who
  was looked up by their own name was the one of the world they are in, also for
  staff who may not look behind nicks: it could tell them that the player is
  here. They get the group in the main world now, as for somebody offline.

## [1.0.0] - 2026-12-29

First release. Needs UniversalAdmin 2.3 or newer and Vault 1.7 or newer.

### Added

- **Money & group** on the player profile: balance, group and prefix from the
  economy and permission plugin behind Vault, for online and offline players.
  A missing, slow or broken plugin is named as such.
- A money page for every player: give, take and set money with a reason, and
  the last changes by staff from the audit log.
- `/admin money <player> [give|take|set <amount> [reason]] [confirm]`, also for
  the console.
- Every change is in the audit log with its reason and the balance before and
  after, also as plain numbers for economy plugins that write "$1.2M". If the
  economy plugin breaks off and nobody can say whether the money has moved, the
  entry says that.
- Amounts that can be read in two ways (`1.000`, `10 000`) and those too large to
  be counted to the cent are refused.
- Permissions `universaladmin.vault.view` (part of
  `universaladmin.players.view`), `.give`, `.take` and `.set`.
- Settings under `vault:`: ask first above an amount, require a reason, allow
  debts, how long to wait for an answer.
- English and German.
