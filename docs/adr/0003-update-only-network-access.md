# Allow network access only for Geeb updates

To let owners discover and install signed releases without leaving Geeb for a browser, builds with in-app updates may use Android's `INTERNET` permission solely to check for stable releases and download signed APKs over HTTPS from GitHub Releases. This replaces [ADR-0001](0001-offline-only.md)'s guarantee that the app lacks network permission. Android grants that permission to the whole app, so Geeb must enforce the restriction in code and verify it in tests.

All wallet features must work offline, even when the update service fails. Geeb must never include wallet data or user, device or installation identifiers in update requests. Analytics, cloud sync and unrelated network services remain excluded. The [device-bound access and backup rules](0002-device-bound-access.md) remain unchanged.

## Owner control

By default, Geeb checks for updates roughly once a day so owners can discover releases without interrupting checkout. Automatic downloads require a separate opt-in and run only on Wi-Fi. Disabling automatic checks cancels automatic downloads and preserves the Wi-Fi preference for later. While checks are off, Geeb contacts the release service only when the owner explicitly requests a check or download. Installation always requires the owner's confirmation.
