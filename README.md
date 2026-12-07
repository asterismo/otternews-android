# tildenews-android
Usenet for the tildeverse: a minimal, forum-like newsgroup client for Android (GPLv3)

TildeNews is a text-only NNTP newsreader made for the small, friendly news servers
of the tildeverse. No binaries, no NZB, no big downloads: just discussions.

## Features (0.1, early)

- Several servers, each with its own identity (name, e-mail, signature)
- TLS, STARTTLS or plain connections; AUTHINFO USER/PASS
- Group list with descriptions, search and subscriptions
- Topics shown like a forum: subject, starter, replies, last activity, unread count
- Read a topic as a flat, chronological conversation or as a reply tree
- Long quotes collapsed, signatures dimmed
- Reply and start new topics (plain text, UTF-8, proper References and Followup-To)
- Local cache (SQLite) of headers and articles, read marks per server
- Server passwords encrypted with an AES-GCM key held in the Android Keystore
- Topic search by subject, author, or the text of downloaded articles
- Only fetches headers (OVER/XOVER) for lists; article bodies are loaded when you open them

## Building

Requirements: JDK 17 and the Android SDK (platform 35).

```sh
./gradlew testDebugUnitTest   # NNTP client, MIME/parsing and threading tests
./gradlew assembleDebug       # app/build/outputs/apk/debug/
```

Every push is built by GitHub Actions; the debug APK is attached to each run as an artifact.

## Code layout

| Path | What |
| --- | --- |
| `app/src/main/java/.../nntp/` | Pure-Kotlin NNTP client, article/MIME parsing, threading, post builder (no Android dependencies, unit-tested) |
| `app/src/main/java/.../data/` | SQLite cache and the repository that syncs with the servers |
| `app/src/main/java/.../ui/` | Jetpack Compose screens |

## Roadmap

- Server presets for known tildeverse news servers
- English and Spanish translations (the UI is currently in Spanish)
- Mark threads as read/unread, kill-file, "watch thread"
- Optional monospace reading mode for ASCII art
- `.newsrc` import/export
- Background check for new messages
- Releases on IzzyOnDroid / F-Droid

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).
