# Roadmap: milestones for Claude Code

> **2026-12-11:** the app was rewritten as a native Android app in `android/` (Kotlin, OkHttp). Milestones 1–2 prompts mention Expo; their features were ported. Read later prompts in Android terms: no iOS, no EAS.

Paste each prompt into Claude Code in order. Don't start the next milestone until "Done when" is true. Tick the box when finished.

---

## [x] Milestone 0: backend running locally
**Prompt:**
> Read CLAUDE.md. In `server/`, install dependencies and help me create `.dev.vars` from `.dev.vars.example`. Then start `npm run dev` and run `npm run test:suggest`. Fix anything that fails, and show me the three suggestions that come back.

**Done when:** `test:suggest` prints JSON with `agree`, `disagree` and `neutral`.

---

## [x] Milestone 1: app skeleton with the three-card screen (mock data)
**Prompt:**
> Read CLAUDE.md and docs/SPEC.md. Create the Expo app in `app/` (TypeScript, expo-router, latest SDK). Build one Session screen with:
> - a large Start/Stop button
> - a scrolling live transcript area (mock data for now)
> - three large colour-coded cards (Agree green, Disagree red, Neutral grey) using the `Suggestions` type from `shared/types.ts`
>
> Add a "Mock turn" dev button that fills the cards with sample data. Tapping a card copies its text. Make it look clean and easy to read at a glance. Use dark mode by default and large text.

**Done when:** the app runs on my phone and the mock button fills the cards.

---

## [x] Milestone 2: live transcription
**Prompt:**
> Implement live transcription following CLAUDE.md:
> 1. Set up an Expo development build.
> 2. Pick and install a mic library that streams 16 kHz mono linear16 PCM. Check it supports our Expo SDK first.
> 3. On Start, get a token from `POST {API_URL}/token` and open a Deepgram Flux WebSocket with the bearer token.
> 4. Stream mic chunks to it and render `Update` and `EndOfTurn` transcripts.
> 5. On Stop, close everything cleanly.
>
> Put the API URL and the app secret in `app.config.ts` extras from env. Log one raw Flux message so we can confirm the speaker field.

**Done when:** I speak and see my words appear within about half a second, with turns separated.

---

## [x] Milestone 3: suggestions on every turn
**Prompt:**
> On each `EndOfTurn`, append the turn to session state, then call `POST /suggest` with the last 10 turns plus the goal and tone. Show the result in the cards and fire a light haptic.
> - Add a "Suggest now" button that sends `ForceEndTurn`.
> - Ignore empty or very short turns (fewer than 3 words).
> - Cancel an in-flight request if a new turn arrives.
> - Log latency from EndOfTurn to cards on screen.

**Done when:** a played-back conversation produces fresh cards after each turn in under about 1.5 s.

---

## [x] Milestone 4: "me" vs "other"
**Prompt:**
> Add speaker detection. (Flux has no diarization, so a parallel Nova-3 stream with `diarize=true` labels speakers.) Add a short calibration step at session start: "Say a sentence so I know your voice". The diarizer speaker id heard during calibration becomes "me". Only generate suggestions when the turn's speaker is "other". Show speaker labels in the transcript, and let the user tap a turn to flip me/other if the label is wrong.

**Done when:** my own turns don't trigger suggestions, and the other person's turns do.

---

## [x] Milestone 5: session context and background mode
**Prompt:**
> - Add a pre-session sheet with an optional goal (free text) and tone chips (polite, firm, brief, warm).
> - Show a consent reminder before the first session: "Let others know you're using a listening assistant."
> - Enable background audio: an Android microphone foreground service with a notification. Listening must keep working with the screen locked.

**Done when:** a 10-minute session works with the phone locked, and cards are waiting when I unlock it.

---

## [ ] Milestone 6: polish and ship to testers
**Prompt:**
> Add reconnect handling for dropped WebSockets (refresh the token and reconnect). Add a session summary screen at Stop that offers to save or discard the transcript (saved locally only). Add a settings screen with language, tone default and a privacy explanation. Deploy the Worker with `wrangler deploy`. Make a signed release build and upload it to Play internal testing.

**Done when:** the app is installed from Play internal testing and talks to the deployed Worker.

---

## Later ideas
- Earbud mode: read the selected stance aloud quietly
- Learning user preferences from tapped cards
- On-device transcription for a privacy tier
- Live Activity / lock-screen widget showing the cards
