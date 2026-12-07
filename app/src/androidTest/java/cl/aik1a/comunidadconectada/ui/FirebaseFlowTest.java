package cl.aik1a.comunidadconectada.ui;
import org.junit.Rule;
import org.junit.Test;
import org.junit.Before;
import org.junit.After;
import android.app.Instrumentation;
import android.widget.TextView;
import android.view.View;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.net.InetSocketAddress;
import java.net.Socket;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.ValueEventListener;
import com.google.firebase.database.ServerValue;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.ExecutionException;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.onData;
import static org.hamcrest.Matchers.anything;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.fail;
import cl.aik1a.comunidadconectada.R;
import cl.aik1a.comunidadconectada.CommunityApp;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
public class FirebaseFlowTest {
    @Rule public ActivityTestRule<MainActivity> activity=new ActivityTestRule<>(MainActivity.class);
    private DatabaseReference connectionRef;
    private final AtomicBoolean sawConnected=new AtomicBoolean(false);
    private final AtomicBoolean sawDisconnected=new AtomicBoolean(false);
    private final AtomicBoolean connectionCancelled=new AtomicBoolean(false);
    private final ValueEventListener connectionObserver=new ValueEventListener() {
        @Override public void onDataChange(DataSnapshot snapshot) {
            if(Boolean.TRUE.equals(snapshot.getValue(Boolean.class))) sawConnected.set(true);
            else sawDisconnected.set(true);
        }
        @Override public void onCancelled(DatabaseError error) { connectionCancelled.set(true); }
    };
    @Before public void observeConnection() {
        FirebaseDatabase database=CommunityApp.database();
        database.getReference();
        assertSame(database, CommunityApp.database());
        assertEquals("http://10.0.2.2:9000", CommunityApp.database().getReference().toString());
        connectionRef=CommunityApp.database().getReference(".info/connected");
        connectionRef.addValueEventListener(connectionObserver);
    }
    @After public void stopObservingConnection() {
        if(connectionRef!=null) connectionRef.removeEventListener(connectionObserver);
    }
    private String rtdbTcpState() {
        try(Socket socket=new Socket()) {
            socket.connect(new InetSocketAddress("10.0.2.2",9000),2000);
            return "reachable";
        } catch(Exception error) { return "unreachable_"+error.getClass().getSimpleName(); }
    }
    private void waitText(int id,String expected) throws Exception {
        Instrumentation instrumentation=InstrumentationRegistry.getInstrumentation();
        for(int i=0;i<150;i++) {
            boolean[] found={false};
            instrumentation.runOnMainSync(()->{
                TextView view=activity.getActivity().findViewById(id);
                found[0]=view!=null && view.getText().toString().contains(expected);
            });
            if(found[0]) return;
            Thread.sleep(200);
        }
        String[] ui={"unknown", "unavailable"};
        instrumentation.runOnMainSync(()->{
            MainActivity current=activity.getActivity();
            View submit=current.findViewById(R.id.submit);
            View login=current.findViewById(R.id.login);
            View chat=current.findViewById(R.id.chat);
            ui[0]=chat!=null?"home":submit!=null?"register_or_profile":login!=null?"login":"other";
            TextView status=current.findViewById(R.id.status);
            String message=status==null?"":status.getText().toString();
            // Only fixed, non-sensitive messages are included in the report.
            String[] safe={"", "Guardando cuenta y perfil…", "Cargando perfil…",
                "Tu cuenta existe. Completa el perfil para acceder a la comunidad.",
                "No se pudo completar la operación. Revisa tu conexión y permisos e inténtalo de nuevo.",
                "Sin conexión. Los envíos quedan pendientes; reconecta o reintenta sin duplicarlos.",
                "Perfil incompleto. Solicita revisión al administrador.",
                "Escribe un nombre de 1 a 80 caracteres.", "Firebase local · FCM real deshabilitado"};
            ui[1]="other";
            for(String candidate:safe) if(candidate.equals(message)) {ui[1]=message;break;}
        });
        String uid=FirebaseAuth.getInstance().getUid();
        String profileState=uid==null?"not_checked_no_auth":"unknown";
        if(uid!=null) {
            try {
                profileState=Tasks.await(CommunityApp.database().getReference("users").child(uid).get(),5,TimeUnit.SECONDS).exists()
                    ?"present":"absent";
            } catch(Exception error) {profileState="read_failed_"+error.getClass().getSimpleName();}
        }
        fail("Expected UI text: "+expected+"; screen="+ui[0]+"; status="+ui[1]
            +"; auth="+(uid==null?"absent":"present")+"; profile_local_or_server="+profileState
            +"; rtdb_connected_seen="+sawConnected.get()+"; rtdb_disconnected_seen="+sawDisconnected.get()
            +"; rtdb_connection_cancelled="+connectionCancelled.get()+"; rtdb_tcp="+rtdbTcpState());
    }
    /**
     * PERF-01: five real profile reads in the Firebase Emulator Suite.
     * Snapshot only: one emulator/client, no claim of a concurrent load test.
     * Values are numeric only; no UID, token, profile name or credentials in logs.
     */
    private void profileReadSample(DatabaseReference profileRef) throws Exception {
        final int samples=5;
        int uid=android.os.Process.myUid();
        long rx0=android.net.TrafficStats.getUidRxBytes(uid);
        long tx0=android.net.TrafficStats.getUidTxBytes(uid);
        long cpu0=android.os.Process.getElapsedCpuTime();
        long start=android.os.SystemClock.elapsedRealtimeNanos();
        for(int i=0;i<samples;i++) {
            DataSnapshot snap=Tasks.await(profileRef.get(),10,TimeUnit.SECONDS);
            assertTrue("PERF-01 profile available",snap.exists());
        }
        long elapsedNs=android.os.SystemClock.elapsedRealtimeNanos()-start;
        long cpuDelta=android.os.Process.getElapsedCpuTime()-cpu0;
        long rx1=android.net.TrafficStats.getUidRxBytes(uid);
        long tx1=android.net.TrafficStats.getUidTxBytes(uid);
        long rx=rx0>=0 && rx1>=0 ? rx1-rx0 : -1L;
        long tx=tx0>=0 && tx1>=0 ? tx1-tx0 : -1L;
        int pssKb=android.os.Debug.getPss();
        android.util.Log.i("MQ_PERF01","env=FirebaseEmulator;clients=1;operations="+samples+
            ";total_ms="+(elapsedNs/1000000L)+
            ";mean_ms="+String.format(java.util.Locale.ROOT,"%.2f",elapsedNs/1000000.0/samples)+
            ";cpu_delta_ms="+cpuDelta+";pss_kb="+pssKb+
            ";rx_bytes="+rx+";tx_bytes="+tx+
            ";scope=local_profile_reads_not_load_test");
    }
    private void permissionDenied(com.google.android.gms.tasks.Task<?> task) throws Exception {
        try {
            Tasks.await(task,10,TimeUnit.SECONDS);
            fail("Expected Firebase permission_denied");
        } catch(ExecutionException e) {
            assertTrue("Expected permission_denied, got: "+e.getCause(),
                String.valueOf(e.getCause()).toLowerCase().contains("permission"));
        }
    }
    @Test public void registerChatProductProfileLogoutAndLogin() throws Exception {
        String email="ui"+System.nanoTime()+"@example.test", password="DemoPass123";
        onView(withId(R.id.register)).perform(click());
        onView(withId(R.id.name)).perform(typeText("Vecino UI"));
        onView(withId(R.id.home)).perform(typeText("311A"));
        onView(withId(R.id.email)).perform(typeText(email));
        onView(withId(R.id.password)).perform(typeText(password),closeSoftKeyboard());
        onView(withId(R.id.submit)).perform(scrollTo(),click());
        waitText(R.id.identity,"Vecino UI");
        onView(withId(R.id.chat)).perform(click());
        onView(withId(R.id.body)).perform(typeText("Hola desde Android"),closeSoftKeyboard());
        onView(withId(R.id.send)).perform(click());waitText(R.id.status,"Enviado y confirmado");
        onView(withId(R.id.back)).perform(click());onView(withId(R.id.products)).perform(click());
        onView(withId(R.id.title)).perform(typeText("Pan"));
        onView(withId(R.id.price)).perform(typeText("1500"),closeSoftKeyboard());
        onView(withId(R.id.send)).perform(click());waitText(R.id.status,"Enviado y confirmado");
        onView(withId(R.id.back)).perform(click());onView(withId(R.id.profile)).perform(click());
        onView(withId(R.id.name)).perform(replaceText("Vecino Editado"),closeSoftKeyboard());
        onView(withId(R.id.submit)).perform(click());waitText(R.id.status,"Nombre actualizado");
        onView(withId(R.id.back)).perform(click());onView(withId(R.id.logout)).perform(scrollTo(),click());
        waitText(R.id.login,"Iniciar sesión");
        onView(withId(R.id.email)).perform(typeText(email));onView(withId(R.id.password)).perform(typeText(password),closeSoftKeyboard());
        onView(withId(R.id.login)).perform(click());waitText(R.id.identity,"Vecino Editado");

        // P01/P04: assertions against the real Firebase Emulator Suite, not UI-only role checks.
        final String uid=FirebaseAuth.getInstance().getUid();
        assertNotNull("Authenticated UID after login",uid);
        final DatabaseReference root=CommunityApp.database().getReference();
        DataSnapshot profile=Tasks.await(root.child("users").child(uid).get(),10,TimeUnit.SECONDS);
        assertEquals("311A",profile.child("home").getValue(String.class));
        assertEquals("neighbor",profile.child("role").getValue(String.class));
        assertEquals("Vecino Editado",profile.child("name").getValue(String.class));
        profileReadSample(root.child("users").child(uid));
        permissionDenied(root.child("users").child(uid).child("role").setValue("admin"));
        assertEquals("neighbor",Tasks.await(root.child("users").child(uid).child("role").get(),
            10,TimeUnit.SECONDS).getValue(String.class));
        Map<String,Object> forged=new HashMap<>();
        forged.put("authorUid",uid);
        forged.put("authorName","Vecino Editado");
        forged.put("title","Aviso falso");
        forged.put("body","Un vecino no puede publicar anuncios oficiales.");
        forged.put("createdAt",ServerValue.TIMESTAMP);
        permissionDenied(root.child("communities/comunidad01/announcements")
            .push().setValue(forged));

        // P-ALM-OFF scenario A: Firebase online, MQTT deliberately NOT connected.
        // The app must persist a single incident but MUST NOT report broker delivery.
        DatabaseReference alerts=root.child("communities/comunidad01/alerts");
        DataSnapshot before=Tasks.await(alerts.orderByChild("createdAt").limitToLast(50).get(),
            10,TimeUnit.SECONDS);
        final long initialCount=before.getChildrenCount();
        onView(withId(R.id.alerts)).perform(click());
        onView(withId(R.id.activate_alert)).perform(click());
        onView(withText("Activar")).perform(click());
        String incidentId=null;
        long deadline=System.currentTimeMillis()+30000;
        while(System.currentTimeMillis()<deadline) {
            DataSnapshot snapshot=Tasks.await(alerts.orderByChild("createdAt").limitToLast(50).get(),
                10,TimeUnit.SECONDS);
            for(DataSnapshot candidate:snapshot.getChildren()) {
                if(uid.equals(candidate.child("uid").getValue(String.class))
                    && "error".equals(candidate.child("deliveryState").getValue(String.class))) {
                    incidentId=candidate.getKey();
                }
            }
            if(incidentId!=null) break;
            Thread.sleep(200);
        }
        assertNotNull("P-ALM-OFF: persisted incident must record MQTT failure",incidentId);
        DataSnapshot failed=Tasks.await(alerts.child(incidentId).get(),10,TimeUnit.SECONDS);
        assertEquals("active",failed.child("state").getValue(String.class));
        assertEquals("error",failed.child("deliveryState").getValue(String.class));
        assertEquals(uid,failed.child("uid").getValue(String.class));
        assertEquals("311A",failed.child("home").getValue(String.class));
        assertEquals(initialCount+1,Tasks.await(alerts.orderByChild("createdAt").limitToLast(50).get(),
            10,TimeUnit.SECONDS).getChildrenCount());
        // Returning to the detail and attempting resend without broker MUST NOT mint another ID.
        final String idToCheck=incidentId;
        long uiDeadline=System.currentTimeMillis()+10000;
        while(System.currentTimeMillis()<uiDeadline) {
            final boolean[] ready={false};
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                android.widget.ListView list=activity.getActivity().findViewById(R.id.alert_list);
                ready[0]=list!=null && list.getAdapter()!=null
                    && list.getAdapter().getCount()>initialCount;
            });
            if(ready[0]) break;
            Thread.sleep(100);
        }
        onData(anything()).inAdapterView(withId(R.id.alert_list)).atPosition((int)initialCount)
            .perform(click());
        waitText(R.id.alert_detail_text,"ID: "+idToCheck);
        onView(withId(R.id.alert_resend)).perform(click());
        waitText(R.id.status,"Conecta primero al broker MQTT");
        assertEquals("error",Tasks.await(alerts.child(idToCheck).child("deliveryState").get(),
            10,TimeUnit.SECONDS).getValue(String.class));
        assertEquals(initialCount+1,Tasks.await(alerts.orderByChild("createdAt").limitToLast(50).get(),
            10,TimeUnit.SECONDS).getChildrenCount());
        onView(withId(R.id.back)).perform(click()); // alert detail -> alerts
        onView(withId(R.id.back)).perform(click()); // alerts -> home

        CommunityApp.database().goOffline();
        try {
            onView(withId(R.id.logout)).perform(scrollTo(),click());waitText(R.id.login,"Iniciar sesión");
            org.junit.Assert.assertNull(FirebaseAuth.getInstance().getUid());
        } finally { CommunityApp.database().goOnline(); }
    }
}

