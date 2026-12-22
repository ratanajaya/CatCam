// Owner PC only. Excluded from the service image. Neither phone receives admin credentials.
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { deleteApp, initializeApp, type App } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getDatabase } from "firebase-admin/database";

const valid = /^[A-Za-z0-9_-]{1,128}$/;

export async function authorize(app: App, station: string, controller: string) {
  if (!valid.test(station) || !valid.test(controller) || station === controller) throw Error("Invalid device IDs");
  const accounts = await getAuth(app).getUsers([{ uid: station }, { uid: controller }]);
  if (accounts.users.length !== 2 || accounts.users.some(u => u.disabled || u.providerData.length || u.email || u.phoneNumber)) {
    throw Error("Expected two active device identities");
  }
  const ref = getDatabase(app).ref("stations").child(station);
  const result = await ref.transaction(value => {
    // RTDB may start with a null local cache. Compare-and-set prevents two installs
    // racing, and a repeated installation must leave an existing session untouched.
    if (value?.grant) return value.grant.controllerId === controller ? value : undefined;
    const next = { ...value, grant: { controllerId: controller } };
    delete next.ticket;
    delete next.challenge;
    delete next.pending;
    delete next.feed;
    return next;
  }, undefined, false);
  if (!result.committed) throw Error("Station already has a different Controller. Access was preserved.");
}

const local = (name: string) => fileURLToPath(new URL("../build/" + name, import.meta.url));
function adb(serial: string, ...args: string[]) {
  if (!serial || !/^[a-zA-Z0-9._:-]+$/.test(serial)) throw Error("Select an explicit ADB device");
  return execFileSync("adb", ["-s", serial, ...args], {
    encoding: "utf8", windowsHide: true, timeout: 120_000, stdio: ["ignore", "pipe", "pipe"],
  }).trim();
}

function readDevice(phone: string, role: string, ...args: string[]) {
  const reply = adb(phone, "shell", "am", "broadcast", "--user", "0",
    "-a", "com.catcam.INSTALL", "-n", "com.catcam." + role + "/com.catcam.shared.InstallationReceiver", ...args);
  return installationReply(reply);
}

export function installationReply(reply: string) {
  return reply.match(/data="catcam\/([a-zA-Z0-9_-]{1,128})\/([a-zA-Z0-9_-]{0,128})"/);
}

async function install(phone: string, role: "controller" | "station") {
  const model = adb(phone, "shell", "getprop", "ro.product.model");
  if (role === "station" ? model !== "RMX3760" : !/^SM-A266[A-Z0-9/]*$/.test(model)) {
    throw Error("Unexpected phone model");
  }
  const apk = role === "station" ? "catcam-station-v11.apk" : "catcam-controller-v3.apk";
  const pkg = "com.catcam." + role;
  const digest = createHash("sha256").update(readFileSync(local(apk))).digest("hex");
  function installed() {
    if (!adb(phone, "shell", "pm", "list", "packages", pkg).split(/\r?\n/).includes("package:" + pkg)) return false;
    const path = adb(phone, "shell", "pm", "path", pkg).match(/^package:(\/data\/app\/[a-zA-Z0-9_~=./-]+\/base\.apk)$/m)?.[1];
    return path && adb(phone, "shell", "sha256sum", path).startsWith(digest + " ");
  }
  if (!installed() && (!adb(phone, "install", "-r", local(apk)).includes("Success") || !installed())) {
    throw Error("Installation failed");
  }
  adb(phone, "shell", "am", "start", "-W", "-n", "com.catcam." + role + "/com.catcam.shared.RuntimeActivity");
  for (let i = 0; i < 45; i++) {
    const reply = readDevice(phone, role);
    if (reply?.[1]) return { uid: reply[1], current: reply[2] };
    await new Promise(resolve => setTimeout(resolve, 1000));
  }
  throw Error("Waiting for phone identity timed out. Check connectivity.");
}

export async function finishInstallation(app: App, station: string, controller: { uid: string, current?: string },
    restore: boolean, save: (station: string, uid: string) => RegExpMatchArray | null) {
  if (controller.current && controller.current !== station) throw Error("Another Station is already saved");
  if (!controller.current || restore) await authorize(app, station, controller.uid);
  else {
    // An ordinary update must never restore deliberately revoked access.
    const grant = await getDatabase(app).ref("stations").child(station).child("grant/controllerId").get();
    if (grant.val() !== controller.uid) throw Error("Controller access has been removed");
  }
  const confirmed = save(station, controller.uid);
  if (confirmed?.[1] !== controller.uid || confirmed[2] !== station) throw Error("Retry to finish Controller setup");
}

// This file contains only a public address. It cannot authorize a camera session.
export function stationAddress(file: string, projectId: string, uid?: string): string {
  if (uid && valid.test(uid) && !existsSync(file)) {
    writeFileSync(file, JSON.stringify({ projectId, uid }), { flag: "wx" });
  }
  const saved = JSON.parse(readFileSync(file, "utf8"));
  if (saved.projectId !== projectId || typeof saved.uid !== "string" || !valid.test(saved.uid) ||
      (uid !== undefined && saved.uid !== uid)) throw Error("Station address mismatch");
  return saved.uid;
}

async function run() {
  const [, , action, first, second] = process.argv;
  if (!first || !["station", "controller", "phones", "peer"].includes(action ?? "") ||
      (action === "phones" && (!second || first === second))) throw Error("Select devices explicitly");
  const config = JSON.parse(readFileSync(local("hosted-client.json"), "utf8"));
  if (process.env.FIREBASE_AUTH_EMULATOR_HOST || process.env.FIREBASE_DATABASE_EMULATOR_HOST ||
      !/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(config.projectId) || config.projectId.startsWith("demo-") ||
      !/^https:\/\/[a-z0-9-]+\.(firebaseio\.com|[a-z0-9-]+\.firebasedatabase\.app)$/.test(config.databaseUrl)) {
    throw Error("Hosted project required");
  }
  const file = local("personal-station.json");
  const stationId = action === "controller"
    ? stationAddress(file, config.projectId)
    : (await install(first, "station")).uid;
  if (action === "station") {
    stationAddress(file, config.projectId, stationId);
    console.log("Station installed. Address verified on this PC. Existing access preserved.");
    return;
  }
  const app = initializeApp({ projectId: config.projectId, databaseURL: config.databaseUrl });
  try {
    if (action === "peer") {
      // The headless check passes only the temporary Controller UID on stdin.
      await authorize(app, stationId, readFileSync(0, "utf8").trim());
      console.log(stationId);
      return;
    }
    const galaxy = action === "controller" ? first : second!;
    const controller = await install(galaxy, "controller");
    await finishInstallation(app, stationId, controller, process.argv[action === "controller" ? 4 : 5] === "--restore-access",
      (target, uid) => readDevice(galaxy, "controller", "--es", "station", target, "--es", "controller", uid));
    console.log("Station and Controller installed. Open Live View.");
  } finally {
    await deleteApp(app);
  }
}

if (import.meta.main) run().catch(() => {
  console.error("Setup incomplete. Check device models, USB access, internet, owner cloud credentials and existing access.");
  process.exitCode = 1;
});
