package cl.aik1a.comunidadconectada.notifications;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import com.google.android.gms.tasks.*;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.ServerValue;
import com.google.firebase.messaging.FirebaseMessaging;
import cl.aik1a.comunidadconectada.BuildConfig;
import cl.aik1a.comunidadconectada.CommunityApp;

public final class DeviceTokens {
    private static long generation;
    private static String activeUid;
    private static Task<Void> rotation;

    // Injectable transport for regression tests; emulator builds never call real FCM.
    interface Messaging {
        Task<Void> deleteToken();
        Task<String> getToken();
    }
    private static SharedPreferences preferences(Context c) {
        return c.getSharedPreferences("device", Context.MODE_PRIVATE);
    }
    private static String installation(Context c) {
        SharedPreferences p = preferences(c);
        String id = p.getString("id", null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            p.edit().putString("id", id).commit();
        }
        return id;
    }
    private static boolean current(String uid, long expected) {
        return expected == generation && uid.equals(activeUid) && uid.equals(FirebaseAuth.getInstance().getUid());
    }
    public static synchronized Task<Void> save(Context c, String uid, String token) {
        if (BuildConfig.USE_EMULATORS) return Tasks.forResult(null);
        return refresh(c, uid, token);
    }
    static synchronized Task<Void> refresh(Context c, String uid, String token) {
        if (uid == null || !uid.equals(FirebaseAuth.getInstance().getUid()) ||
            preferences(c).getBoolean("rotate-token", false)) return Tasks.forResult(null);
        // A token refresh can start a new process while the Activity is closed.
        // Restore the authenticated owner only when no persisted retirement is pending.
        if (activeUid == null) activeUid = uid;
        return save(c, uid, token, generation);
    }
    private static synchronized Task<Void> save(Context c, String uid, String token, long expected) {
        if (!current(uid, expected) || preferences(c).getBoolean("rotate-token", false)) return Tasks.forResult(null);
        Map<String,Object> data = new HashMap<>();
        data.put("token", token);data.put("updatedAt", ServerValue.TIMESTAMP);
        return CommunityApp.database().getReference("deviceTokens").child(uid).child(installation(c)).setValue(data);
    }
    public static Task<Void> sync(Context c) {
        if (BuildConfig.USE_EMULATORS) return Tasks.forResult(null);
        return sync(c.getApplicationContext(), new Messaging() {
            public Task<Void> deleteToken() { return FirebaseMessaging.getInstance().deleteToken(); }
            public Task<String> getToken() { return FirebaseMessaging.getInstance().getToken(); }
        });
    }
    static synchronized Task<Void> sync(Context c, Messaging messaging) {
        String uid = FirebaseAuth.getInstance().getUid();
        if (uid == null) return Tasks.forResult(null);
        activeUid = uid;
        long expected = ++generation;
        retryRemovals(c, uid);
        SharedPreferences p = preferences(c);
        Task<Void> ready = Tasks.forResult(null);
        if (p.getBoolean("rotate-token", false)) {
            // Share an in-flight invalidation. A failed deletion remains pending across restarts.
            if (rotation == null || (rotation.isComplete() && !rotation.isSuccessful())) rotation = messaging.deleteToken();
            ready = rotation;
        }
        return ready.onSuccessTask(ignored -> {
            synchronized (DeviceTokens.class) {
                if (!current(uid, expected)) return Tasks.forResult(null);
                if (!p.edit().remove("rotate-token").commit())
                    return Tasks.forException(new IllegalStateException("No se pudo guardar la renovación del dispositivo."));
                rotation = null;
                return messaging.getToken().onSuccessTask(token -> save(c, uid, token, expected));
            }
        });
    }
    public static synchronized Task<Void> remove(Context context) {
        Context c = context.getApplicationContext();
        String uid = FirebaseAuth.getInstance().getUid();
        generation++;activeUid = null;
        if (uid == null) return Tasks.forResult(null);
        SharedPreferences p = preferences(c);
        String retired = uid + "/" + installation(c);
        Set<String> pending = new HashSet<>(p.getStringSet("pending-removals", Collections.emptySet()));
        pending.add(retired);
        // Persist the barrier before local signOut. Do not reuse the previous installation
        // or FCM token for a different account, even if remote cleanup is offline.
        p.edit().putStringSet("pending-removals", pending).putBoolean("rotate-token", true)
            .putString("id", UUID.randomUUID().toString()).commit();
        return removePath(c, retired);
    }
    private static void retryRemovals(Context c, String uid) {
        for (String path : new HashSet<>(preferences(c).getStringSet("pending-removals", Collections.emptySet()))) {
            // RTDB rules only permit cleanup under the authenticated account's own UID.
            if (path.startsWith(uid + "/")) removePath(c, path);
        }
    }
    private static Task<Void> removePath(Context c, String path) {
        Task<Void> task = CommunityApp.database().getReference("deviceTokens").child(path).removeValue();
        task.addOnSuccessListener(ignored -> {
            synchronized (DeviceTokens.class) {
                SharedPreferences p = preferences(c);
                Set<String> pending = new HashSet<>(p.getStringSet("pending-removals", Collections.emptySet()));
                pending.remove(path);
                p.edit().putStringSet("pending-removals", pending).commit();
            }
        });
        return task;
    }
}
