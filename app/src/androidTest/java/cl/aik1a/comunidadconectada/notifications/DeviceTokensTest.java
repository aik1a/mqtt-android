package cl.aik1a.comunidadconectada.notifications;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.platform.app.InstrumentationRegistry;
import cl.aik1a.comunidadconectada.CommunityApp;
import cl.aik1a.comunidadconectada.auth.AuthRepository;
import com.google.android.gms.tasks.*;
import com.google.firebase.auth.FirebaseAuth;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Real Auth/RTDB emulators; FCM gateway is explicitly synthetic. */
public class DeviceTokensTest {
    private final Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final FirebaseAuth auth=FirebaseAuth.getInstance();
    private SharedPreferences prefs;
    private String uid, email;
    private static class Messaging implements DeviceTokens.Messaging {
        final TaskCompletionSource<Void> deletion=new TaskCompletionSource<>();
        final TaskCompletionSource<String> token=new TaskCompletionSource<>();
        volatile int requests;
        public Task<Void> deleteToken() {return deletion.getTask();}
        public Task<String> getToken() {requests++;return token.getTask();}
    }
    @Before public void setup() throws Exception {
        CommunityApp.database().goOnline();auth.signOut();
        prefs=c.getSharedPreferences("device",0);prefs.edit().clear().commit();
        email="tokens"+System.nanoTime()+"@example.test";
        Tasks.await(new AuthRepository().register("Tokens demo","311A",email,"DemoPass123"),20,TimeUnit.SECONDS);
        uid=auth.getUid();
    }
    @After public void cleanup() {
        CommunityApp.database().goOnline();auth.signOut();
    }
    private void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
        for(int i=0;i<100;i++) {if(condition.getAsBoolean()) return;Thread.sleep(50);}
        fail("Token operation did not reach the expected state");
    }
    @Test public void offlineRetirementDoesNotWaitAndRotationFailureBlocksRegistration() throws Exception {
        prefs.edit().putString("id","old-installation").commit();
        CommunityApp.database().goOffline();
        Task<Void> removal=DeviceTokens.remove(c);
        auth.signOut();
        assertNull(auth.getUid());assertFalse(removal.isComplete());
        assertTrue(prefs.getBoolean("rotate-token",false));
        assertNotEquals("old-installation",prefs.getString("id",null));
        assertTrue(prefs.getStringSet("pending-removals",java.util.Collections.emptySet()).contains(uid+"/old-installation"));
        CommunityApp.database().goOnline();
        // Authenticate a different synthetic account. No old-UID cleanup is authorized here.
        Tasks.await(new AuthRepository().register("Otra cuenta","312A","other"+System.nanoTime()+"@example.test","DemoPass123"),20,TimeUnit.SECONDS);
        Messaging failure=new Messaging();failure.deletion.setException(new IllegalStateException("synthetic offline FCM"));
        try {Tasks.await(DeviceTokens.sync(c,failure),10,TimeUnit.SECONDS);fail("Expected invalidation failure");}
        catch(java.util.concurrent.ExecutionException expected) {assertTrue(prefs.getBoolean("rotate-token",false));}
        assertEquals(0,failure.requests);
        Messaging recovery=new Messaging();recovery.deletion.setResult(null);recovery.token.setResult("new-synthetic-token");
        Tasks.await(DeviceTokens.sync(c,recovery),10,TimeUnit.SECONDS);
        assertFalse(prefs.getBoolean("rotate-token",false));
        assertEquals("new-synthetic-token",Tasks.await(CommunityApp.database().getReference("deviceTokens").child(auth.getUid()).child(prefs.getString("id",null)).child("token").get(),10,TimeUnit.SECONDS).getValue(String.class));
    }
    @Test public void tokenCallbackFromPreviousSessionCannotRegisterUnderNextSession() throws Exception {
        Messaging delayed=new Messaging();
        Task<Void> old=DeviceTokens.sync(c,delayed);
        waitFor(()->delayed.requests==1);
        DeviceTokens.remove(c);auth.signOut();
        Tasks.await(new AuthRepository().register("Otra cuenta","312A","race"+System.nanoTime()+"@example.test","DemoPass123"),20,TimeUnit.SECONDS);
        String next=auth.getUid();
        delayed.token.setResult("stale-synthetic-token");
        Tasks.await(old,10,TimeUnit.SECONDS);
        assertFalse(Tasks.await(CommunityApp.database().getReference("deviceTokens").child(next).get(),10,TimeUnit.SECONDS).exists());
        assertTrue(prefs.getBoolean("rotate-token",false));
    }
    @Test public void ownerReauthenticationCleansOnlyRetiredInstallation() throws Exception {
        prefs.edit().putString("id","owner-old-installation").commit();
        Messaging initial=new Messaging();initial.token.setResult("initial-synthetic-token");
        Tasks.await(DeviceTokens.sync(c,initial),10,TimeUnit.SECONDS);
        CommunityApp.database().goOffline();
        DeviceTokens.remove(c);auth.signOut();
        String replacement=prefs.getString("id",null);
        CommunityApp.database().goOnline();
        Tasks.await(auth.signInWithEmailAndPassword(email,"DemoPass123"),20,TimeUnit.SECONDS);
        Messaging renewed=new Messaging();renewed.deletion.setResult(null);renewed.token.setResult("renewed-synthetic-token");
        Tasks.await(DeviceTokens.sync(c,renewed),10,TimeUnit.SECONDS);
        waitFor(()->!prefs.getStringSet("pending-removals",java.util.Collections.emptySet()).contains(uid+"/owner-old-installation"));
        assertFalse(Tasks.await(CommunityApp.database().getReference("deviceTokens").child(uid).child("owner-old-installation").get(),10,TimeUnit.SECONDS).exists());
        assertEquals("renewed-synthetic-token",Tasks.await(CommunityApp.database().getReference("deviceTokens").child(uid).child(replacement).child("token").get(),10,TimeUnit.SECONDS).getValue(String.class));
    }

    @Test public void backgroundRefreshAfterProcessRestartHonorsRetirementBarrier() throws Exception {
        // Simulate the in-memory owner being absent after Android recreated the process.
        java.lang.reflect.Field owner=DeviceTokens.class.getDeclaredField("activeUid");
        owner.setAccessible(true);owner.set(null,null);
        prefs.edit().putString("id","cold-installation").commit();
        Tasks.await(DeviceTokens.refresh(c,uid,"background-synthetic-token"),10,TimeUnit.SECONDS);
        assertEquals("background-synthetic-token",Tasks.await(CommunityApp.database().getReference("deviceTokens").child(uid).child("cold-installation").child("token").get(),10,TimeUnit.SECONDS).getValue(String.class));
        DeviceTokens.remove(c);
        Tasks.await(DeviceTokens.refresh(c,uid,"retired-synthetic-token"),10,TimeUnit.SECONDS);
        assertFalse(Tasks.await(CommunityApp.database().getReference("deviceTokens").child(uid).child(prefs.getString("id",null)).get(),10,TimeUnit.SECONDS).exists());
    }

}
