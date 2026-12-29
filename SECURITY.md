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

Geeb has no `INTERNET` permission, no analytics, no backend, no `WebView`, and no network libraries, and backups are disabled (`android:allowBackup="false"`) — see [ADR-0001](docs/adr/0001-offline-only.md). Reports and fixes should respect these offline constraints.
