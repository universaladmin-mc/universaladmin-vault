# Changelog

Format follows [Keep a Changelog](https://keepachangelog.com/).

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
  after.
- Permissions `universaladmin.vault.view` (part of
  `universaladmin.players.view`), `.give`, `.take` and `.set`.
- Settings under `vault:`: ask first above an amount, require a reason, allow
  debts, how long to wait for an answer.
- English and German.
