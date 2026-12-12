// Types shared by the app and the server. Keep this file dependency-free.

export type Speaker = "me" | "other";

export interface Turn {
  speaker: Speaker;
  text: string;
}

export type Tone = "polite" | "firm" | "brief" | "warm";

export interface SuggestRequest {
  /** Recent turns, oldest first. The server uses at most the last 10. */
  turns: Turn[];
  /** Optional goal for this conversation, e.g. "negotiate a higher salary". */
  goal?: string;
  tone?: Tone;
  /** Optional running summary of earlier parts of the conversation. */
  summary?: string;
}

export interface Suggestions {
  agree: string;
  disagree: string;
  neutral: string;
}

export interface TokenResponse {
  access_token: string;
  expires_in: number;
}
