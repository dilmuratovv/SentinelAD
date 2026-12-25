# SentinelAD 3.0.1

Previous release: 3.0.0. SentinelAC has no changes and stays at 3.0.0.

## Changes

- **Backups keep the real items.** Removed items are saved with their names and data, not as plain materials.
- **`/sad restore <id>` works once.** Each backup can be given back one time, and every restore is written to the dupe log.
- **Crash recovery.** Items a player still owes after a crash are kept in `owed.dat` and settled on the next join, even after another restart.
- **Less work on the main thread.** State files are saved in the background; the save on shutdown is always the last one.
- **`ledger.enabled: false`** no longer reports "not closed cleanly" after a normal stop.

## Upgrading

No config change is needed. `removed/` is never emptied automatically.

## Testing

`mvn clean verify` passes. The signed Paper jars and SentinelAC 3.0.0 were run together on a real Paper 26.3 server (build 205) with protocol bots; the same code also ran on build 16. Paper 1.21.x and Folia were not run for this release.
