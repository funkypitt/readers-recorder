# Privacy policy — Reader's Recorder

*Last updated: 11 December 2026*

Reader's Recorder (`com.freedomfighter.readersrecorder`) is published by Pierre Gallaz. It records speech from the microphone or imports audio files you pick, and transcribes them on your phone. It is free, has no ads, no account and no tracking.

## Data the app collects

None. The app does not collect, store or transmit any personal data to its publisher or to anyone else, and it contains no analytics, advertising or crash-reporting library.

## Recording, import and on-device processing

Recording uses the microphone only while you have started a recording and until you stop it; a foreground notification shows it is running. Audio files you explicitly pick or share to the app are copied into the app's private storage on the phone.

Speech transcription (via `whisper.cpp`), voice-change paragraph segmentation, loudness levelling and optional main-point summaries (via `llama.cpp`) all run locally on the phone. No audio and no transcript ever leaves the phone for transcription or summarisation.

## Model downloads and sharing with sibling apps

On first transcription (or from the *installed models* screen), the app downloads the Whisper speech model (`ggml-large-v3-turbo-q5_0.bin`, 574 MB) from `huggingface.co`; if you enable *main points (beta)*, it downloads the Qwen summary model (2.1 GB) from `huggingface.co`. These are plain HTTPS file requests carrying no personal identifier, and you can delete the downloaded models from the phone at any time in *Settings → Installed models*.

To avoid downloading large model files twice, other Reader's apps installed on the same phone and signed by the same publisher may read the downloaded model files read-only; no recordings or transcripts are exposed through that channel.

## Optional WebDAV export

Apart from model downloads, the app uses the network only if you configure an optional WebDAV folder (for example your own Infomaniak kDrive or Nextcloud) with the server address, username and password you enter. When configured, the app uploads your recordings, cleaned copies, transcripts and summaries to that folder, and nowhere else. No other server is contacted. Plain HTTP is rejected except towards `localhost`.

## Data kept on the phone and backups

Your recordings, imported audio, cleaned listening copies, transcripts, summaries, settings and optional WebDAV credentials stay in the app's private storage on the phone and are deleted when the app is uninstalled (or when you delete them in the app).

Android cloud backup may back up your app settings (excluding recordings and downloaded models) to the backup provider configured on your phone; direct device-to-device phone migration may transfer your recordings and transcripts (excluding downloaded models). Both are controlled by your phone's system settings.

When you explicitly choose to save a copy of an audio file, a `.txt` transcript or a credentials export file, it is written to the location you pick and optionally offered to Android's share sheet.

## Integration with other Reader's apps

When installed and signed with the same key:
- **Reader's Launcher** may read recording state and the list of recordings to display its recorder and playback tiles, and start/stop recording or playback when you tap those tiles.
- **Reader's Notes** can receive a recording's transcript as a new note when you choose *make it a note*.

No other app has access to your recordings.

## Permissions

- **Microphone (`RECORD_AUDIO`)**: to record voice notes when you start a recording.
- **Foreground services (`MICROPHONE`, `DATA_SYNC`, `MEDIA_PLAYBACK`) & wake lock**: so recording, on-device transcription/model download and audio playback continue reliably when the screen turns off, always with a visible notification.
- **Notifications (`POST_NOTIFICATIONS`)**: to display recording, transcription and playback controls.
- **Internet (`INTERNET`)**: only to download the offline AI models from `huggingface.co` and, if you configure one, to export recordings to your own WebDAV server.

## Children

The app is not directed at children and collects no data from anyone.

## Contact

Pierre Gallaz — pierregallaz@gmail.com

Source code: https://github.com/funkypitt/readers-recorder
