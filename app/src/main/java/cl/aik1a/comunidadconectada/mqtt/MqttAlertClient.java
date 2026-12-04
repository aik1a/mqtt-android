package cl.aik1a.comunidadconectada.mqtt;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.FirebaseDatabase;
import org.eclipse.paho.client.mqttv3.IMqttActionListener;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import cl.aik1a.comunidadconectada.R;
import cl.aik1a.comunidadconectada.data.AlertRepository;
import cl.aik1a.comunidadconectada.ui.MainActivity;

/**
 * MQTT 3.1.1 transport for live events only.
 * Broker ACL must independently enforce publisher UID and community membership.
 */
public final class MqttAlertClient {
    public interface Events { void status(String message); }
    private final Context context;
    private final Events events;
    private final AlertRepository records;
    private MqttAsyncClient client;
    private String communityId;
    private String currentUid;
    private volatile long session;
    private static final Object NOTICE_LOCK = new Object();

    public MqttAlertClient(Context context, AlertRepository records, Events events) {
        this.context = context.getApplicationContext();
        this.records = records;
        this.events = events;
    }

    public boolean connected() { return client != null && client.isConnected(); }

    public synchronized void connect(String uri, String user, String password, String cid, String uid) throws MqttException {
        if (uri == null || !uri.matches("ssl://[A-Za-z0-9.-]+:[0-9]{2,5}"))
            throw new IllegalArgumentException("Usa una dirección TLS ssl://servidor:8883.");
        if (user == null || user.trim().isEmpty() || password == null || password.isEmpty())
            throw new IllegalArgumentException("Se requieren credenciales individuales del broker.");
        if (cid == null || !cid.matches("[A-Za-z0-9_-]{1,64}") ||
            uid == null || !uid.equals(FirebaseAuth.getInstance().getUid()))
            throw new IllegalArgumentException("Sesión o comunidad inválida.");
        close();
        this.communityId = cid;
        this.currentUid = uid;
        String clientId = "cc-" + UUID.randomUUID().toString().substring(0, 18);
        client = new MqttAsyncClient(uri, clientId, new MemoryPersistence());
        client.setCallback(new MqttCallbackExtended() {
            @Override public void connectComplete(boolean reconnect, String serverURI) {
                events.status(reconnect ? "MQTT reconectado; reanudando suscripción…" : "MQTT conectado.");
                subscribe();
            }
            @Override public void connectionLost(Throwable cause) {
                events.status("MQTT desconectado; reconexión automática pendiente.");
            }
            @Override public void messageArrived(String topic, MqttMessage message) {
                receive(topic, message);
            }
            @Override public void deliveryComplete(IMqttDeliveryToken token) { }
        });
        MqttConnectOptions options = new MqttConnectOptions();
        options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
        options.setUserName(user);
        options.setPassword(password.toCharArray()); // Never persisted or logged.
        options.setAutomaticReconnect(true);
        options.setCleanSession(true);
        options.setConnectionTimeout(10);
        options.setKeepAliveInterval(30);
        client.connect(options, null, new IMqttActionListener() {
            @Override public void onSuccess(IMqttToken token) { events.status("MQTT autenticado por TLS."); }
            @Override public void onFailure(IMqttToken token, Throwable cause) {
                events.status("No se pudo conectar al broker. Comprueba TLS, usuario y permisos.");
            }
        });
    }

    private void subscribe() {
        MqttAsyncClient current = client;
        if (current == null || !current.isConnected()) return;
        try {
            current.subscribe("comunidades/" + communityId + "/alertas/+", 1, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken t) { events.status("Escuchando alertas de la comunidad."); }
                @Override public void onFailure(IMqttToken t, Throwable e) { events.status("El broker rechazó la suscripción; revisa su ACL."); }
            });
        } catch (MqttException e) {
            events.status("No se pudo suscribir a las alertas.");
        }
    }

    public void publish(String cid, String uid, String id, String name, String home, long when) {
        if (!connected() || !uid.equals(currentUid) || !cid.equals(communityId)) {
            records.delivery(cid, id, "error");
            events.status("MQTT desconectado. Abre la alerta y reintenta con el mismo ID.");
            return;
        }
        try {
            JSONObject payload = new JSONObject();
            payload.put("id", id); payload.put("communityId", cid);
            payload.put("uid", uid); payload.put("name", name);
            payload.put("home", home); payload.put("createdAt", when);
            payload.put("state", "active");
            MqttMessage message = new MqttMessage(payload.toString().getBytes(StandardCharsets.UTF_8));
            message.setQos(1);
            message.setRetained(false);
            client.publish("comunidades/" + cid + "/alertas/" + uid, message, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) {
                    records.delivery(cid, id, "sent");
                    events.status("Alarma aceptada por el broker. La lectura de residentes se confirma aparte.");
                }
                @Override public void onFailure(IMqttToken token, Throwable e) {
                    records.delivery(cid, id, "error");
                    events.status("Falló el envío MQTT. Puedes reintentar la misma alarma.");
                }
            });
        } catch (Exception e) {
            records.delivery(cid, id, "error");
            events.status("No se pudo publicar la alarma.");
        }
    }

    private void receive(String topic, MqttMessage message) {
        if (message == null || message.getPayload().length > 4096) return;
        long receivedSession = session;
        String cid = communityId, self = FirebaseAuth.getInstance().getUid();
        if (self == null || cid == null || !self.equals(currentUid)) return;
        try {
            JSONObject event = new JSONObject(new String(message.getPayload(), StandardCharsets.UTF_8));
            String id = event.optString("id"), uid = event.optString("uid");
            if (!id.matches("[-A-Za-z0-9_]{1,128}") || !uid.matches("[-A-Za-z0-9_]{1,128}") ||
                !cid.equals(event.optString("communityId")) ||
                !topic.equals("comunidades/" + cid + "/alertas/" + uid)) return;
            records.alert(cid, id).get().addOnSuccessListener(snapshot -> {
                if (receivedSession != session || !self.equals(currentUid) || !cid.equals(communityId) ||
                    !self.equals(FirebaseAuth.getInstance().getUid()) ||
                    !snapshot.exists() || !id.equals(snapshot.child("id").getValue(String.class)) ||
                    !uid.equals(snapshot.child("uid").getValue(String.class)) ||
                    !cid.equals(snapshot.child("communityId").getValue(String.class))) return;
                String state = snapshot.child("state").getValue(String.class);
                if (!"active".equals(state)) return;
                String name = snapshot.child("name").getValue(String.class);
                String home = snapshot.child("home").getValue(String.class);
                if (name == null || home == null) return;
                synchronized (this) {
                    if (receivedSession != session || !self.equals(FirebaseAuth.getInstance().getUid())) return;
                    notifyOnce(cid + "/" + self + "/" + uid + "/" + id, cid, id, name, home);
                }
            });
        } catch (Exception ignored) {
            // Malformed payloads must never trigger a local notification.
        }
    }

    // Called only after canonical RTDB and session validation. Serialize check/post/record
    // across clients so concurrent QoS 1 callbacks cannot both post the same notice.
    boolean notifyOnce(String key, String cid, String id, String name, String home) {
        synchronized (NOTICE_LOCK) {
            SharedPreferences seen = context.getSharedPreferences("handled-alerts", Context.MODE_PRIVATE);
            if (seen.contains(key) || !notifyAlert(cid, id, name, home)) return false;
            markSeen(key);
            return true;
        }
    }

    private void markSeen(String key) {
        SharedPreferences seen = context.getSharedPreferences("handled-alerts", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = seen.edit().putLong(key, System.currentTimeMillis());
        Map<String, ?> entries = seen.getAll();
        if (entries.size() >= 200) {
            List<Map.Entry<String, ?>> sorted = new ArrayList<>(entries.entrySet());
            Collections.sort(sorted, Comparator.comparingLong(a -> a.getValue() instanceof Long ? (Long) a.getValue() : 0L));
            for (int i = 0; i < sorted.size() - 198; i++) editor.remove(sorted.get(i).getKey());
        }
        editor.apply();
    }

    private boolean notifyAlert(String cid, String id, String name, String home) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel("community_alerts",
                "Alertas comunitarias", NotificationManager.IMPORTANCE_HIGH));
            NotificationChannel channel = manager.getNotificationChannel("community_alerts");
            if (channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
            if (Build.VERSION.SDK_INT >= 28 && channel.getGroup() != null) {
                android.app.NotificationChannelGroup group = manager.getNotificationChannelGroup(channel.getGroup());
                if (group != null && group.isBlocked()) return false;
            }
        }
        Intent open = new Intent(context, MainActivity.class)
            .putExtra("alertId", id).putExtra("communityId", cid)
            .setData(android.net.Uri.parse("comunidad://alert/" + cid + "/" + id))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(context, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            manager.notify(cid + "/" + id, 1, new NotificationCompat.Builder(context, "community_alerts")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Alerta comunitaria")
            .setContentText(name + " · #"+ home + " solicita ayuda.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setContentIntent(tap).build());
            // Acceptance by NotificationManager is not proof of visibility or human delivery.
            return true;
        } catch (SecurityException denied) {
            return false; // Permission may have been revoked between the check and notify.
        }
    }

    public synchronized void close() {
        session++;currentUid = null;communityId = null;
        if (client != null) {
            try { client.disconnectForcibly(1000, 1000); } catch (MqttException ignored) { }
            try { client.close(); } catch (MqttException ignored) { }
            client = null;
        }
    }
}
