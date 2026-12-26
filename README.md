# Lamha (لمحة)

A vertical short-video feed for Bilibili, in the glass design used across Youssef's apps.

- Package: `com.lamha.app`
- Display name: لمحة (Arabic), Glance (English). Both live in `strings.xml` / `values-ar/strings.xml`; nothing is hardcoded.
- Feed: Bilibili, plus one Arabic chip from TikTok (see below). "For you" is the signed app story
  feed. Categories are Bilibili region rankings, filtered to 3:4 or taller and at most five minutes.
- Player: Media3 ExoPlayer, progressive MP4 from `playurl` with `fnval=1`.
- Downloads: saved to `Movies/Lamha` through MediaStore, foreground service with a notification, progress ring on the button.
- Updates: OTA from this repository's GitHub Releases, compared by version code, with the APK's signing
  certificate checked against the installed app's before the installer is offered.
- Text: Modern Standard Arabic and English only. Western digits.

## Build

    gradle assembleRelease -PappVersionCode=<n>

Signing material is **not** in this repository. CI decodes `secrets.KEYSTORE_B64` into
`$RUNNER_TEMP/release.jks` and passes `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and
`KEY_PASSWORD` as environment variables; `app/build.gradle.kts` only reads those. A local build
without them produces an unsigned APK.

CI builds on dispatch and publishes `apk-v<run number>` as a GitHub Release.

## Signing key history

An earlier keystore (`lamha.jks`, certificate SHA-256 starting `78:55:51:18`) was committed to this
repository by mistake, together with its passwords. **That key is burned and signs nothing.** Its
files are still visible in the history of the first commits; ignore them. The app is signed with a
new key held only in Actions secrets, and the certificate of every release is printed in the build
log by the `apksigner verify --print-certs` step.

Because the key changed after `apk-v44`, the first build signed with the new key must be installed
once by hand. If Android refuses with a signature mismatch, uninstall the old app and install again.

## Endpoints used

- `app.bilibili.com/x/v2/feed/index/story` (md5 signed, appkey/appsec)
- `api.bilibili.com/x/web-interface/ranking/v2?rid=<partition>&type=all` for categories. The old
  `newlist` endpoint ignores `pn` and returns the same twenty videos for every page, so it cannot
  back a feed.
- `api.bilibili.com/x/player/pagelist` for the cid
- `api.bilibili.com/x/player/playurl?...&fnval=1&platform=html5` for a progressive MP4
- `www.tikwm.com/api/feed/search?keywords=%23<tag>&count=&cursor=` for the Arabic chip

Media requests need `Referer: https://www.bilibili.com/` and a browser user agent; the CDN
returns 403 without them.

## The Arabic feed, and what it costs

The Arabic chip is the only content in this app that does not come from Bilibili. It reads TikTok
through `tikwm.com`, a free third-party service, the same one Nazla uses.

- It is a dependency that can die. Free backends of this kind have gone away before, and this one sits
  behind Cloudflare: a plain HTTP client can be answered with a challenge page instead of JSON. When
  that happens the app says "المصدر العربي لا يستجيب الآن" and offers a retry. It does not show an
  empty list, and it does not spin.
- It cannot take the rest of the app with it. The Arabic branch has its own calls, its own cursor and
  its own error state; a failure there never changes a Bilibili chip, and every other chip keeps
  working with the Arabic source down.
- Hashtags are curated in `TikApi.TAGS` and each one was checked live before it was added. Arabic
  script is not a filter: a loose query also returns Urdu, Persian and Uyghur video. Tune the list
  there; nothing else needs to change.
