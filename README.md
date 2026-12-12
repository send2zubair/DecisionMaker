# DecisionMaker

Listens to a live conversation and suggests three ways to reply each time the other person finishes a point: **agree**, **disagree** or **neutral**.

## Start building with Claude Code
1. Get API keys from [Deepgram](https://console.deepgram.com) (Member role or higher) and [Anthropic](https://console.anthropic.com).
2. Open this folder in a terminal and run `claude`.
3. Paste the prompt for **Milestone 0** from `docs/ROADMAP.md`, then work through the milestones in order.

Claude Code reads `CLAUDE.md` automatically. It holds the architecture, rules and API notes.

## Layout
```
CLAUDE.md          Project guide for Claude Code
docs/SPEC.md       What we're building and why
docs/ROADMAP.md    Milestones with ready-to-paste Claude Code prompts
server/            Cloudflare Worker: /token and /suggest
shared/types.ts    Worker request/response types (mirrored in android/.../Models.kt)
android/           Native Android app (Kotlin, OkHttp only)
```

## Running the Android app
```bash
cd server && npm run dev:lan          # Worker reachable from the phone
cd android
cp secrets.properties.example secrets.properties   # fill in API_URL and APP_SECRET
./gradlew installDebug
```

## Shipping to testers (Milestone 6)
1. **Deploy the Worker** (once you're logged in to Cloudflare):
   ```bash
   cd server
   npx wrangler login
   npx wrangler secret put DEEPGRAM_API_KEY
   npx wrangler secret put ANTHROPIC_API_KEY
   npx wrangler secret put APP_SHARED_SECRET
   npm run deploy
   ```
   Put the printed `https://…workers.dev` URL in `android/secrets.properties` as `RELEASE_API_URL`.
2. **Create the upload key** (keep the file and passwords safe; losing them means you can't update the app):
   ```bash
   cd android
   keytool -genkeypair -v -keystore release.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   ```
   Then fill `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` in `secrets.properties`.
3. **Build the bundle:** `./gradlew bundleRelease` → `android/app/build/outputs/bundle/release/app-release.aab`.
4. **Upload** it in Play Console → Testing → Internal testing, and add testers.

Note: `APP_SHARED_SECRET` is built into the app, so anyone with the APK can extract it. It only keeps casual traffic off the Worker; add rate limiting before a wider release.

## Deploying the backend
```bash
cd server
npx wrangler secret put DEEPGRAM_API_KEY
npx wrangler secret put ANTHROPIC_API_KEY
npx wrangler secret put APP_SHARED_SECRET
npm run deploy
```

## Privacy and legal
The app processes audio in real time and never stores it. Recording laws differ by place: some US states and many countries require every person's consent. The app reminds users to tell others it is running. Get legal advice before a public launch.
