import { getApp, getApps, initializeApp, type FirebaseApp } from "firebase/app";
import { connectAuthEmulator, getAuth, type Auth } from "firebase/auth";
import { connectDatabaseEmulator, getDatabase, type Database } from "firebase/database";

const firebaseConfig = {
  apiKey: process.env.NEXT_PUBLIC_FIREBASE_API_KEY ?? "",
  authDomain: process.env.NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN ?? "",
  databaseURL: process.env.NEXT_PUBLIC_FIREBASE_DATABASE_URL ?? "",
  projectId: process.env.NEXT_PUBLIC_FIREBASE_PROJECT_ID ?? "",
  storageBucket: process.env.NEXT_PUBLIC_FIREBASE_STORAGE_BUCKET ?? "",
  messagingSenderId: process.env.NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID ?? "",
  appId: process.env.NEXT_PUBLIC_FIREBASE_APP_ID ?? "",
};

let emulatorsConnected = false;

export function isFirebaseConfigured(): boolean {
  return Boolean(
    firebaseConfig.apiKey &&
      !firebaseConfig.apiKey.startsWith("your-") &&
      firebaseConfig.databaseURL &&
      firebaseConfig.projectId,
  );
}

export function getFirebaseClient(): { app: FirebaseApp; auth: Auth; db: Database } {
  const app = getApps().length > 0 ? getApp() : initializeApp(firebaseConfig);
  const auth = getAuth(app);
  const db = getDatabase(app);

  if (!emulatorsConnected && process.env.NEXT_PUBLIC_USE_FIREBASE_EMULATORS === "1") {
    emulatorsConnected = true;
    const authHost = process.env.NEXT_PUBLIC_FIREBASE_AUTH_EMULATOR_HOST || "127.0.0.1:9099";
    const dbHostRaw = process.env.NEXT_PUBLIC_FIREBASE_DB_EMULATOR_HOST || "127.0.0.1:9000";
    const [dbHost, dbPortStr] = dbHostRaw.split(":");
    connectAuthEmulator(auth, `http://${authHost}`, { disableWarnings: true });
    connectDatabaseEmulator(db, dbHost || "127.0.0.1", Number(dbPortStr || 9000));
  }

  return { app, auth, db };
}
