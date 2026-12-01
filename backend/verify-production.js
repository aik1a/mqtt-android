/**
 * Safe read-only production preflight. No service-account JSON or FCM token is
 * written to Git, artifacts, or console. FCM uses validateOnly (dry run).
 *
 * Required:
 *   GOOGLE_APPLICATION_CREDENTIALS=/private/service-account.json
 *   FIREBASE_DATABASE_URL=https://YOUR-INSTANCE.firebasedatabase.app
 * Optional:
 *   FCM_TEST_TOKEN=<token of an enrolled test installation>
 *
 * Real delivery still requires the actual announcement workflow and devices.
 */
import { initializeApp, applicationDefault, deleteApp } from 'firebase-admin/app';
import { getDatabase } from 'firebase-admin/database';
import { getMessaging } from 'firebase-admin/messaging';

const url = process.env.FIREBASE_DATABASE_URL;
if (!url || !/^https:\/\/[^/]+\.(firebaseio\.com|firebasedatabase\.app)\/?$/.test(url)) {
  console.error('PREFLIGHT_BLOCKED: FIREBASE_DATABASE_URL missing or invalid');
  process.exit(2);
}
if (process.env.FIREBASE_DATABASE_EMULATOR_HOST || process.env.FIREBASE_AUTH_EMULATOR_HOST) {
  console.error('PREFLIGHT_BLOCKED: emulator variables are present; refusing production probe');
  process.exit(2);
}
let app;
try {
  app = initializeApp({ credential: applicationDefault(), databaseURL: url }, 'production-preflight');
  const users = await getDatabase(app).ref('users').limitToFirst(1).get();
  console.log('RTDB_ADMIN_READ=PASS (returned child count:', users.numChildren(), ')');
  const token = process.env.FCM_TEST_TOKEN;
  if (token) {
    await getMessaging(app).send({
      token, data: {communityId:'comunidad01',announcementId:'preflight-no-real-announcement'},
      android: {priority:'high'}
    }, true); // validateOnly: never deliver this synthetic notification.
    console.log('FCM_VALIDATE_ONLY=PASS');
  } else {
    console.log('FCM_VALIDATE_ONLY=NOT_RUN (set FCM_TEST_TOKEN for a test device)');
  }
  console.log('PRODUCTION_PREFLIGHT=PASS (not evidence of delivery to Android)');
} catch (error) {
  console.error('PRODUCTION_PREFLIGHT=FAIL', error.code ?? error.name ?? 'unknown');
  process.exitCode = 1;
} finally {
  if (app) {
    await getDatabase(app).goOffline();
    await deleteApp(app);
  }
}
