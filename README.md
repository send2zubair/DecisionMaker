# DecisionMaker

An Android app that listens to a live, in-person conversation and, each time the **other person** finishes a point, shows you three short replies you could say:

| Card | What it does |
|---|---|
| **Agree** | Genuinely supports their point |
| **Disagree** | Respectful pushback with a reason |
| **Neutral** | Acknowledges, or asks a clarifying question, without committing |

Cards usually appear **about 1 second** after the other person stops talking.

> **Status:** working prototype, tested on a Pixel 8. Not yet on Google Play.

## Features
- **Live transcript** of the conversation, with each turn labelled *You* or *Them*.
- **Knows your voice.** Record a short voice profile once in Settings and the app tells you apart from the other person. Without one, it asks you to say a sentence at the start. Tap any turn to fix a wrong label.
- **Fast suggestions.** It starts writing replies as soon as the other person seems to be finishing, then keeps the result if they really were.
- **Goal and tone.** Before a conversation you can give a goal ("negotiate a later deadline") and a tone (polite, firm, brief or warm).
- **Works with the screen off.** A foreground service keeps listening while the phone is locked or you switch apps.
- **Survives dropped connections.** It reconnects within a few seconds and holds your audio meanwhile, so nothing is lost.
- **"Suggest now"** button to get replies on demand.
- **Save or discard** the transcript when you stop. Saved transcripts stay on the phone.
- **English, or other and mixed languages.** Replies come in the language being spoken.
- **Tiny:** release APK about 0.4 MB. Its only library is OkHttp.

## How it works
```
Phone mic (16 kHz PCM) ─┬─WebSocket──► Deepgram Flux     (transcript + end of turn)
                        └─WebSocket──► Deepgram Nova-3   (who spoke when)
        │
        └─ other person finished ──► POST /suggest (Cloudflare Worker) ──► Claude Haiku
                                              ◄── { agree, disagree, neutral } ──► 3 cards
```
- **Deepgram Flux** transcribes speech and detects when someone has finished a turn.
- **Deepgram Nova-3** runs alongside it only to tell the speakers apart, because Flux has no speaker labels.
- **Your voice profile** is a few numbers computed on the phone (MFCC and pitch averages). The app matches it against each speaker's voice.
- **The Worker** keeps every API key server-side. It gives the app short-lived Deepgram tokens and asks Claude for the three replies, using a forced tool call so the response is structured JSON.

## Privacy
- **Audio is never stored.** It streams to Deepgram for transcription and is thrown away. A rolling 60-second buffer stays in memory only, for voice matching.
- **Text sent for suggestions:** only the last few turns, through the Worker to Anthropic. The Worker doesn't keep them.
- **Transcripts** live in memory during a session. They're written to the phone only if you tap **Save**.
- **No API keys in the app, and no accounts, database or analytics.**
- **Your voice profile** is a few numbers, not a recording, kept in no-backup app storage.

**Recording laws differ by place.** Some US states and many countries require everyone's consent. The app reminds you to tell people it's on. Get legal advice before any public release.

## Repository layout
```
android/          Native Android app (Kotlin, plain Views, OkHttp)
server/           Cloudflare Worker: POST /token and POST /suggest
shared/types.ts   Worker request/response types (mirrored by hand in android/.../Models.kt)
docs/SPEC.md      Product spec
docs/ROADMAP.md   Build milestones
CLAUDE.md         Architecture, rules and API notes (also read by Claude Code)
```

## Getting started

### Requirements
- **API keys:** [Deepgram](https://console.deepgram.com) (Member role or higher, so it can create temporary tokens) and [Anthropic](https://console.anthropic.com).
- **Tools:**
  - Node.js 20+, to run the Worker.
  - Android Studio, or the Android SDK with JDK 17+.
  - An Android phone running Android 11+ (API 30), with USB or wireless debugging.

### 1. Run the backend locally
```bash
cd server
npm install
cp .dev.vars.example .dev.vars    # fill in DEEPGRAM_API_KEY, ANTHROPIC_API_KEY, APP_SHARED_SECRET
npm run dev:lan                   # http://0.0.0.0:8787, reachable from your phone on the same Wi-Fi
npm run test:suggest              # optional: sends a sample conversation to /suggest
```

### 2. Build and install the app
```bash
cd android
cp secrets.properties.example secrets.properties
# API_URL=http://<your-computer>.local:8787
# APP_SECRET=<same value as APP_SHARED_SECRET>
./gradlew installDebug
```
Open **DecisionMaker**, tap **Start**, and talk with someone. A podcast or video playing nearby also works as "the other person".

**Debug builds have extra tools:**
- A **Mock turn** button sends sample lines through the real `/suggest` call.
- Long-pressing **Listening** simulates a dropped connection.
- To see timings and logs, run:
  ```bash
  adb logcat -s latency suggest flux
  ```

## Release

### Deploy the Worker
```bash
cd server
npx wrangler login
npx wrangler secret put DEEPGRAM_API_KEY
npx wrangler secret put ANTHROPIC_API_KEY
npx wrangler secret put APP_SHARED_SECRET
npm run deploy
```
Put the printed `https://…workers.dev` URL in `android/secrets.properties` as `RELEASE_API_URL`. Release builds use it instead of `API_URL`.

### Signed Play bundle
1. **Create an upload key once.** Keep the file and its passwords safe: without them you can't publish updates.
   ```bash
   cd android
   keytool -genkeypair -v -keystore release.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   ```
2. **Add the key to the config.** Fill in `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` in `secrets.properties`.
3. **Build the bundle:** `./gradlew bundleRelease`. The output is `android/app/build/outputs/bundle/release/app-release.aab`.
4. **Upload it** in Play Console under **Testing → Internal testing**.

`secrets.properties`, `.dev.vars` and `*.jks` are all ignored by git. Never commit them.

> **Security note:** `APP_SHARED_SECRET` is built into the app, so anyone with the APK can extract it. It only keeps casual traffic off the Worker. Add rate limiting before a wide release.

## Tech stack
| Area | Choice |
|---|---|
| App | Kotlin 2.2, plain Android Views, minSdk 30, target 36 |
| Networking | OkHttp 4.12 (HTTP + WebSocket), `org.json` |
| Speech to text | Deepgram Flux (turns) + Nova-3 (speaker labels) |
| Replies | Claude Haiku 5.5 via the Anthropic Messages API |
| Backend | Cloudflare Worker, TypeScript (strict) |

## Built with Claude Code
This project was built milestone by milestone with [Claude Code](https://claude.com/claude-code). `CLAUDE.md` holds the architecture, hard rules and API notes, and `docs/ROADMAP.md` has a ready-to-paste prompt for each milestone.

## License
[MIT](LICENSE)
