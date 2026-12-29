import type { IncomingMessage, ServerResponse } from "node:http";

const MAX_BODY = 4096;

/** An error whose message is safe to show to the crew member. */
export class HttpError extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export function send(res: ServerResponse, status: number, body: unknown): void {
  res.writeHead(status, { "content-type": "application/json" }).end(JSON.stringify(body));
}

export async function readJson(req: IncomingMessage): Promise<Record<string, unknown>> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of req) {
    size += (chunk as Buffer).length;
    if (size <= MAX_BODY) chunks.push(chunk as Buffer);
  }
  if (size > MAX_BODY) throw new HttpError(413, "Request too large");
  let body: unknown;
  try {
    body = JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    throw new HttpError(400, "Invalid JSON");
  }
  if (typeof body !== "object" || body === null || Array.isArray(body)) throw new HttpError(400, "Invalid JSON");
  return body as Record<string, unknown>;
}

/** Reads a trimmed text field. It is required unless `optional`, which gives "" when missing. */
export function text(body: Record<string, unknown>, field: string, max: number, optional = false): string {
  const value = body[field] ?? "";
  const trimmed = typeof value === "string" ? value.trim() : null;
  if (trimmed === null || trimmed.length > max || (!trimmed && !optional)) {
    const label = field[0]!.toUpperCase() + field.slice(1);
    throw new HttpError(400, `${label} must be ${optional ? "at most" : "1 to"} ${max} characters`);
  }
  return trimmed;
}
