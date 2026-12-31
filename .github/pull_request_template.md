## Summary

<!-- Describe what changed and why. Link the related issue if there is one. -->

## Checklist

- [ ] All card data in code, tests, fixtures, screenshots, and this description is **fictitious** — no real card numbers, expiry dates, CVVs, cardholder names, or payment data.
- [ ] Wallet features stay offline and network access follows [ADR-0003](../docs/adr/0003-update-only-network-access.md): only public HTTPS GitHub Releases checks and verified APK downloads, no analytics, no `WebView`, no third-party networking SDKs, `FileProvider` non-exported, and backups/device transfer disabled (`allowBackup="false"`).
- [ ] Ran `./gradlew testDebugUnitTest`, `./gradlew lintDebug`, and `./gradlew assembleDebug`.
- [ ] Ran `./scripts/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk` and it passed.
- [ ] Docs updated (including [GLOSSARY.md](../GLOSSARY.md) and [CONTRIBUTING.md](../CONTRIBUTING.md) where relevant) if behaviour or commands changed.
- [ ] No secrets, real keystores, passwords, or private device/build identifiers were added.
- [ ] English documentation and domain terms follow [GLOSSARY.md](../GLOSSARY.md).
