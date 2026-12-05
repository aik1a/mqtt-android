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
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.fail;
import cl.aik1a.comunidadconectada.R;
import cl.aik1a.comunidadconectada.CommunityApp;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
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
    @Test public void registerChatProductProfileLogoutAndLogin() throws Exception {
        String email="ui"+System.nanoTime()+"@example.test", password="DemoPass123";
        onView(withId(R.id.register)).perform(click());
        onView(withId(R.id.name)).perform(typeText("Vecino UI"));
        onView(withId(R.id.home)).perform(typeText("311A"));
        onView(withId(R.id.email)).perform(typeText(email));
        onView(withId(R.id.password)).perform(typeText(password),closeSoftKeyboard());
        onView(withId(R.id.submit)).perform(scrollTo(),click());
        waitText(R.id.identity,"Vecino UI");
        // P01/P02: verify canonical UID, alphanumeric dwelling and default role
        // against RTDB, rather than relying only on the rendered home screen.
        String registeredUid=FirebaseAuth.getInstance().getUid();
        org.junit.Assert.assertNotNull("Firebase Authentication UID",registeredUid);
        DataSnapshot registeredProfile=Tasks.await(
            CommunityApp.database().getReference("users").child(registeredUid).get(),
            10,TimeUnit.SECONDS);
        assertEquals("311A",registeredProfile.child("home").getValue(String.class));
        assertEquals("neighbor",registeredProfile.child("role").getValue(String.class));
        assertEquals("Vecino UI",registeredProfile.child("name").getValue(String.class));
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
        CommunityApp.database().goOffline();
        try {
            onView(withId(R.id.logout)).perform(scrollTo(),click());waitText(R.id.login,"Iniciar sesión");
            org.junit.Assert.assertNull(FirebaseAuth.getInstance().getUid());
        } finally { CommunityApp.database().goOnline(); }
    }
}

