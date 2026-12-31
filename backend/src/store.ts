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
  /** May do everything: also delete the team, choose co-owners and hand over the team. */
  owner: string;
  /** May edit the team, get a new token and remove ordinary members. Never includes the owner. */
  coOwners: string[];
}
export type Role = "owner" | "co-owner" | "member";

export interface Group {
  id: string;
  name: string;
  /** Which of the app's group colours to use, from 0. */
  colour: number;
  /** Who may rename it, delete it and remove people. */
  owner: string;
  members: string[];
}
export interface Message {
  /** Increases with every message on the server. Phones ask for everything after the last one they have. */
  seq: number;
  /** Chosen by the phone, so that sending the same message again can't duplicate it. */
  id: string;
  chat: string;
  sender: string;
  text: string;
  sentAt: number;
}

export type AlertReply = "seen" | "on-it";
export interface Alert {
  id: string;
  sender: string;
  text: string;
  sentAt: number;
  /** What people have answered, by crew id. */
  replies: Record<string, AlertReply>;
}
/** How far each person's phone is, as message numbers. Phones work out "Delivered" and "Seen" from it. */
export interface Marks {
  got: Record<string, number>;
  reads: { chat: string; crew: string; seq: number }[];
  /** Group members can't see messages up to this one. */
  joined: { chat: string; crew: string; seq: number }[];
}

const GROUP_COLOURS = 6;
/** After this an alert ends by itself. */
export const ALERT_MS = 30 * 60_000;

/**
 * Moves the next message number up to the time in milliseconds. After a restore the numbers would otherwise
 * repeat ones that phones already have, and phones skip those. The time is ahead of any number used before,
 * even when the same backup is restored twice. Does nothing to a new database.
 */
const SKIP_USED_NUMBERS = `
  INSERT INTO sqlite_sequence (name, seq)
    SELECT 'messages', 0 WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'messages');
  UPDATE sqlite_sequence SET seq = MAX(seq, CAST(unixepoch('subsec') * 1000 AS INTEGER))
    WHERE name = 'messages' AND EXISTS (SELECT 1 FROM crew);`;
/** The application_id of a backup. A database in use has 0. */
const BACKUP_MARK = 1;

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

  // AUTOINCREMENT, so that a number is never used twice, even after messages are deleted.
  `CREATE TABLE messages (
     seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL UNIQUE, chat TEXT NOT NULL,
     sender TEXT NOT NULL REFERENCES crew(id), text TEXT NOT NULL, sent_at INTEGER NOT NULL
   ) STRICT;
   CREATE INDEX messages_by_chat ON messages(chat, seq);
   CREATE TABLE groups (
     id TEXT PRIMARY KEY, team_id TEXT NOT NULL REFERENCES teams(id), name TEXT NOT NULL,
     colour INTEGER NOT NULL, owner TEXT NOT NULL REFERENCES crew(id), created_at INTEGER NOT NULL
   ) STRICT;
   -- Members see only the messages after joined_seq.
   CREATE TABLE group_members (
     group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
     crew_id TEXT NOT NULL REFERENCES crew(id), joined_seq INTEGER NOT NULL,
     PRIMARY KEY (group_id, crew_id)
   ) STRICT;
   CREATE INDEX group_members_by_crew ON group_members(crew_id);`,

  `ALTER TABLE teams ADD COLUMN owner TEXT REFERENCES crew(id);
   UPDATE teams SET owner = COALESCE(
     (SELECT crew_id FROM memberships WHERE team_id = teams.id AND crew_id = teams.created_by),
     (SELECT crew_id FROM memberships WHERE team_id = teams.id ORDER BY joined_at, rowid LIMIT 1), created_by);`,

  `ALTER TABLE memberships ADD COLUMN co_owner INTEGER NOT NULL DEFAULT 0;`,

  `CREATE TABLE alerts (
     id TEXT PRIMARY KEY, team_id TEXT NOT NULL REFERENCES teams(id), sender TEXT NOT NULL REFERENCES crew(id),
     text TEXT NOT NULL, sent_at INTEGER NOT NULL
   ) STRICT;
   CREATE TABLE alert_replies (
     alert_id TEXT NOT NULL REFERENCES alerts(id) ON DELETE CASCADE, crew_id TEXT NOT NULL REFERENCES crew(id),
     state TEXT NOT NULL, PRIMARY KEY (alert_id, crew_id)
   ) STRICT;
   -- The last message each phone has, and the last one its owner has read in each chat.
   CREATE TABLE got_marks (crew_id TEXT PRIMARY KEY REFERENCES crew(id), seq INTEGER NOT NULL) STRICT;
   CREATE TABLE read_marks (
     chat TEXT NOT NULL, crew_id TEXT NOT NULL REFERENCES crew(id), seq INTEGER NOT NULL, PRIMARY KEY (chat, crew_id)
   ) STRICT;`,

  // Backups from before this version have no mark, so this covers restoring one of them.
  SKIP_USED_NUMBERS,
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
    // Waits for "npm run make-owner", which uses the database at the same time.
    this.db = new DatabaseSync(path, { timeout: 3000 });
    // FULL keeps the latest writes through a power cut.
    this.db.exec("PRAGMA journal_mode = WAL; PRAGMA synchronous = FULL; PRAGMA foreign_keys = ON;");
    const { user_version: version } = this.db.prepare("PRAGMA user_version").get() as { user_version: number };
    if (version > MIGRATIONS.length) throw new Error("The database is from a newer version of InterComm");
    MIGRATIONS.slice(version).forEach((sql, i) =>
      this.transaction(() => this.db.exec(`${sql} PRAGMA user_version = ${version + i + 1};`)),
    );
    const { application_id: mark } = this.db.prepare("PRAGMA application_id").get() as { application_id: number };
    if (mark === BACKUP_MARK) {
      this.transaction(() => this.db.exec(`${SKIP_USED_NUMBERS} PRAGMA application_id = 0;`));
    }
  }

  close(): void {
    this.db.close();
  }

  /** Makes a complete copy while in use, marked as a backup. The file must not exist yet. */
  copyTo(path: string): void {
    this.db.prepare("VACUUM INTO ?").run(path);
    const copy = new DatabaseSync(path);
    try {
      copy.exec(`PRAGMA application_id = ${BACKUP_MARK};`);
    } finally {
      copy.close();
    }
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
        `SELECT t.id, t.name, t.description, t.token, t.owner FROM teams t
         JOIN memberships m ON m.team_id = t.id WHERE m.crew_id = ?`,
      )
      .get(crewId);
    return row ? this.withCoOwners(row as unknown as Omit<Team, "coOwners">) : null;
  }

  private withCoOwners(row: Omit<Team, "coOwners">): Team {
    const coOwners = this.db
      .prepare("SELECT crew_id FROM memberships WHERE team_id = ? AND co_owner = 1 ORDER BY joined_at, rowid")
      .all(row.id) as { crew_id: string }[];
    return { ...row, coOwners: coOwners.map((c) => c.crew_id) };
  }

  /** The creator joins the new team. */
  createTeam(crewId: string, name: string, description: string): Team {
    const team = { id: randomUUID(), name, description, token: newToken(), owner: crewId, coOwners: [] };
    this.transaction(() => {
      this.db
        .prepare("INSERT INTO teams (id, name, description, token, owner, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
        .run(team.id, name, description, team.token, crewId, crewId, Date.now());
      this.addMember(crewId, team.id);
    });
    return team;
  }

  findTeamByToken(token: string): Team | null {
    const row = this.db.prepare("SELECT id, name, description, token, owner FROM teams WHERE token = ?").get(token);
    return row ? this.withCoOwners(row as unknown as Omit<Team, "coOwners">) : null;
  }

  editTeam(id: string, name: string, description: string): void {
    this.db.prepare("UPDATE teams SET name = ?, description = ? WHERE id = ?").run(name, description, id);
  }

  /** The old token stops working. */
  changeToken(teamId: string): void {
    this.db.prepare("UPDATE teams SET token = ? WHERE id = ?").run(newToken(), teamId);
  }

  /** A new owner replaces the current one, who becomes a co-owner, or an ordinary member if `lost`. */
  setRole(teamId: string, crewId: string, role: Role, lost = false): void {
    const coOwner = this.db.prepare("UPDATE memberships SET co_owner = ? WHERE crew_id = ? AND team_id = ?");
    this.transaction(() => {
      if (role === "owner") {
        const { owner } = this.db.prepare("SELECT owner FROM teams WHERE id = ?").get(teamId) as { owner: string };
        coOwner.run(lost ? 0 : 1, owner, teamId);
        this.db.prepare("UPDATE teams SET owner = ? WHERE id = ?").run(crewId, teamId);
      }
      coOwner.run(role === "co-owner" ? 1 : 0, crewId, teamId);
    });
  }

  /** Everyone in every team, for "npm run make-owner". */
  everyone(): { teamId: string; team: string; crewId: string; name: string; role: Role; joinedAt: number }[] {
    const rows = this.db
      .prepare(
        `SELECT t.id AS teamId, t.name AS team, c.id AS crewId, c.name, m.joined_at AS joinedAt,
           CASE WHEN t.owner = c.id THEN 'owner' WHEN m.co_owner THEN 'co-owner' ELSE 'member' END AS role
         FROM memberships m JOIN teams t ON t.id = m.team_id JOIN crew c ON c.id = m.crew_id
         ORDER BY t.created_at, t.id, m.joined_at, m.rowid`,
      )
      .all();
    return rows.map((row) => ({ ...row }) as never);
  }

  private dataVersion = 0;
  /** Whether another program, such as "npm run make-owner", has changed the database since the last call. */
  changedElsewhere(): boolean {
    const { data_version: version } = this.db.prepare("PRAGMA data_version").get() as { data_version: number };
    const changed = this.dataVersion !== 0 && version !== this.dataVersion;
    this.dataVersion = version;
    return changed;
  }

  /**
   * Leaves the team, its groups and private chats. `removed` also ends the phone's login and changes
   * the token, so that they can't come back by themselves. If the owner leaves, the longest-standing
   * co-owner takes over, or else the longest-standing member. The last one to leave deletes the team.
   */
  leaveTeam(crewId: string, removed: boolean): void {
    this.transaction(() => {
      const team = this.teamOf(crewId);
      if (!team) return;
      for (const group of this.groupsOf(crewId)) this.takeOut(group.id, crewId);
      this.dropPrivateChats(crewId);
      this.db.prepare("DELETE FROM memberships WHERE crew_id = ?").run(crewId);
      if (removed) {
        this.db.prepare("UPDATE crew SET secret_hash = ? WHERE id = ?").run(randomBytes(32), crewId);
        this.changeToken(team.id);
      }
      const next = this.db
        .prepare("SELECT crew_id FROM memberships WHERE team_id = ? ORDER BY co_owner DESC, joined_at, rowid LIMIT 1")
        .get(team.id) as { crew_id: string } | undefined;
      if (!next) this.dropTeam(team.id);
      else if (team.owner === crewId) {
        this.db.prepare("UPDATE teams SET owner = ? WHERE id = ?").run(next.crew_id, team.id);
        this.db.prepare("UPDATE memberships SET co_owner = 0 WHERE crew_id = ?").run(next.crew_id);
      }
    });
  }

  /** With its groups and messages. Everyone in it can join or create another team. */
  deleteTeam(id: string): void {
    this.transaction(() => this.dropTeam(id));
  }

  private dropTeam(id: string): void {
    const groups = this.db.prepare("SELECT id FROM groups WHERE team_id = ?").all(id) as { id: string }[];
    for (const group of groups) this.dropGroup(group.id);
    for (const crew of this.crewIn(id)) this.dropPrivateChats(crew.id);
    this.db.prepare("DELETE FROM alerts WHERE team_id = ?").run(id);
    this.db.prepare("DELETE FROM memberships WHERE team_id = ?").run(id);
    this.db.prepare("DELETE FROM teams WHERE id = ?").run(id);
  }

  private dropPrivateChats(crewId: string): void {
    for (const table of ["messages", "read_marks"]) {
      this.db
        .prepare(`DELETE FROM ${table} WHERE chat LIKE 'pair:' || :crew || ':%' OR chat LIKE 'pair:%:' || :crew`)
        .run({ crew: crewId });
    }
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

  groupsOf(crewId: string): Group[] {
    const rows = this.db
      .prepare(
        `SELECT g.id FROM groups g JOIN group_members m ON m.group_id = g.id
         WHERE m.crew_id = ? ORDER BY g.name COLLATE NOCASE, g.id`,
      )
      .all(crewId) as { id: string }[];
    return rows.map((row) => this.group(row.id)!);
  }

  group(id: string): Group | null {
    const row = this.db.prepare("SELECT id, name, colour, owner FROM groups WHERE id = ?").get(id);
    if (!row) return null;
    const members = this.db
      .prepare("SELECT crew_id FROM group_members WHERE group_id = ? ORDER BY rowid")
      .all(id) as { crew_id: string }[];
    return { ...(row as unknown as Omit<Group, "members">), members: members.map((m) => m.crew_id) };
  }

  isInGroup(groupId: string, crewId: string): boolean {
    return !!this.db.prepare("SELECT 1 FROM group_members WHERE group_id = ? AND crew_id = ?").get(groupId, crewId);
  }

  /** The phone chooses the id, so creating the same group twice does nothing the second time. */
  createGroup(id: string, teamId: string, owner: string, name: string, members: string[]): void {
    this.transaction(() => {
      // The least used colour in the team, so that groups are easy to tell apart.
      const used = this.db.prepare("SELECT colour FROM groups WHERE team_id = ?").all(teamId) as { colour: number }[];
      const counts = Array.from({ length: GROUP_COLOURS }, (_, i) => used.filter((g) => g.colour === i).length);
      const colour = counts.indexOf(Math.min(...counts));
      this.db
        .prepare("INSERT INTO groups (id, team_id, name, colour, owner, created_at) VALUES (?, ?, ?, ?, ?, ?)")
        .run(id, teamId, name, colour, owner, Date.now());
      this.insertMembers(id, [owner, ...members]);
    });
  }

  addToGroup(groupId: string, members: string[]): void {
    this.transaction(() => this.insertMembers(groupId, members));
  }

  private insertMembers(groupId: string, members: string[]): void {
    const insert = this.db.prepare(
      `INSERT INTO group_members (group_id, crew_id, joined_seq)
       VALUES (?, ?, (SELECT COALESCE(MAX(seq), 0) FROM messages)) ON CONFLICT DO NOTHING`,
    );
    for (const member of members) insert.run(groupId, member);
  }

  renameGroup(id: string, name: string): void {
    this.db.prepare("UPDATE groups SET name = ? WHERE id = ?").run(name, id);
  }

  /** If the owner leaves, the longest-standing member takes over. The last one to leave deletes the group. */
  removeFromGroup(groupId: string, crewId: string): void {
    this.transaction(() => this.takeOut(groupId, crewId));
  }

  private takeOut(groupId: string, crewId: string): void {
    this.db.prepare("DELETE FROM group_members WHERE group_id = ? AND crew_id = ?").run(groupId, crewId);
    this.db.prepare("DELETE FROM read_marks WHERE chat = ? AND crew_id = ?").run(`group:${groupId}`, crewId);
    const group = this.group(groupId);
    if (!group) return;
    if (group.members.length === 0) this.dropGroup(groupId);
    else if (group.owner === crewId) {
      this.db.prepare("UPDATE groups SET owner = ? WHERE id = ?").run(group.members[0]!, groupId);
    }
  }

  deleteGroup(id: string): void {
    this.transaction(() => this.dropGroup(id));
  }

  private dropGroup(id: string): void {
    this.db.prepare("DELETE FROM messages WHERE chat = ?").run(`group:${id}`);
    this.db.prepare("DELETE FROM read_marks WHERE chat = ?").run(`group:${id}`);
    this.db.prepare("DELETE FROM groups WHERE id = ?").run(id);
  }

  /** Returns the stored message, which is the earlier one if this id was already sent. */
  addMessage(id: string, chat: string, sender: string, text: string): { message: Message; isNew: boolean } {
    const { changes } = this.db
      .prepare("INSERT INTO messages (id, chat, sender, text, sent_at) VALUES (?, ?, ?, ?, ?) ON CONFLICT(id) DO NOTHING")
      .run(id, chat, sender, text, Date.now());
    const row = this.db
      .prepare("SELECT seq, id, chat, sender, text, sent_at AS sentAt FROM messages WHERE id = ?")
      .get(id);
    return { message: { ...row } as unknown as Message, isNew: changes === 1 };
  }

  /** Everything this person may read after `seq`, oldest first. */
  messagesAfter(crewId: string, seq: number, limit: number): Message[] {
    const rows = this.db
      .prepare(
        `SELECT m.seq, m.id, m.chat, m.sender, m.text, m.sent_at AS sentAt FROM messages m
         LEFT JOIN group_members g ON m.chat = 'group:' || g.group_id AND g.crew_id = :crew
         WHERE m.seq > :seq AND (m.seq > g.joined_seq OR m.chat LIKE 'pair:' || :crew || ':%' OR m.chat LIKE 'pair:%:' || :crew)
         ORDER BY m.seq LIMIT :limit`,
      )
      .all({ crew: crewId, seq, limit });
    return rows.map((row) => ({ ...row }) as unknown as Message);
  }

  /** Notes that this person's phone has every message up to `seq`. Returns the new mark, or null if it isn't news. */
  markGot(crewId: string, seq: number): number | null {
    return this.mark(
      `INSERT INTO got_marks (crew_id, seq) SELECT ?, MIN(?, COALESCE(MAX(seq), 0)) FROM messages WHERE true
       ON CONFLICT DO UPDATE SET seq = excluded.seq WHERE excluded.seq > seq RETURNING seq`,
      [crewId, seq],
    );
  }

  /** The same for what they have read in one chat. */
  markRead(crewId: string, chat: string, seq: number): number | null {
    return this.mark(
      `INSERT INTO read_marks (crew_id, chat, seq) SELECT ?, ?, MIN(?, COALESCE(MAX(seq), 0)) FROM messages WHERE true
       ON CONFLICT DO UPDATE SET seq = excluded.seq WHERE excluded.seq > seq RETURNING seq`,
      [crewId, chat, seq],
    );
  }

  private mark(sql: string, values: (string | number)[]): number | null {
    return (this.db.prepare(sql).get(...values) as { seq: number } | undefined)?.seq ?? null;
  }

  /** For all of this person's chats, whose names are still the database's keys. */
  marksFor(crewId: string): Marks {
    const team = this.teamOf(crewId);
    const all = (sql: string) => this.db.prepare(sql).all({ crew: crewId }).map((row) => ({ ...row }) as never);
    const got = team
      ? (this.db
          .prepare("SELECT g.crew_id, g.seq FROM got_marks g JOIN memberships m USING (crew_id) WHERE m.team_id = ?")
          .all(team.id) as { crew_id: string; seq: number }[])
      : [];
    return {
      got: Object.fromEntries(got.map((row) => [row.crew_id, row.seq])),
      reads: all(
        `SELECT chat, crew_id AS crew, seq FROM read_marks WHERE chat LIKE 'pair:' || :crew || ':%'
           OR chat LIKE 'pair:%:' || :crew
           OR chat IN (SELECT 'group:' || group_id FROM group_members WHERE crew_id = :crew)`,
      ),
      joined: all(
        `SELECT 'group:' || group_id AS chat, crew_id AS crew, joined_seq AS seq FROM group_members
         WHERE group_id IN (SELECT group_id FROM group_members WHERE crew_id = :crew)`,
      ),
    };
  }

  /** The phone chooses the id, so sending the same alert again does nothing. Returns whether it's new. */
  addAlert(id: string, teamId: string, sender: string, text: string): boolean {
    this.db.prepare("DELETE FROM alerts WHERE sent_at < ?").run(Date.now() - ALERT_MS);
    const { changes } = this.db
      .prepare("INSERT INTO alerts (id, team_id, sender, text, sent_at) VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING")
      .run(id, teamId, sender, text, Date.now());
    return changes === 1;
  }

  /** The team's alerts that are still going on, newest first. */
  alertsIn(teamId: string): Alert[] {
    const rows = this.db
      .prepare(
        `SELECT id, sender, text, sent_at AS sentAt FROM alerts WHERE team_id = ? AND sent_at > ?
         ORDER BY sent_at DESC, rowid DESC`,
      )
      .all(teamId, Date.now() - ALERT_MS) as unknown as Omit<Alert, "replies">[];
    const replies = this.db.prepare("SELECT crew_id, state FROM alert_replies WHERE alert_id = ? ORDER BY rowid");
    return rows.map((row) => ({
      ...row,
      replies: Object.fromEntries((replies.all(row.id) as never[]).map((r: any) => [r.crew_id, r.state])),
    }));
  }

  /** "On it" stays, even if the same phone then says "seen". */
  replyToAlert(id: string, crewId: string, state: AlertReply): void {
    this.db
      .prepare(
        `INSERT INTO alert_replies (alert_id, crew_id, state) VALUES (?, ?, ?)
         ON CONFLICT DO UPDATE SET state = excluded.state WHERE excluded.state = 'on-it'`,
      )
      .run(id, crewId, state);
  }

  endAlert(id: string): void {
    this.db.prepare("DELETE FROM alerts WHERE id = ?").run(id);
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
