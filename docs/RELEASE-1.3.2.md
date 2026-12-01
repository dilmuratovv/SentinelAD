SentinelAD 1.3.2: no more false stack-gain removals from shulker boxes and hoppers.

Found on a live server: `stack-gain` removed items players had come by honestly, mostly ender pearls.

- **Picking up a full shulker box (or bundle) while a container is open.** The items inside it were counted in the
  player's total but the pickup only accounted for the box, so everything in it looked created from nothing
  (`+320 diamond ... (239 not removed: inside a bundle or shulker box)`). Pickups, drops and hopper transfers now count
  the contents of shulker boxes and bundles too.
- **A hopper picking items off the ground** into a hopper someone has open (a farm collector) was not counted
  (`+16 ender_pearl ... (removed)`). It is now.
- **Paper `hopper.disable-move-event: true`.** With that setting hopper transfers fire no event at all, so a chest fed by
  hoppers or droppers cannot be balanced. SentinelAD reads the setting per world, says so once in the log, and does not
  judge containers that a hopper, dropper or crafter can fill in those worlds.
- A shulker box full of diamonds appearing from nothing while a chest is open is still found and removed.

If you saw removals like the ones above, `/sad restore <id>` gives each item back (the id is in the log line).

Tests: 41 unit tests. Live harness 28/28 on Paper 26.2, 26.3 and 1.21.11 (new: `shulker-pickup-with-chest-open-is-legit`
and `hopper-pickup-into-open-hopper-is-legit`, both failing on 1.3.1 with exactly the log lines above, and the control
`shulker-from-nothing-is-flagged`), SIGKILL crash test.

The attached JAR is signed with the Sentinel suite certificate (`CN=Sentinel Suite`, SHA-256 `64:10:FE:2E:43:F2:23:F6:BD:55:94:BA:20:26:F2:54:0B:36:D7:26:F1:2D:69:4E:4C:B5:BF:22:03:C3:82:91`, self-signed). Checksums are in `SHA256SUMS.txt`.
