package cl.aik1a.comunidadconectada.data;
import cl.aik1a.comunidadconectada.CommunityApp;

import com.google.android.gms.tasks.Task;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.Query;
import com.google.firebase.database.ServerValue;
import java.util.HashMap;
import java.util.Map;
import cl.aik1a.comunidadconectada.model.Profile;

/** Persistent alert state; RTDB, not MQTT retain, owns the incident history. */
public final class AlertRepository {
    private final DatabaseReference root = CommunityApp.database().getReference();

    public DatabaseReference alerts(String communityId) {
        return root.child("communities").child(communityId).child("alerts");
    }

    public Query recent(String communityId) {
        return alerts(communityId).orderByChild("createdAt").limitToLast(50);
    }

    public DatabaseReference alert(String communityId, String id) {
        return alerts(communityId).child(id);
    }

    public Task<Void> create(Profile profile, String uid, String id) {
        Map<String, Object> record = new HashMap<>();
        record.put("id", id);
        record.put("communityId", profile.communityId);
        record.put("uid", uid);
        record.put("name", profile.name);
        record.put("home", profile.home);
        record.put("createdAt", ServerValue.TIMESTAMP);
        record.put("state", "active");
        record.put("deliveryState", "pending");
        return alert(profile.communityId, id).setValue(record);
    }

    public Task<Void> delivery(String communityId, String id, String state) {
        if (!"sent".equals(state) && !"error".equals(state))
            throw new IllegalArgumentException("Estado de transporte inválido.");
        return alert(communityId, id).child("deliveryState").setValue(state);
    }

    public Task<Void> attend(String communityId, String id, String state) {
        if (!"attended".equals(state) && !"closed".equals(state))
            throw new IllegalArgumentException("Estado de incidente inválido.");
        return alert(communityId, id).child("state").setValue(state);
    }

    public Task<Void> read(String communityId, String id, String uid) {
        Map<String, Object> receipt = new HashMap<>();
        receipt.put("readAt", ServerValue.TIMESTAMP);
        return root.child("communities").child(communityId)
            .child("alertReads").child(id).child(uid).setValue(receipt);
    }

    public DatabaseReference reads(String communityId, String id) {
        return root.child("communities").child(communityId).child("alertReads").child(id);
    }
}

