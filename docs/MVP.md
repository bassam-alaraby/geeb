# Geeb MVP

Geeb helps one person find a bank card and read or copy its details at checkout. The owner installs the Android APK and pays on the merchant's website or app, on the same phone or another device. See the [installation guide](RELEASE.md#install).

## From wallet to checkout

1. **Browse.** The wallet shows an overlapping stack of card fronts. Tap a card to lift it out of the stack and center its entire front. The card stays locked. No authentication prompt appears.
2. **Inspect.** The centered front respects the same visibility settings as the stack. A `Flip Card` button sits below it. Pressing Back returns the card to the stack without asking for authentication.
3. **Reveal.** Tap `Flip Card` to request a strong biometric or the existing device screen lock through Android. On success, a short flip animation reveals the back. Cancellation or failure leaves the front visible and locked. Geeb never collects the phone PIN.
4. **Copy.** The back shows the full card number, expiry date and saved CVV together. Make the cardholder name available here even when hidden on the front. Tap an individual value to copy it and feel a light haptic response. Omit empty optional fields and their copy actions. There is no bulk copy.
5. **Close.** Pressing Back from the revealed card hides the details immediately, ends access and returns the card to its place in the stack.

## Wallet and appearance

- Use a dark green accent and a simple, text-free wallet icon with two cards peeking out.
- Use generic card designs with a chip, network mark and user-selected color. Avoid bank artwork.
- Offer `System` (default), `Light` and `Dark` in Settings. Preserve card colors across themes.
- Long-press and drag to reorder cards. Remember the order across launches.
- Filter the stack by tag. A card can have multiple tags for purpose or type, such as `Travel`, `Debit` or `Prepaid`.
- Create or reuse tags while adding a card. Rename or delete them in Settings. Renaming updates linked cards. Deleting a tag removes its associations and leaves every card intact.

## Settings → Card Visibility

These switches apply to all cards in both the stack and the centered front. Changing them requires device authentication. If authentication fails or is cancelled, keep the previous settings.

| Front element | Default |
| --- | --- |
| Card Label | On |
| Cardholder Name | Off |
| Network Logo | On |
| Chip | On |
| Tags | On |

Anyone holding the unlocked phone can read visible fields. Keep sensitive information out of labels and tags. The front never shows any part of the card number, expiry date or CVV. The `Expired` badge also stays on the back.

## Adding and managing cards

Tap `+` for manual entry. A live preview above the form reflects the chosen design. Use the same form for editing. Editing a saved card requires an active reveal. Leaving the app, turning off the screen or reaching 60 seconds of inactivity closes the editor and discards unsaved changes. The return window applies only to the revealed back.

| Field | Entry |
| --- | --- |
| Card Label | Required nickname |
| Card Number | Required |
| Expiry Date | Required, MM/YY |
| Cardholder Name | Optional |
| CVV | Optional |
| Network | Offline suggestion or manual selection |
| Color | Default, preset or custom color picker |
| Tags | Optional, multiple allowed |

Suggest a network from the number when possible. Allow manual selection even if detection succeeds. Offer Visa, Mastercard, Meeza, American Express, UnionPay, Discover, JCB and Other. An unrecognized network never blocks saving.

- **Edit** and **Delete** are available in the revealed card's overflow menu.
- **Delete** requires confirmation and fresh device authentication, even during the return window. Failure or cancellation leaves the card intact.
- Keep expired cards. Show `Expired` on the revealed back starting the month after the printed expiry month. Do not send notifications or delete cards automatically.

## Access and privacy

| Event | Expected behavior |
| --- | --- |
| Switch to another app | Hide details immediately and start a 30-second return window for this card only. |
| Return in under 30 seconds | Resume the same revealed card without a new prompt if access is still valid. |
| Return after 30 seconds or more | Show a locked front. Require another tap on `Flip Card` and authentication. |
| Reach 60 seconds without interaction | Lock the card, even if the return window has time left. |
| Turn the screen off or return to the stack | Lock immediately and cancel the return window. |

Anyone who can authenticate on the phone can reveal a card. During the return window, someone holding the unlocked phone could resume the same card. Block screenshots and conceal sensitive content in Recents where supported.

Mark each copied value as sensitive to suppress supported clipboard previews. After 30 seconds, attempt to clear only the original clip if it is still current. Android may restrict cleanup in the background. A keyboard or another app may have already read the value. The clipboard timer runs independently of card access.

## Platform and scope

- Use Kotlin and Jetpack Compose for the native interface. Keep app text and documentation in English.
- Encrypt saved card data locally using AES-256-GCM and Android Keystore. Keep the front display data separate so browsing never requires decrypting protected payment fields.
- Omit the internet permission, backend, analytics and cloud sync. Exclude wallet data from backup and device transfer. Losing the key, uninstalling Geeb or moving to another phone requires re-entering the cards.
- Leave store distribution, payment processing, Autofill, camera scanning and OCR out of this release.

See the decisions on [offline operation](adr/0001-offline-only.md) and [device access and recovery](adr/0002-device-bound-access.md).

## Acceptance checks

Use fictitious cards for every check.

- Inspect two overlapping cards in succession and return to the stack. Neither action triggers authentication. Cancel a flip and check that no payment field appears, including during animation.
- Enable the cardholder name, then disable it. Verify both fronts respect the setting and a cancelled change has no effect.
- Save a manually selected Meeza card without a CVV. Reopen it, check the network and confirm that no empty copy action appears.
- Copy a number, switch to checkout and return within the window. Repeat after timeout and after turning the screen off. Only the first return may resume unlocked.
- Replace a copied field with unrelated clipboard text. Verify that cleanup leaves the replacement untouched.
- Reorder cards, rename and delete a shared tag, switch themes and restart. Verify card order, colors and survival of all cards.
- Cancel deletion at the authentication prompt and verify the card remains. Confirm deletion with fresh authentication and verify only the selected card disappears.
