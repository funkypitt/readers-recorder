![Reader's Recorder](docs/banner.png)

# Reader's Recorder

One tap records speech — screen off included — or imports an existing audio file. The phone itself
writes the transcript ([whisper.cpp](https://github.com/ggerganov/whisper.cpp)), levels the
listening copy and can list the main points (beta) — nothing leaves it. Optional export to your own
WebDAV folder. Text only, six languages; one of the
[Reader's](https://github.com/funkypitt/readers-launcher) apps.

## Key points

* **● record** and **+ import** sit at the bottom of the list; the widget and the Reader's Launcher
  tile record in one tap, and any audio file shared from another app is imported and transcribed.
* A recording's page plays it (`−5 s`, `▶/❚❚`, `+10 s`, tap the rule to seek) and shows selectable
  main points and transcript. From `⋯` or a long press: rename, share or save a local copy of the
  audio or `.txt` transcript, make it a note in Reader's Notes, transcribe again, delete, or select
  several.
* Transcription runs on the phone with the careful Whisper model (`large-v3-turbo`, 574 MB,
  fetched once; requires a modern 64-bit phone, 4 GB RAM or more recommended). The spoken language
  is recognised automatically by listening across several passages, or chosen by hand.
* Paragraphs follow pauses and voice changes: a 6 MB segmentation model in the app detects when
  another speaker starts after a gap.
* A cleaned listening copy is made beside the original: 60 Hz high-pass, per-turn voice levelling,
  −19 LUFS loudness normalisation, no compression.
* Main points (beta, off by default): a 2.1 GB local model, offered on phones with 6 GB RAM or more.
* *Settings → Installed models* shows disk usage, downloads or deletes local models at any time,
  and shares models already downloaded by sibling Reader's apps without duplicating them.
* Cloud folder (optional, WebDAV: kDrive, Nextcloud…), set up in three questions. It is an
  export only: recording, transcript, cleaned copy and points go up, nothing comes back.
* Permissions: microphone, notifications, foreground services, and the network for the model
  download and the optional WebDAV folder. No account. [Privacy policy](PRIVACY.md) ([FR](PRIVACY.fr.md)).

More detail: [docs/NOTES.md](docs/NOTES.md) — internals, the private build and its worker.

## Install

- **Google Play** and **F-Droid**: see [gallaz.ch/apps](https://funkypitt.github.io/gallaz-ch-eink/#readers-recorder).
- **APK**: attached to the [latest release](../../releases/latest).

## Build

```
git clone --recursive https://github.com/funkypitt/readers-recorder.git   # or: git submodule update --init
export JAVA_HOME=/path/to/jdk-21
./gradlew assemblePubliqueDebug
```

minSdk 26, targetSdk 36. `speech/` is the
[readers-speech](https://github.com/funkypitt/readers-speech) submodule. Two flavours: `publique`
(Google Play / F-Droid) and `prive` (adds the workstation worker; same application id, version code
500 ahead). Keep `ndkVersion` in `app/build.gradle.kts`, or the native libraries ship unstripped.

## Crédits / Credits

© 2026 Pierre Gallaz. Développé avec [Claude Code](https://claude.com/claude-code) (Anthropic).
Licence MIT, voir `LICENSE`.

© 2026 Pierre Gallaz. Developed with [Claude Code](https://claude.com/claude-code) (Anthropic).
MIT licence, see `LICENSE`.
