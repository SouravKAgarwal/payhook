#!/usr/bin/env node
/**
 * Bootstrap helper for granting/revoking App Developer SDUI Studio access in Firebase RTDB
 * (`app_config/developer_admins/<uid> = true`) and optionally seeding `app_config/sdui/published`.
 *
 * Usage (Emulator):
 *   node scripts/seed-developer-admin.mjs --uid <FIREBASE_AUTH_UID> --emulator
 *
 * Usage (Production via FIREBASE_TOKEN / firebase CLI login):
 *   node scripts/seed-developer-admin.mjs --uid <FIREBASE_AUTH_UID> --seed-bundle
 */
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const args = process.argv.slice(2);
const uidIndex = args.indexOf("--uid");
const uid = uidIndex >= 0 ? args[uidIndex + 1] : null;
const useEmulator = args.includes("--emulator");
const seedBundle = args.includes("--seed-bundle");

if (!uid) {
  console.error("Usage: node scripts/seed-developer-admin.mjs --uid <AUTH_UID> [--emulator] [--seed-bundle]");
  process.exit(1);
}

if (!/^[A-Za-z0-9_:-]+$/.test(uid)) {
  console.error(`Invalid --uid value: "${uid}"`);
  process.exit(1);
}

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const adminWebRoot = path.resolve(scriptDir, "..");
const repoRoot = path.resolve(adminWebRoot, "..");
const bundlePath = path.join(adminWebRoot, "src/lib/sdui/default_bundle.json");

if (useEmulator) {
  const dbBase = "http://127.0.0.1:9000";
  const ns = "payhook-shared-20261203-default-rtdb";
  await fetch(`${dbBase}/app_config/developer_admins/${encodeURIComponent(uid)}.json?ns=${ns}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json", Authorization: "Bearer owner" },
    body: "true",
  });
  console.log(`Granted emulator developer admin to uid=${uid}`);
  if (seedBundle && fs.existsSync(bundlePath)) {
    const raw = fs.readFileSync(bundlePath, "utf8");
    await fetch(`${dbBase}/app_config/sdui/published.json?ns=${ns}`, {
      method: "PUT",
      headers: { "Content-Type": "application/json", Authorization: "Bearer owner" },
      body: raw,
    });
    console.log("Seeded emulator app_config/sdui/published from default_bundle.json");
  }
  process.exit(0);
}

function runFirebaseCli(cliArgs) {
  const fullArgs = ["-y", "firebase-tools@latest", ...cliArgs];
  if (process.platform === "win32") {
    execFileSync(
      process.env.ComSpec || "cmd.exe",
      ["/d", "/c", "npx", ...fullArgs],
      { cwd: repoRoot, stdio: "inherit" },
    );
    return;
  }
  execFileSync("npx", fullArgs, { cwd: repoRoot, stdio: "inherit" });
}

runFirebaseCli([
  "database:set",
  `/app_config/developer_admins/${uid}`,
  "--data",
  "true",
  "--force",
  "--project",
  "payhook-shared-20261203",
]);

if (seedBundle && fs.existsSync(bundlePath)) {
  runFirebaseCli([
    "database:set",
    "/app_config/sdui/published",
    bundlePath,
    "--force",
    "--project",
    "payhook-shared-20261203",
  ]);
}
console.log(`Successfully granted developer admin to uid=${uid}`);
