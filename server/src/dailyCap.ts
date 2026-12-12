import { DurableObject } from "cloudflare:workers";

/**
 * One global counter per key that resets each UTC day. Caps paid API use
 * (Anthropic calls, Deepgram sessions) so testers can't run up a bill.
 * Durable Object calls run one at a time, so the count is exact.
 */
export class DailyCap extends DurableObject {
  /** Counts one use of `key`. Returns false, without counting, once `limit` is reached today. */
  async take(key: string, limit: number): Promise<boolean> {
    const today = new Date().toISOString().slice(0, 10);
    const saved = await this.ctx.storage.get<{ day: string; count: number }>(key);
    const count = saved?.day === today ? saved.count : 0;
    if (count >= limit) return false;
    await this.ctx.storage.put(key, { day: today, count: count + 1 });
    return true;
  }
}
