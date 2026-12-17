# SentinelAD 3.0.0

Previous release: 1.4.1. Part of the Sentinel Suite 3.0.0 release (all five plugins are 3.0.0).

## Changes

- **One Sentinel Suite layout.** All five plugins are 3.0.0 with the same main-command shape (`help`, `version`, `reload`), the same `/… version` reply (name, version, author, server, live numbers), the same prefix/colours/messages and `sentinel.<plugin>.<action>` permissions. Old permission names stay as parents of the new ones, so existing LuckPerms grants keep working.
- **Folia.** `folia-supported: true`; every task runs on the matching global, region, entity or async scheduler (the same code runs on Paper).
- **Compatibility.** Paper 1.21 – 26.4.1, Leaf, Folia; Java 21 bytecode (runs on Java 25).
- **Config.** `config.yml` gets `config-version: 3`, `debug` and a `messages:` section (`prefix`, `no-permission`, `reloaded`, …). An older file is migrated automatically on start: values you changed are kept, untouched old defaults take the new defaults, and the previous file is saved once as `config.old.yml`.
- **Performance.** Ledger scans on Folia run on the owner thread of each holder (unloaded or foreign holders take the existing "not loaded" path); ledger saves and retention cleanup are async; per-tick config reads are cached. Shared maps are concurrent.
- **Data.** Ledger, seals, crash journal and backups are read as before; no data migration is needed.

## Commands: old → new

| Old | New |
|---|---|
| `/sad info` | `/sad version` (`info` still works) |
| — | `/sad help` |
| `/sad reload`, `suite`, `recent`, `seal`, `inspect`, `ledger`, `restore`, `testflag` | unchanged |

## Permissions: old → new

Old names keep working: each is a parent of its new name.

| Old | New |
|---|---|
| `sentinelad.admin` | `sentinel.ad.admin` |
| `sentinelad.info` | `sentinel.ad.version` |
| `sentinelad.help` | `sentinel.ad.help` |
| `sentinelad.reload` | `sentinel.ad.reload` |
| `sentinelad.suite` | `sentinel.ad.suite` |
| `sentinelad.recent` | `sentinel.ad.recent` |
| `sentinelad.testflag` | `sentinel.ad.testflag` |
| `sentinelad.seal` | `sentinel.ad.seal` |
| `sentinelad.ledger` | `sentinel.ad.ledger` |
| `sentinelad.inspect` | `sentinel.ad.inspect` |
| `sentinelad.restore` | `sentinel.ad.restore` |
| `sentinelad.alerts` | `sentinel.ad.alerts` |
| `sentinelad.bypass` | `sentinel.ad.bypass` |

## Testing

`mvn clean verify` passes (unit tests, plugin.yml/config layout test, config migration tests in SentinelCommon). Folia and Paper 26.4.x were not run on a real server for this release; on Folia please watch the console after the first start and report any `IllegalStateException` about threads.
