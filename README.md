# Lamha (لمحة)

A vertical short-video feed for Bilibili, in the glass design used across Youssef's apps.

- Package: `com.lamha.app`
- Display name: لمحة (Arabic), Glance (English). Both live in `strings.xml` / `values-ar/strings.xml`; nothing is hardcoded.
- Feed: Bilibili. "For you" is the signed app story feed. Categories are Bilibili partitions, filtered to portrait and short.
- Player: Media3 ExoPlayer, progressive MP4 from `playurl` with `fnval=1`.
- Downloads: saved to `Movies/Lamha` through MediaStore, foreground service with a notification, progress ring on the button.
- Updates: OTA from GitHub Releases, compared by version code.
- Text: Modern Standard Arabic and English only. Western digits.

## Build

    gradle assembleRelease -PappVersionCode=<n>

## Signing key - read this

`lamha.jks` and `keystore.properties` are committed to this public repository on purpose, so that
CI can sign a release without any stored secret and the phone can download updates anonymously.

What that means: anyone can clone this repo and build an APK that the installed app would accept
as a genuine update. What it does not mean: nobody can push that APK to a phone. The app only
fetches updates from this repository's own releases, and it checks the downloaded APK's signing
certificate against the installed app's certificate before it offers to install anything, so an
APK signed with a different key is refused.

The way out, when there is a computer to hand: generate a new key, add it and its passwords as
repository secrets, delete the committed files, and ship one release signed with the new key.
From then on the key is private.

CI builds on push to `main` and publishes `apk-v<run number>` as a GitHub Release.

## Endpoints used

- `app.bilibili.com/x/v2/feed/index/story` (md5 signed, appkey/appsec)
- `api.bilibili.com/x/web-interface/newlist?rid=<partition>` for categories
- `api.bilibili.com/x/player/pagelist` for the cid
- `api.bilibili.com/x/player/playurl?...&fnval=1&platform=html5` for a progressive MP4

Media requests need `Referer: https://www.bilibili.com/` and a browser user agent; the CDN
returns 403 without them.
