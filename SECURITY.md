# Security Policy

## Supported versions

| Version | Supported |
| --- | --- |
| 0.1.x | Yes |

Security fixes are targeted at the latest `0.1.x` release.

## Reporting a vulnerability

Please report vulnerabilities **privately**, not in public issues:

- Use [GitHub private vulnerability reporting](https://github.com/bassam-alaraby/geeb/security/advisories/new), or
- Email `bassamalarabii@gmail.com`.

Include a description of the issue, affected version, and steps to reproduce using **fictitious card data only**.

**Never send real card numbers, expiry dates, CVVs, cardholder names, bank credentials, or real payment data** in reports, attachments, logs, or screenshots. Geeb is an offline app and the maintainer does not want real payment details. Use fictitious data in every reproduction.

Please allow time for a response before disclosing publicly. Reports are reviewed and triaged privately.

## Offline guarantees to preserve

Geeb v0.1.0 omits the `INTERNET` permission and networking libraries
([ADR-0001](docs/adr/0001-offline-only.md)). Builds with in-app updates
request `android.permission.INTERNET` to check public GitHub Releases
and download signed APKs over HTTPS without credentials, wallet data, or
user, device, or installation identifiers; `android.permission.ACCESS_NETWORK_STATE`
(along with WorkManager's `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, and
`FOREGROUND_SERVICE` declarations) for roughly daily checks (on by default,
cancellable) and opt-in unmetered Wi-Fi downloads (off by default);
optional `android.permission.POST_NOTIFICATIONS` requested on the first
visit to **Updates**; and `android.permission.REQUEST_INSTALL_PACKAGES`
for owner-confirmed updates through Android's package installer
([ADR-0003](docs/adr/0003-update-only-network-access.md)).

All wallet features must work offline. Keep analytics, backends, WebViews,
cloud sync, backups and device transfer disabled.
