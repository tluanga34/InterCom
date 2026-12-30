// Run with "npm run make-owner", for when the owner's phone is lost or reset. It works while the server runs.
import { existsSync } from "node:fs";
import { join } from "node:path";
import { createInterface } from "node:readline/promises";
import { dataDir } from "../src/setup.ts";
import { Store } from "../src/store.ts";

const path = join(dataDir, "intercomm.db");
if (!existsSync(path)) {
  console.error("There is no InterComm database here yet.");
  process.exit(1);
}
const store = new Store(path);
const people = store.everyone();
people.forEach((person, i) => {
  if (person.teamId !== people[i - 1]?.teamId) console.log(`\n${person.team}`);
  const role = person.role === "member" ? "" : `, ${person.role}`;
  console.log(`  ${i + 1}. ${person.name}${role} (joined ${new Date(person.joinedAt).toLocaleString()})`);
});
const input = createInterface({ input: process.stdin, output: process.stdout });
const answer = people.length ? await input.question("\nNumber of the new owner, or Enter to cancel: ") : "";
input.close();
const chosen = /^\d+$/.test(answer.trim()) ? people[Number(answer) - 1] : undefined;
if (!chosen) console.log("Nothing changed.");
else if (chosen.role === "owner") console.log(`${chosen.name} is already the owner.`);
else {
  store.setRole(chosen.teamId, chosen.crewId, "owner", true);
  console.log(`${chosen.name} now owns ${chosen.team}. The old owner is an ordinary member, and can be removed in the app.`);
}
store.close();
