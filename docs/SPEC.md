# DecisionMaker: product spec (v0.1)

## Problem
In live conversations (meetings, negotiations, difficult talks) people often freeze, agree too quickly, or think of the right reply too late.

## Solution
A phone app the user starts at the beginning of a conversation. It listens, and each time the **other person** finishes a point it shows three ready-to-say replies:

| Card | Purpose | Example (to "We need this by Friday") |
|---|---|---|
| 🟢 Agree | Supports the point sincerely | "Friday works. I'll make it the priority this week." |
| 🔴 Disagree | Pushes back politely, with a reason | "Friday's tight with the review cycle. Could we do Tuesday?" |
| ⚪ Neutral | Acknowledges or asks for clarity | "What's driving the Friday date?" |

## Users and moments
- Professionals in meetings, negotiations and 1:1s
- Non-native speakers who want phrasing help
- Anyone preparing for a hard conversation

## MVP scope
**In:**
- Start/stop session, live transcript
- Detecting "me" vs "other"
- Three cards after each turn by the other person
- Tap a card to copy it or mark it "used"
- Optional goal ("negotiating salary") and tone (polite, firm, brief, warm) per session
- Haptic tap when new cards arrive
- Background listening while the screen is locked

**Out (later):**
- Accounts and history sync
- On-device transcription
- Whispering options through earbuds
- Phone-call capture (blocked by iOS and Android anyway)
- Learning from which cards the user picks

## Constraints
- Works for in-person conversations and speakerphone. Phone apps can't capture normal call audio.
- Shows a clear listening indicator at all times. A consent reminder appears when a session starts.
- No audio stored. The transcript stays in memory and is cleared when the session ends.
- From the other person finishing to cards on screen: under 1.5 s (p50).

## Success measures (prototype)
- Users say at least one card per conversation was useful
- p50 latency under 1.5 s
- Battery drain under 15% per hour of listening
