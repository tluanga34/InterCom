import { createHash, randomBytes, randomInt, randomUUID, timingSafeEqual } from "node:crypto";
import { DatabaseSync } from "node:sqlite";

export interface Crew {
  id: string;
  name: string;
}
export interface Team {
  id: string;
  name: string;
  description: string;
  token: string;
}

/** Each entry moves the database up one version. Never edit one that has been released: add another. */
const MIGRATIONS = [
  `CREATE TABLE crew (
     id TEXT PRIMARY KEY, name TEXT NOT NULL, secret_hash BLOB NOT NULL, created_at INTEGER NOT NULL
   ) STRICT;
   CREATE TABLE teams (
     id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL, token TEXT NOT NULL UNIQUE,
     created_by TEXT NOT NULL REFERENCES crew(id), created_at INTEGER NOT NULL
   ) STRICT;
   -- crew_id is the key, so a phone is in one team at a time, as in the design.
   CREATE TABLE memberships (
     crew_id TEXT PRIMARY KEY REFERENCES crew(id), team_id TEXT NOT NULL REFERENCES teams(id),
     joined_at INTEGER NOT NULL
   ) STRICT;
   CREATE INDEX memberships_by_team ON memberships(team_id);`,
];

// No 0, O, 1, I or L, because crew read these out and type them.
const TOKEN_LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

const hash = (secret: string) => createHash("sha256").update(secret).digest();

function newToken(): string {
  const part = () => Array.from({ length: 4 }, () => TOKEN_LETTERS[randomInt(TOKEN_LETTERS.length)]).join("");
  return `${part()}-${part()}`;
}

/** Accepts what people type: any case, with or without the dash or spaces. */
export function normaliseToken(typed: string): string {
  const letters = typed.toUpperCase().replace(/[^A-Z0-9]/g, "");
  return `${letters.slice(0, 4)}-${letters.slice(4)}`;
}

export class Store {
  private readonly db: DatabaseSync;

  constructor(path: string) {
    this.db = new DatabaseSync(path);
    // FULL keeps the latest writes through a power cut.
    this.db.exec("PRAGMA journal_mode = WAL; PRAGMA synchronous = FULL; PRAGMA foreign_keys = ON;");
    const { user_version: version } = this.db.prepare("PRAGMA user_version").get() as { user_version: number };
    if (version > MIGRATIONS.length) throw new Error("The database is from a newer version of InterComm");
    MIGRATIONS.slice(version).forEach((sql, i) =>
      this.transaction(() => this.db.exec(`${sql} PRAGMA user_version = ${version + i + 1};`)),
    );
  }

  close(): void {
    this.db.close();
  }

  /** The secret is returned once and only its hash is kept. */
  addCrew(name: string): Crew & { secret: string } {
    const crew = { id: randomUUID(), name, secret: randomBytes(32).toString("base64url") };
    this.db
      .prepare("INSERT INTO crew (id, name, secret_hash, created_at) VALUES (?, ?, ?, ?)")
      .run(crew.id, name, hash(crew.secret), Date.now());
    return crew;
  }

  findCrew(id: string, secret: string): Crew | null {
    const row = this.db.prepare("SELECT name, secret_hash FROM crew WHERE id = ?").get(id) as
      | { name: string; secret_hash: Uint8Array }
      | undefined;
    return row && timingSafeEqual(hash(secret), row.secret_hash) ? { id, name: row.name } : null;
  }

  renameCrew(id: string, name: string): void {
    this.db.prepare("UPDATE crew SET name = ? WHERE id = ?").run(name, id);
  }

  teamOf(crewId: string): Team | null {
    const row = this.db
      .prepare(
        `SELECT t.id, t.name, t.description, t.token FROM teams t
         JOIN memberships m ON m.team_id = t.id WHERE m.crew_id = ?`,
      )
      .get(crewId);
    return row ? ({ ...row } as unknown as Team) : null;
  }

  /** The creator joins the new team. */
  createTeam(crewId: string, name: string, description: string): Team {
    const team = { id: randomUUID(), name, description, token: newToken() };
    this.transaction(() => {
      this.db
        .prepare("INSERT INTO teams (id, name, description, token, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?)")
        .run(team.id, name, description, team.token, crewId, Date.now());
      this.addMember(crewId, team.id);
    });
    return team;
  }

  findTeamByToken(token: string): Team | null {
    const row = this.db.prepare("SELECT id, name, description, token FROM teams WHERE token = ?").get(token);
    return row ? ({ ...row } as unknown as Team) : null;
  }

  addMember(crewId: string, teamId: string): void {
    this.db
      .prepare("INSERT INTO memberships (crew_id, team_id, joined_at) VALUES (?, ?, ?)")
      .run(crewId, teamId, Date.now());
  }

  crewIn(teamId: string): Crew[] {
    const rows = this.db
      .prepare(
        `SELECT c.id, c.name FROM crew c JOIN memberships m ON m.crew_id = c.id
         WHERE m.team_id = ? ORDER BY c.name COLLATE NOCASE, c.id`,
      )
      .all(teamId);
    return rows.map((row) => ({ ...row }) as unknown as Crew);
  }

  private transaction(work: () => void): void {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      work();
      this.db.exec("COMMIT");
    } catch (err) {
      this.db.exec("ROLLBACK");
      throw err;
    }
  }
}
