# Lamha change log

## Unreleased

- Signing key rotated. The key that shipped `apk-v44` was committed to the repository with its
  passwords, so it is burned; it is gone from the tree and the build now reads the keystore and its
  passwords from Actions secrets. The new certificate is printed by the build's
  `apksigner verify --print-certs` step.
- Download notification: `setForegroundServiceBehavior(FOREGROUND_SERVICE_IMMEDIATE)` so the
  notification appears the moment the download service starts instead of being held back by the
  system. No API guard needed, it is a no-op below S.
- `setOnlyAlertOnce(true)` was already set on the notification that is rebuilt on every progress
  tick, which is what keeps those updates silent. The completion notification is a separate id on
  purpose so it does alert.

## apk-v44 (first build, 2026-12-25)

- First release: Bilibili story feed for "For you", seven partition categories with 动画 first,
  Media3 player, like/share/save/download rail, downloads to Movies/Lamha through MediaStore,
  OTA from GitHub Releases with signature pinning, Arabic and English, glass identity.
