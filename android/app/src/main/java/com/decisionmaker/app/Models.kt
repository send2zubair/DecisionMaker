package com.decisionmaker.app

// Mirrors shared/types.ts (the Worker's request and response shapes). Keep the two in step.

enum class Speaker(val wire: String) { ME("me"), OTHER("other") }

/** [speakerId] is the Nova-3 diarizer id (app only, never sent to the Worker). */
data class Turn(val speaker: Speaker, val text: String, val speakerId: Int? = null)

enum class Tone(val wire: String) { POLITE("polite"), FIRM("firm"), BRIEF("brief"), WARM("warm") }

/** Optional per-session context from the pre-session sheet. In memory only. */
data class SessionContext(val goal: String? = null, val tone: Tone? = null)

data class Suggestions(val agree: String, val disagree: String, val neutral: String)

/** What /suggest returns: the three replies plus the server's model time. */
data class SuggestResponse(val suggestions: Suggestions, val latencyMs: Long?)
