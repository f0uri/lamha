# Lamha change log

## Unreleased

- Arabic feed. A new chip, first in the row, fed by TikTok through tikwm: twelve videos per call,
  cursor paging, three pages per hashtag before moving on, from a curated list of thirteen Arabic
  hashtags in TikApi.TAGS. Items carry a direct MP4, a portrait cover, counts, author and music.
- The Arabic source is a third party and can die. If it answers with a Cloudflare challenge instead of
  JSON, the chip says "المصدر العربي لا يستجيب الآن" with a retry rather than showing an empty list,
  and nothing about it can touch a Bilibili chip.
- Share links now come from the item itself, so an Arabic reel shares its TikTok page instead of a
  Bilibili URL built from its id.
- HTTP: one connection pool and one dispatcher behind two clients with identical connect, read and
  write timeouts. The resolver's client has a 60 second call ceiling; the player's has none, because a
  media call stays open while a reel plays and a long clip on a slow link would otherwise be cut
  mid-download. The player's data source already sent the Bilibili Referer and user agent; it now also
  shares the resolver's pool and timeouts, and the media3 data source opt-in is declared at that site.
  Staged for the next build.
- Share sheet: the intent now carries the reel title in EXTRA_TITLE and the cover as a ClipData
  thumbnail through the existing FileProvider, with FLAG_GRANT_READ_URI_PERMISSION, so a shared reel
  is recognisable in the sheet. The cover is fetched off the main thread into cacheDir/shared and the
  whole thing is best effort: if anything fails it shares the link alone, exactly as before.
  Staged for the next build; not built or run yet.
- Category feeds fixed. Two faults together left a category with a single reel: the newlist endpoint
  ignored pn entirely (pages 2, 3 and 4 returned page 1 again), so a category could never hold more
  than its first twenty videos, and the filter demanded height > width, which threw away most of what
  was left. Categories now come from the region ranking, which is the whole category in one response,
  and the frame filter accepts 3:4 or taller. Measured per category, usable reels went from 1-4 to
  11-64 (anime 20, memes 19, dance 64, film 35, food 50, games 11).
- The feed pages until it has ten reels or runs dry, and publishes each page as it arrives, so the
  first reels show while the rest is still coming.
- When a category really is exhausted, the last reel says so in grey instead of the list just ending.
- Playback surface rebuilt. v48 gave playback one owner and started playing before the video surface
  existed: audio ran while the picture stayed frozen, and only a swipe away and back produced a
  picture, because that rebuilt the surface. There is now one PlayerView for the whole feed, a
  TextureView mounted at startup and never swapped, so the surface is created and bound before any
  media item is set. Pages own no player and no surface; they draw the cover until the player reports
  its first rendered frame.
- The stall line also reports a picture that never arrives while the audio plays, which is the failure
  v48 could not name.
- Playback fixed at the root: the player belonged to every page the pager composes, and the page
  next to the one on screen called player.pause() right after the current page started it. The
  player prepared, rendered frame 0 and never advanced - a still picture with no error, which is
  what "reels show but are frozen" was. Playback now has one owner in FeedScreen, driven by the
  current page; pages only draw.
- The video surface is mounted only once the player reports READY, so the cover stays on screen
  while a reel loads and a still picture can only mean "not playing".
- A stall line under the caption names the player state when frames stop advancing.
- The player pauses when the app leaves the screen and resumes when it comes back.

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
