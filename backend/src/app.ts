import { createServer, type IncomingMessage, type Server } from "node:http";
import { signedIn } from "./auth.ts";
import type { Secrets } from "./config.ts";
import { HttpError, readJson, send, text } from "./http.ts";
import { startLive } from "./live.ts";
import { normaliseToken, type Store } from "./store.ts";
import { voiceTestToken } from "./voiceTest.ts";

type Handler = (req: IncomingMessage) => unknown;

export function createApp(store: Store, secrets: Secrets, livekitUrl: string): Server {
  const routes: Record<string, Handler> = {
    "GET /health": () => ({ ok: true }),
    "POST /token": async (req) => voiceTestToken(await readJson(req), secrets, livekitUrl),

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

    /** The crew list for a phone that is off shift. On shift it arrives over /live. */
    "GET /team/crew": (req) => {
      const team = store.teamOf(signedIn(store, req).id);
      if (!team) throw new HttpError(403, "Join a team first");
      return { crew: live.crewOf(team.id) };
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
  };

  const server = createServer(async (req, res) => {
    try {
      const route = routes[`${req.method} ${req.url}`];
      if (!route) throw new HttpError(404, "Not found");
      send(res, 200, await route(req));
    } catch (err) {
      if (!(err instanceof HttpError)) console.error(err);
      if (res.headersSent) return;
      if (err instanceof HttpError) send(res, err.status, { error: err.message });
      else send(res, 500, { error: "Server error" });
    }
  });
  const live = startLive(server, store);
  return server;
}
