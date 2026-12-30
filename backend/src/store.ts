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
  /** Who may edit or delete the team, get a new token and remove people. */
  owner: string;
}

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

const GROUP_COLOURS = 6;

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

  /** Makes a complete copy while in use. The file must not exist yet. */
  copyTo(path: string): void {
    this.db.prepare("VACUUM INTO ?").run(path);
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
    return row ? ({ ...row } as unknown as Team) : null;
  }

  /** The creator joins the new team. */
  createTeam(crewId: string, name: string, description: string): Team {
    const team = { id: randomUUID(), name, description, token: newToken(), owner: crewId };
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
    return row ? ({ ...row } as unknown as Team) : null;
  }

  editTeam(id: string, name: string, description: string): void {
    this.db.prepare("UPDATE teams SET name = ?, description = ? WHERE id = ?").run(name, description, id);
  }

  /** The old token stops working. */
  changeToken(teamId: string): void {
    this.db.prepare("UPDATE teams SET token = ? WHERE id = ?").run(newToken(), teamId);
  }

  /**
   * Leaves the team, its groups and private chats. `removed` also ends the phone's login and changes
   * the token, so that they can't come back by themselves. If the owner leaves, the longest-standing
   * member takes over. The last one to leave deletes the team.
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
        .prepare("SELECT crew_id FROM memberships WHERE team_id = ? ORDER BY joined_at, rowid LIMIT 1")
        .get(team.id) as { crew_id: string } | undefined;
      if (!next) this.dropTeam(team.id);
      else if (team.owner === crewId) {
        this.db.prepare("UPDATE teams SET owner = ? WHERE id = ?").run(next.crew_id, team.id);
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
    this.db.prepare("DELETE FROM memberships WHERE team_id = ?").run(id);
    this.db.prepare("DELETE FROM teams WHERE id = ?").run(id);
  }

  private dropPrivateChats(crewId: string): void {
    this.db
      .prepare("DELETE FROM messages WHERE chat LIKE 'pair:' || :crew || ':%' OR chat LIKE 'pair:%:' || :crew")
      .run({ crew: crewId });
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
