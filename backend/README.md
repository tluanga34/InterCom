# InterComm backend

Runs LiveKit, and stores crew and teams in SQLite. Requires Node 24 on Windows.

1. While online, run once: `npm install`, then `npm run setup` (downloads LiveKit and checks its hash).
2. Connect the laptop to the crew router and reserve a fixed address for it there.
3. Run `npm start`. It prints the server address. The app finds it by itself, or you can type it in.

If it can't tell which network to use, set `LAN_IP`, for example in PowerShell:
`$env:LAN_IP = "192.168.0.10"; npm start`

## Windows Firewall
Phones need these ports on the laptop:
- TCP 8080: backend
- TCP 7880: LiveKit signalling
- UDP 7882: voice
- TCP 7881: voice fallback
- UDP 7883: lets phones find the server

Turn off sleep on the laptop during a shift.

`data/` holds the generated secrets and the database (`intercomm.db`). Don't share it or commit it.

## API
Phones sign up once with `POST /crew`, then send `Authorization: Bearer <id>.<secret>`.
- `POST /crew` `{name}`: sign up. The only time the secret is sent.
- `GET /me`, `PATCH /me` `{name}`: the crew member and their team.
- `POST /teams` `{name, description?}`: create a team and join it.
- `POST /teams/join` `{token}`: join a team.
- `PATCH /team` `{name, description}`, `POST /team/token` (a new token), `DELETE /team`: owner only.
- `DELETE /team/members/:crewId`: leave, or remove someone (owner only). Removing ends their login and changes the token.
- `GET /team/crew`: the team, your groups, and everyone in the team with status `on`, `away` (out of range) or `off`.
- `POST /groups` `{id, name, members}`: create a group. The phone chooses the id, so repeating it is safe.
- `PATCH /groups/:id` `{name}`, `DELETE /groups/:id`: owner only.
- `POST /groups/:id/members` `{members}`: any member can add crew.
- `DELETE /groups/:id/members/:crewId`: leave, or remove someone (owner only).
- `/live`: WebSocket, open while on shift. Close with code 4000 to go off shift; any other ending counts as out of range. The server closes with 4003 when you're no longer in the team.
  - From the server: `{type: "team", team}`, `{type: "crew", crew}` and `{type: "groups", groups}` on every change, `{type: "calls", calls}` on every change, `{type: "messages", messages}`, and `{type: "refused", id, error}`.
  - From the phone: `{type: "sync", after}` first, with the highest message number (`seq`) it has, then `{type: "send", id, chat, text}`. Getting its own message back means delivered.
  - Private calls: the phone sends `{type: "call", id, chat}`, `{type: "answer", id}` or `{type: "end", id}`. Both phones get `{type: "private", call: {id, chat, incoming, answered}}` on every change, and `{type: "private", call: null, ended: {id, reason}}` when it's over.
  - A chat is `group:<group id>` or `crew:<the other person's id>`.
- `POST /calls` `{chat}`: a LiveKit address and token for that chat's call. Starts a group's call if there isn't one. A private call must first be answered over `/live`.

While changing the code, use `npm run dev`: it restarts the backend on each save and keeps calls running.
Changes to the LiveKit settings still need a full restart. Use `npm start` for real use.

Checks: `npm test` and `npm run typecheck`
