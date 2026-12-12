# DecisionMaker — Claude Code guide

## What this app is
An Android app that listens to a live, in-person conversation. Each time the **other person** finishes a point, it shows the user three short replies they could say:
- **Agree**: genuinely supports the point
- **Disagree**: respectful pushback with a reason
- **Neutral**: acknowledges or asks a clarifying question without committing

Full product spec: `docs/SPEC.md`. Build order: `docs/ROADMAP.md`. Work one milestone at a time and tick its checkbox when it is done.

## Architecture (keep it this light)
```
Phone mic (16 kHz PCM) ─┬─WebSocket──► Deepgram Flux STT (transcript + EndOfTurn)
                        └─WebSocket──► Deepgram Nova-3 (diarize: who spoke when)
        │
        └─ on EndOfTurn from "other" ──► POST /suggest (Cloudflare Worker) ──► Claude Haiku 5.5
                                                     ◄── { agree, disagree, neutral } ──► 3 cards
```
- `android/`: native Android app (Kotlin, plain Android Views, Kotlin package `com.decisionmaker.app`, Play applicationId `com.zazworks.decisionmaker`). Android only; the Expo/iOS app was dropped on 2026-12-11 to keep the app small (debug APK about 3.6 MB).
  - `MicStreamer` (AudioRecord → 80 ms PCM chunks), `FluxClient` (OkHttp WebSocket), `SpeakerClient` + `SpeakerTimeline` (Nova-3 speaker labels), `DeepgramLink` (both sockets, held audio, reconnect), `SpeakerRoles` (which voice is "me"), `LiveSession` (turns + calibration), `SessionController` (owns the session for the app process; screens observe it), `AppPrefs`, `TranscriptStore`, `SuggestionEngine` (eager speculation, cancel, latency), `ApiClient` (`/token`, `/suggest`), `MainActivity` + `SuggestionCard` + `TranscriptView` (UI), `SessionSheet` (consent reminder + goal/tone sheet), `SettingsActivity` + `VoiceFeatures` + `VoiceProfile` (saved voice), `ListeningService` (microphone foreground service).
  - Background: `ListeningService` (type `microphone`) starts on Start and stops when the session ends; it keeps the process, mic and network alive with the screen off. The session lives in `SessionController` (held by `DecisionMakerApp`), so closing or recreating `MainActivity` doesn't end it. Checked on the Pixel: screen dozing, and Back out of the app then reopen.
  - Reconnect: if either socket drops, `DeepgramLink` reopens both with a fresh token (3 tries, 1/2/4 s), holding mic audio in memory meanwhile (max 30 s). Each connection is an epoch whose clock starts at 0; `epochStart` maps it to session time for `AudioRing`. Diarizer ids reset, so `SpeakerRoles.newEpoch()` re-matches "me" from the user's in-session voice. Debug builds: long-press "Listening" to simulate a drop. Checked: reconnected in about 3.2 s with nothing lost.
  - Stop shows a summary with Save (plain text in `filesDir/transcripts`, this phone only) or Discard. Settings: voice profile, language (`flux-general-en` + Nova `en`, or `flux-general-multi` + Nova `multi`), default tone, saved transcripts, privacy text.
  - Goal and tone are sent with every `/suggest` call. The goal is kept in memory for the app run only, never saved. The consent reminder is shown once (SharedPreferences `consent_seen`).
- `server/`: one Cloudflare Worker. `POST /token` returns a short-lived Deepgram JWT, and `POST /suggest` returns the 3 replies. A global daily cap (`src/dailyCap.ts`, a SQLite Durable Object; limits in `wrangler.toml` `[vars]`) returns 429 after 500 `/suggest` or 50 `/token` calls per UTC day, to bound Deepgram/Anthropic cost.
- `shared/types.ts`: the Worker's request/response types. `android/.../Models.kt` mirrors them by hand: change both together.

## Hard rules
1. **No API keys in the app.** Deepgram and Anthropic keys live only in Worker secrets. The app gets a temporary Deepgram token from `/token`.
2. **Never store audio.** Stream it and throw it away. Transcripts stay in memory for the session only, unless the user explicitly saves them. Live audio may sit in an in-memory ring buffer (`AudioRing`, last 60 s) for voice matching, never on disk. The Settings voice recording is held in memory only and discarded once its voice profile (a few numbers, no audio) is computed; only the profile is saved, in no-backup app storage.
3. **Stay light.** No database, no user accounts, no AndroidX/Compose/DI/state libraries. The app's only dependency is OkHttp (JSON via built-in `org.json`). Ask before adding any dependency that isn't listed here.
4. Kotlin in the app, TypeScript strict mode in the Worker. Keep files small and give functions clear names.
5. Latency target: under 1.5 s from the other person finishing to cards on screen. Log timings in dev builds.

## Stack decisions (don't change without asking)
| Concern | Choice |
|---|---|
| App | Native Android, Kotlin 2.2 (AGP 9.2.1 built-in Kotlin), Gradle 9.4.1, compileSdk/targetSdk 36, minSdk 30, plain Views |
| Mic streaming | `android.media.AudioRecord`, `VOICE_RECOGNITION` source, 16 kHz mono PCM16 |
| Networking | OkHttp 4.12 (HTTP + WebSocket) |
| Speech-to-text | Deepgram **Flux** over WebSocket for turns; Deepgram **Nova-3** streaming with `diarize=true`, side by side, only for speaker labels (decided 2026-12-12) |
| Language model | Anthropic Messages API, model `claude-haiku-5-5`, forced tool call for structured JSON |
| Backend | Cloudflare Worker (`server/`) |
| Haptics | `View.performHapticFeedback` |

## External API notes (check the docs if anything fails)
- **Deepgram temporary token:** `POST https://api.deepgram.com/v1/auth/grant` with header `Authorization: Token <API_KEY>` and body `{"ttl_seconds": 60}`. The response is `{access_token, expires_in}`. The client then authenticates with `Authorization: Bearer <access_token>`.
- **Flux streaming:** `wss://api.deepgram.com/v2/listen?model=flux-general-en&encoding=linear16&sample_rate=16000&eot_threshold=0.7`
  - Flux has **no diarization**: `diarize=true`, `diarize_model=latest` and `diarize_model=v1` are all rejected (HTTP 400, checked 2026-12-12).
  - The app also adds `eager_eot_threshold=0.5` so Flux sends `EagerEndOfTurn`. `/suggest` starts then and the result is reused if the final transcript has the same words.
  - Flux closes the socket on any unknown control message (for example `KeepAlive`). Only `CloseStream`, `ForceEndTurn` and `Configure` are accepted.
  - A live `TurnInfo` message (checked 2026-12-11) has `type`, `request_id`, `event`, `turn_index`, `audio_window_start`, `audio_window_end`, `transcript` and `words: [{word, confidence, start, end}]`. **There is no speaker field** on the turn or on words.
  - Messages carry `event`: `StartOfTurn`, `Update`, `EagerEndOfTurn`, `TurnResumed`, `EndOfTurn`, plus `turn_index`, `transcript` and `words`.
  - Send `{"type":"ForceEndTurn"}` to end a turn manually (the "Suggest now" button).
- **Speaker labels (Nova-3):** `wss://api.deepgram.com/v1/listen?model=nova-3&encoding=linear16&sample_rate=16000&diarize=true&interim_results=true&punctuate=false`, same Bearer token as Flux.
  - `Results` messages carry `is_final`, `start`, `duration` and `channel.alternatives[0].words[{word,start,end,speaker,speaker_confidence}]`.
  - `utterance_end_ms` needs `interim_results=true` (HTTP 400 otherwise).
  - The mic starts the moment the user taps Start. Audio is held in memory (max 10 s) until both sockets open, which takes about 2.2 s, then the same backlog and live chunks go to both. Nothing said during connecting is lost, and Flux and Nova-3 word times share one clock (checked: within about 0.2 s).
  - A Flux turn's speaker is the diarizer id with the most talk time inside the turn's word span. The diarizer lags at voice changes, so never use only the first word.
  - **Saved voice profile (Settings):** `VoiceFeatures` computes mean MFCC 1–12 + mean log2 pitch (plain DSP, no library) → `VoiceProfile` (JSON in `noBackupFilesDir`). In a session, each labelled turn's audio (from `AudioRing`) adds to that diarizer id's features. "Me" = the id clearly closest to the profile (best < 0.75 × second), or a lone id with 4+ s of speech within 2.5 × the recording's self-distance. Seen on the Pixel: same voice 6.1, other voice 11.8, self 2.7. With a profile there is no calibration step.
  - Sending a saved recording to Nova-3 before the live mic does NOT work: Nova processes streamed audio at only ~1.1–1.2× real time even when sent in a burst, so labels lag by the sample length (checked 2026-12-12).
  - Calibration at Start collects at least 6 words (Flux may split them into short turns), then the id with the most talk across them becomes "me". A single short clip gives an unreliable id.
  - `EagerEndOfTurn` always speculates as "other": at that moment the diarizer often still labels the new voice with the previous speaker's id. `EndOfTurn` drops the speculation if the turn is "me". Tapping a turn flips it and remaps that id. If Nova-3 fails, Flux keeps going and every turn counts as "other".
  - For other languages use `flux-general-multi`.
- **OkHttp WebSocket:** pass `Authorization: Bearer <jwt>` as a request header.
- **Anthropic:** `POST https://api.anthropic.com/v1/messages` with headers `x-api-key` and `anthropic-version: 2023-06-01`. Already implemented in `server/src/index.ts`.
- **`/suggest` goal and tone:** the Worker trims the goal to 200 characters and only accepts the 4 known tones (`server/src/prompt.ts`).

## Commands
```bash
# Backend
cd server && npm install
cp .dev.vars.example .dev.vars        # then fill in keys
npm run dev                           # wrangler dev on http://localhost:8787
npm run deploy                        # deploy to Cloudflare (set secrets first, see README)

npm run dev:lan                       # same, reachable from a phone on the LAN

# Android app
cd android
cp secrets.properties.example secrets.properties   # API_URL=http://<mac>.local:8787, APP_SECRET
./gradlew installDebug                # build + install on the connected phone
./gradlew bundleRelease               # Play bundle; needs RELEASE_* keys in secrets.properties to be signed
adb logcat -s latency suggest flux    # latency, eager hit/miss, Flux logs
```

## Testing
- Backend: `npm run test:suggest` in `server/` sends a sample conversation to `/suggest`.
- App: test on a real Android phone (Pixel 8 via wireless adb), and play a podcast or YouTube conversation nearby as "the other person".
