# InterComm backend

Runs LiveKit, and stores crew and teams in SQLite. Requires Node 24 on Windows.

1. While online, run once: `npm install`, then `npm run setup` (downloads LiveKit and checks its hash).
2. Connect the laptop to the crew router and reserve a fixed address for it there.
3. Run `npm start`. It prints the server address and join code to enter in the app.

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
- `GET /team/crew`: everyone in the team, with status `on`, `away` (out of range) or `off`.
- `/live`: WebSocket, open while on shift. Sends `{type: "crew", crew}` on every change. Close with code 4000 to go off shift; any other ending counts as out of range.
- `POST /token`: the phase 1 voice test. Phase 5 replaces it.

While changing the code, use `npm run dev`: it restarts the backend on each save and keeps calls running.
Changes to the LiveKit settings still need a full restart. Use `npm start` for real use.

Checks: `npm test` and `npm run typecheck`
