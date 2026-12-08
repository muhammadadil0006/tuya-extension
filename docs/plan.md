# PowerWatch – implementation plan

1. [x] Toolchain (JDK 17, Gradle, Android cmdline-tools, platform 36) and Gradle project skeleton that builds.
2. [x] Tuya protocol codec + tests against vectors generated with tinytuya (3.3, 3.4, 3.5).
3. [x] Session negotiation + TCP client; DP decoding (incl. packed `phase_a`).
4. [x] Room layer + ingest logic (raw, minute, daily) with unit tests.
5. [x] PollerService, notification, on/off, boot receiver.
6. [x] Compose UI: list, add device, detail with 1 h graph, month history, settings.
7. [ ] (not built: enter key manually; see docs/getting-the-local-key.md) Cloud local-key import (OpenAPI signing tested with fixed vectors).
8. [x] Build debug APK, install on the phone, smoke test with simulated device (real device pending key).
