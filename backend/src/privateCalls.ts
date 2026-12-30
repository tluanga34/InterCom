import { chatFor } from "./chat.ts";

type Reason =
  | "declined" | "cancelled" | "no-answer" | "busy" | "off-shift" | "out-of-range" | "ended" | "lost";

interface PrivateCall {
  /** Chosen by the caller's phone. */
  id: string;
  /** The chat's key in the database, which is also the LiveKit room. */
  key: string;
  from: string;
  to: string;
  answered: boolean;
  timer: NodeJS.Timeout | undefined;
}

interface Phones {
  isOn(crewId: string): boolean;
  isAway(crewId: string): boolean;
  tell(crewId: string, message: object): void;
  /** Takes both people out of the LiveKit room. */
  hangUp(key: string, crewIds: string[]): void;
}

/**
 * Rings phones and ends calls. Each person has at most one private call, ringing or answered.
 * Phones get the whole state on every change and whenever they connect, so none can stay stuck.
 */
export class PrivateCalls {
  private readonly calls = new Map<string, PrivateCall>();
  private readonly phones: Phones;
  private readonly ringMs: number;
  private readonly awayMs: number;

  constructor(phones: Phones, ringMs = 30_000, awayMs = 30_000) {
    this.phones = phones;
    this.ringMs = ringMs;
    this.awayMs = awayMs;
  }

  isAnswered(key: string): boolean {
    return [...this.calls.values()].some((call) => call.key === key && call.answered);
  }

  /** `key` is a private chat that `from` is in. */
  start(id: string, key: string, from: string): void {
    const to = key.split(":").slice(1).find((crewId) => crewId !== from)!;
    const mine = this.calls.get(from);
    if (mine?.id === id) return this.show(from);
    if (mine?.from === to && !mine.answered) return this.answer(mine.id, from); // They called each other.
    if (mine) this.end(mine.id, from);

    const refuse = (reason: Reason) => this.phones.tell(from, { type: "private", call: null, ended: { id, reason } });
    if (this.phones.isAway(to)) return refuse("out-of-range");
    if (!this.phones.isOn(to)) return refuse("off-shift");
    if (this.calls.has(to)) return refuse("busy");
    const call: PrivateCall = { id, key, from, to, answered: false, timer: undefined };
    this.calls.set(from, call);
    this.calls.set(to, call);
    this.after(call, this.ringMs, "no-answer");
    this.show(from);
    this.show(to);
  }

  answer(id: string, crewId: string): void {
    const call = this.calls.get(crewId);
    if (call?.id !== id || call.to !== crewId || call.answered) return this.show(crewId);
    clearTimeout(call.timer);
    call.answered = true;
    this.show(call.from);
    this.show(call.to);
  }

  /** Hangs up, cancels or declines, depending on who does it and when. */
  end(id: string, crewId: string): void {
    const call = this.calls.get(crewId);
    if (call?.id === id) this.finish(call, call.answered ? "ended" : call.to === crewId ? "declined" : "cancelled");
  }

  connected(crewId: string): void {
    const call = this.calls.get(crewId);
    if (call?.answered && this.phones.isOn(call.from) && this.phones.isOn(call.to)) clearTimeout(call.timer);
    this.show(crewId);
  }

  disconnected(crewId: string, offShift: boolean): void {
    const call = this.calls.get(crewId);
    if (!call) return;
    if (call.answered) {
      if (offShift) this.finish(call, "ended");
      else this.after(call, this.awayMs, "lost");
    } else if (crewId === call.from) {
      this.finish(call, "cancelled");
    } else if (offShift) {
      this.finish(call, "off-shift");
    } // Otherwise it rings again if they come back in time.
  }

  private after(call: PrivateCall, ms: number, reason: Reason): void {
    clearTimeout(call.timer);
    call.timer = setTimeout(() => this.finish(call, reason), ms).unref();
  }

  private finish(call: PrivateCall, reason: Reason): void {
    clearTimeout(call.timer);
    for (const crewId of [call.from, call.to]) {
      this.calls.delete(crewId);
      this.phones.tell(crewId, { type: "private", call: null, ended: { id: call.id, reason } });
    }
    if (call.answered) this.phones.hangUp(call.key, [call.from, call.to]);
  }

  private show(crewId: string): void {
    const call = this.calls.get(crewId);
    this.phones.tell(crewId, {
      type: "private",
      call: call
        ? { id: call.id, chat: chatFor(crewId, call.key), incoming: call.to === crewId, answered: call.answered }
        : null,
    });
  }
}
