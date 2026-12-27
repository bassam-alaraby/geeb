# Bind payment details to the phone's screen lock

Protect payment details with AES-256-GCM and an Android Keystore key that requires strong biometric or device credential authentication. The owner needs access when a fingerprint reader fails and accepts that anyone who can authenticate with an eligible enrolled biometric or the device credential can also open a card. The 30-second return window applies only to the selected card and ends on screen-off.

## Recovery

Exclude wallet data from cloud backup and device transfer. The owner accepts re-entering cards after uninstalling Geeb, replacing the phone or losing the key. Removing the secure screen lock can invalidate the key permanently. With device credentials enabled, enrolling a new fingerprint alone should preserve access.

See [Android Keystore authentication rules](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setUserAuthenticationRequired(boolean)) and [Android backup controls](https://developer.android.com/identity/data/autobackup).
