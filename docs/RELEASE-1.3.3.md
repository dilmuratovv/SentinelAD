SentinelAD 1.3.3: the clean shutdown save is always the last one.

- **A late autosave could undo the clean shutdown.** An autosave still waiting to run when the server stopped could
  write `ledger.dat` after the shutdown save and mark it as "still running". The next start then took it for a crash
  and rebuilt every item location. The shutdown save now waits for an autosave in progress, and autosaves that come
  after it are skipped.

Nothing else changed from 1.3.2; config and data stay the same.

Tests: 41 unit tests.

The attached JAR is signed with the Sentinel suite certificate (`CN=Sentinel Suite`, SHA-256 `64:10:FE:2E:43:F2:23:F6:BD:55:94:BA:20:26:F2:54:0B:36:D7:26:F1:2D:69:4E:4C:B5:BF:22:03:C3:82:91`, self-signed). Checksums are in `SHA256SUMS.txt`.
