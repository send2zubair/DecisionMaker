import type { SuggestRequest } from "../../shared/types";

export const SYSTEM_PROMPT = `You help someone respond in a live, spoken conversation.
After the other person speaks, you write three replies the user could say out loud right now:

- agree: sincerely supports or accepts the other person's latest point.
- disagree: politely pushes back, with a short reason or an alternative.
- neutral: acknowledges without committing, or asks a useful clarifying question.

Rules:
- Respond to the OTHER person's most recent turn, using earlier turns for context.
- Each reply is one or two short sentences, at most 25 words, and sounds natural when spoken.
- Write in the same language the conversation is in.
- Never invent facts, numbers or commitments the user hasn't mentioned. Use general wording instead.
- Be honest and respectful. No manipulation, insults or pressure tactics.
- Follow the user's goal and tone if given.
- Write the replies in the same language the other person is speaking.
- Always return all three replies through the suggest_replies tool.`;

const MAX_GOAL_CHARS = 200;

const TONE_HINTS: Record<string, string> = {
  polite: "Courteous and diplomatic.",
  firm: "Clear and confident, not aggressive.",
  brief: "As short as possible.",
  warm: "Friendly and empathetic.",
};

export function buildUserMessage(req: SuggestRequest): string {
  const turns = req.turns.slice(-10);
  const lines = turns.map((t) => `${t.speaker === "me" ? "USER" : "OTHER"}: ${t.text}`);
  const parts: string[] = [];
  const goal = typeof req.goal === "string" ? req.goal.trim().slice(0, MAX_GOAL_CHARS) : "";
  if (goal) parts.push(`User's goal: ${goal}`);
  // Only known tones; never echo arbitrary client text here.
  const toneHint = typeof req.tone === "string" ? TONE_HINTS[req.tone] : undefined;
  if (toneHint) parts.push(`Tone: ${toneHint}`);
  if (req.summary) parts.push(`Earlier in the conversation: ${req.summary}`);
  parts.push(`Conversation so far:\n${lines.join("\n")}`);
  parts.push("Write the three replies to OTHER's latest turn.");
  return parts.join("\n\n");
}
