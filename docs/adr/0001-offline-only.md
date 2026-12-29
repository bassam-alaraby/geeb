# Keep Geeb offline

Geeb runs on the owner's phone without the Android `INTERNET` permission, a backend or cloud sync. The owner looks up payment details locally and completes checkout with the merchant. This keeps Geeb independent of network access and avoids maintaining a remote copy of the wallet.

Launching an external browser URI (`ACTION_VIEW`) in response to an explicit user action, as the Settings Support button does, does not require the `INTERNET` permission and does not give Geeb network access: the browser handles the request outside Geeb, which stays offline.
