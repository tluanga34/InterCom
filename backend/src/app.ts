import { createServer, type IncomingMessage, type Server } from "node:http";
import { signedIn } from "./auth.ts";
import { Calls, callToken, type Media } from "./calls.ts";
import { chatKey, readers } from "./chat.ts";
import type { Secrets } from "./config.ts";
import { HttpError, readJson, send, text } from "./http.ts";
import { startLive } from "./live.ts";
import { currentRelease, serveDownload } from "./release.ts";
import { serveStatus, type StatusReport } from "./status.ts";
import { normaliseToken, type Crew, type Group, type Store, type Team } from "./store.ts";

/** `id` and `member` come from the ":id" and ":member" parts of the route. */
export type App = Server & { anyoneOnShift(): boolean };
type Handler = (req: IncomingMessage, params: { id: string; member: string }) => unknown;

export function createApp(store: Store, secrets: Secrets, livekitUrl: string, media?: Media, appDir = ""): App {
  function inTeam(req: IncomingMessage): { crew: Crew; team: Team } {
    const crew = signedIn(store, req);
    const team = store.teamOf(crew.id);
    if (!team) throw new HttpError(403, "Join a team first");
    return { crew, team };
  }
  function ownTeam(req: IncomingMessage): { crew: Crew; team: Team } {
    const found = inTeam(req);
    if (found.team.owner !== found.crew.id) throw new HttpError(403, "Only the team's owner can do that");
    return found;
  }
  /** For the owner and co-owners. */
  function manageTeam(req: IncomingMessage): { crew: Crew; team: Team } {
    const found = inTeam(req);
    if (found.team.owner !== found.crew.id && !found.team.coOwners.includes(found.crew.id)) {
      throw new HttpError(403, "Only the team's owner and co-owners can do that");
    }
    return found;
  }
  /** The signed-in person and one of their groups. */
  function inGroup(req: IncomingMessage, id: string): { crew: Crew; group: Group } {
    const crew = signedIn(store, req);
    const group = store.group(id);
    if (!group?.members.includes(crew.id)) throw new HttpError(404, "You're not in that group");
    return { crew, group };
  }
  function ownGroup(req: IncomingMessage, id: string): { crew: Crew; group: Group } {
    const found = inGroup(req, id);
    if (found.group.owner !== found.crew.id) throw new HttpError(403, "Only the group's owner can do that");
    return found;
  }
  function teamMembers(teamId: string, ids: unknown): string[] {
    const crew = new Set(store.crewIn(teamId).map((c) => c.id));
    if (!Array.isArray(ids) || !ids.every((id) => crew.has(id))) throw new HttpError(400, "Choose crew from your team");
    return ids;
  }

  const routes: Record<string, Handler> = {
    "GET /health": () => ({ ok: true }),

    /** The newest app this server has, or null. */
    "GET /app": () => ({ release: currentRelease(appDir) }),

    /** Signs up a phone. The reply is the only time the secret is sent. */
    "POST /crew": async (req) => store.addCrew(text(await readJson(req), "name", 40)),

    "GET /me": (req) => {
      const crew = signedIn(store, req);
      return { ...crew, team: store.teamOf(crew.id) };
    },
    "PATCH /me": async (req) => {
      const crew = signedIn(store, req);
      const name = text(await readJson(req), "name", 40);
      store.renameCrew(crew.id, name);
      const team = store.teamOf(crew.id);
      if (team) live.teamChanged(team.id);
      return { id: crew.id, name, team };
    },

    /** The team, crew and groups for a phone that is off shift. On shift they arrive over /live. */
    "GET /team/crew": (req) => {
      const { crew, team } = inTeam(req);
      return { team, crew: live.crewOf(team.id), groups: store.groupsOf(crew.id) };
    },

    "POST /teams": async (req) => {
      const crew = signedIn(store, req);
      const body = await readJson(req);
      const name = text(body, "name", 40);
      const description = text(body, "description", 200, true);
      if (store.teamOf(crew.id)) throw new HttpError(409, "You're already in a team");
      return store.createTeam(crew.id, name, description);
    },
    "POST /teams/join": async (req) => {
      const crew = signedIn(store, req);
      const team = store.findTeamByToken(normaliseToken(text(await readJson(req), "token", 40)));
      if (!team) throw new HttpError(404, "No team has that token");
      const current = store.teamOf(crew.id);
      if (current && current.id !== team.id) throw new HttpError(409, "You're already in another team");
      // Joining twice is fine, such as after a lost reply.
      if (!current) {
        store.addMember(crew.id, team.id);
        live.teamChanged(team.id);
      }
      return team;
    },

    "PATCH /team": async (req) => {
      const { crew, team } = manageTeam(req);
      const body = await readJson(req);
      store.editTeam(team.id, text(body, "name", 40), text(body, "description", 200, true));
      live.teamEdited(team.id);
      return store.teamOf(crew.id);
    },
    "POST /team/token": (req) => {
      const { crew, team } = manageTeam(req);
      store.changeToken(team.id);
      live.teamEdited(team.id);
      return store.teamOf(crew.id);
    },
    "DELETE /team": async (req) => {
      const { team } = ownTeam(req);
      const crew = store.crewIn(team.id).map((member) => member.id);
      const groups = new Map(crew.flatMap((id) => store.groupsOf(id)).map((group) => [group.id, group]));
      store.deleteTeam(team.id);
      live.drop(crew);
      await Promise.all([...groups.values()].flatMap((g) => g.members.map((id) => calls.remove(`group:${g.id}`, id))));
      return { ok: true };
    },
    /** Makes someone the owner, a co-owner or an ordinary member. The owner who hands over becomes a co-owner. */
    "PATCH /team/members/:member": async (req, { member }) => {
      const { crew, team } = ownTeam(req);
      const { role } = await readJson(req);
      if (role !== "owner" && role !== "co-owner" && role !== "member") throw new HttpError(400, "Invalid role");
      if (member === crew.id) throw new HttpError(400, "Choose someone else as the owner first");
      if (store.teamOf(member)?.id !== team.id) throw new HttpError(404, "They're no longer in the team");
      store.setRole(team.id, member, role);
      live.teamEdited(team.id);
      return store.teamOf(crew.id);
    },
    /** Leave, or remove someone. Only the owner can remove a co-owner. */
    "DELETE /team/members/:member": async (req, { member }) => {
      const { crew, team } = inTeam(req);
      const removed = member !== crew.id;
      if (removed && (member === team.owner || team.coOwners.includes(member))) ownTeam(req);
      else if (removed) manageTeam(req);
      if (store.teamOf(member)?.id !== team.id) throw new HttpError(404, "They're no longer in the team");
      const groups = store.groupsOf(member);
      store.leaveTeam(member, removed);
      live.drop([member]);
      live.teamEdited(team.id);
      live.teamChanged(team.id);
      live.groupsChanged(store.crewIn(team.id).map((c) => c.id));
      await Promise.all(groups.map((group) => calls.remove(`group:${group.id}`, member)));
      return { ok: true };
    },

    /** The phone chooses the id, so trying again after a lost reply is safe. */
    "POST /groups": async (req) => {
      const crew = signedIn(store, req);
      const body = await readJson(req);
      const { team } = inTeam(req);
      const name = text(body, "name", 30);
      const { id } = body;
      if (typeof id !== "string" || !/^[\w-]{16,64}$/.test(id)) throw new HttpError(400, "Invalid group id");
      const members = teamMembers(team.id, body.members);
      if (!store.group(id)) {
        store.createGroup(id, team.id, crew.id, name, members);
        live.groupsChanged(store.group(id)!.members);
      }
      return inGroup(req, id).group;
    },
    "PATCH /groups/:id": async (req, { id }) => {
      const { group } = ownGroup(req, id);
      store.renameGroup(id, text(await readJson(req), "name", 30));
      live.groupsChanged(group.members);
      return store.group(id);
    },
    "DELETE /groups/:id": async (req, { id }) => {
      const { group } = ownGroup(req, id);
      await Promise.all(group.members.map((member) => calls.remove(`group:${id}`, member)));
      store.deleteGroup(id);
      live.groupsChanged(group.members);
      return { ok: true };
    },
    "POST /groups/:id/members": async (req, { id }) => {
      const { crew } = inGroup(req, id);
      store.addToGroup(id, teamMembers(store.teamOf(crew.id)!.id, (await readJson(req)).members));
      const group = store.group(id)!;
      live.groupsChanged(group.members);
      return group;
    },
    /** Leave, or remove someone. */
    "DELETE /groups/:id/members/:member": async (req, { id, member }) => {
      const { crew, group } = inGroup(req, id);
      if (member !== crew.id) ownGroup(req, id);
      store.removeFromGroup(id, member);
      await calls.remove(`group:${id}`, member);
      live.groupsChanged(group.members);
      return { ok: true };
    },

    /** Starts the group's call, or joins it if there is one. A private call must first be answered over /live. */
    "POST /calls": async (req) => {
      const crew = signedIn(store, req);
      const room = chatKey(store, crew.id, (await readJson(req)).chat);
      if (room.startsWith("pair:") && !live.inPrivateCall(room)) throw new HttpError(403, "That call has ended");
      return { url: livekitUrl, token: await callToken(crew, room, secrets) };
    },
  };
  const patterns = Object.entries(routes).map(([route, handler]) => ({
    pattern: new RegExp(`^${route.replace(/:(\w+)/g, "(?<$1>[\\w-]+)")}$`),
    handler,
  }));
  const find = (request: string) => {
    for (const { pattern, handler } of patterns) {
      const match = pattern.exec(request);
      if (match) return { handler, params: { id: "", member: "", ...match.groups } };
    }
    throw new HttpError(404, "Not found");
  };

  const server = createServer(async (req, res) => {
    try {
      if (serveDownload(req, res, appDir) || serveStatus(req, res, report)) return;
      const { handler, params } = find(`${req.method} ${req.url}`);
      send(res, 200, await handler(req, params));
    } catch (err) {
      if (!(err instanceof HttpError)) console.error(err);
      if (res.headersSent) return;
      if (err instanceof HttpError) send(res, err.status, { error: err.message });
      else send(res, 500, { error: "Server error" });
    }
  });
  const calls = new Calls(store, media);
  const live = startLive(server, store, calls);

  function report(): StatusReport {
    const teams = new Map(store.everyone().map((person) => [person.teamId, person.team]));
    return {
      voice: calls.working ? "Working" : "Not answering",
      groupCalls: calls.count,
      latest: currentRelease(appDir)?.name ?? null,
      teams: [...teams].map(([id, name]) => ({
        name,
        crew: live.crewOf(id).map((crew) => ({ name: crew.name, status: crew.status, phone: live.phone(crew.id) })),
      })),
    };
  }

  async function followCalls(): Promise<void> {
    if (store.changedElsewhere()) {
      for (const teamId of new Set(store.everyone().map((person) => person.teamId))) live.teamEdited(teamId);
    }
    const changed = await calls.refresh();
    live.callsChanged([...new Set(changed.flatMap((key) => readers(store, key)))]);
    if (server.listening) setTimeout(followCalls, 1_000).unref();
  }
  if (media) server.on("listening", followCalls);
  return Object.assign(server, { anyoneOnShift: () => live.anyoneOnShift() });
}
