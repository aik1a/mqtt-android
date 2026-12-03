package cl.aik1a.comunidadconectada.mqtt;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import cl.aik1a.comunidadconectada.auth.AuthRepository;
import cl.aik1a.comunidadconectada.data.AlertRepository;
import cl.aik1a.comunidadconectada.ui.MainActivity;
import java.io.FileInputStream;
import java.util.concurrent.*;
import org.junit.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

/** Run first on a clean API 33 installation: see verify.yml. No broker or real FCM. */
public class NotificationPermissionTest {
    @Rule public ActivityTestRule<MainActivity> activity = new ActivityTestRule<>(MainActivity.class, false, false);
    private final android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();
    private void shell(String command) throws Exception {
        try (ParcelFileDescriptor fd = instrumentation.getUiAutomation().executeShellCommand(command);
             FileInputStream stream = new FileInputStream(fd.getFileDescriptor())) {
            byte[] buffer = new byte[1024];while (stream.read(buffer) != -1) { }
        }
    }
    private AccessibilityNodeInfo permissionButton() throws Exception {
        for (int i=0;i<100;i++) {
            AccessibilityNodeInfo root=instrumentation.getUiAutomation().getRootInActiveWindow();
            if(root!=null) {
                java.util.List<AccessibilityNodeInfo> buttons=root.findAccessibilityNodeInfosByViewId(
                    "com.android.permissioncontroller:id/permission_deny_button");
                if(!buttons.isEmpty()) return buttons.get(0);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("No Android notification permission prompt in emulator flavor");
    }
    private boolean post(MqttAlertClient client,String id) {
        return client.notifyOnce("comunidad01/receiver/sender/"+id,"comunidad01",id,"Vecino demo","311A");
    }
    @Test public void requestDenyGrantRevokeRecoverAndDeduplicate() throws Exception {
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS));
        FirebaseAuth auth=FirebaseAuth.getInstance();auth.signOut();
        Tasks.await(new AuthRepository().register("Permisos demo","311A","permissions"+System.nanoTime()+"@example.test","DemoPass123"),20,TimeUnit.SECONDS);
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        context.getSharedPreferences("handled-alerts",Context.MODE_PRIVATE).edit().clear().commit();
        MqttAlertClient client=new MqttAlertClient(context,new AlertRepository(),ignored -> { });
        try {
            activity.launchActivity(null);
            assertTrue(permissionButton().performAction(AccessibilityNodeInfo.ACTION_CLICK));
            instrumentation.waitForIdleSync();
            assertEquals(PackageManager.PERMISSION_DENIED,context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS));
            assertFalse(post(client,"permission-retry"));
            assertFalse(context.getSharedPreferences("handled-alerts",0).contains("comunidad01/receiver/sender/permission-retry"));
            instrumentation.getUiAutomation().grantRuntimePermission(context.getPackageName(),Manifest.permission.POST_NOTIFICATIONS);
            assertEquals(PackageManager.PERMISSION_GRANTED,context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS));
            assertTrue(post(client,"permission-retry"));
            assertFalse(post(client,"permission-retry"));
            assertEquals(1,manager.getActiveNotifications().length);
            // Disable app notifications without killing the instrumentation process.
            shell("appops set "+context.getPackageName()+" POST_NOTIFICATION deny");
            assertFalse(manager.areNotificationsEnabled());assertFalse(post(client,"revoked"));
            shell("appops set "+context.getPackageName()+" POST_NOTIFICATION allow");
            assertTrue(manager.areNotificationsEnabled());assertTrue(post(client,"revoked"));
            assertFalse(post(client,"revoked"));
            MqttAlertClient second=new MqttAlertClient(context,new AlertRepository(),ignored -> { });
            ExecutorService threads=Executors.newFixedThreadPool(2);
            try {
                Future<Boolean> a=threads.submit(()->post(client,"concurrent"));
                Future<Boolean> b=threads.submit(()->post(second,"concurrent"));
                assertNotEquals(a.get(),b.get());
            } finally {threads.shutdownNow();second.close();}
            manager.createNotificationChannel(new NotificationChannel("community_alerts","Alertas comunitarias",NotificationManager.IMPORTANCE_NONE));
            assertEquals(NotificationManager.IMPORTANCE_NONE,manager.getNotificationChannel("community_alerts").getImportance());
            assertFalse(post(client,"blocked-channel"));
            assertFalse(context.getSharedPreferences("handled-alerts",0).contains("comunidad01/receiver/sender/blocked-channel"));
        } finally {
            shell("appops set "+context.getPackageName()+" POST_NOTIFICATION allow");
            client.close();manager.cancelAll();auth.signOut();activity.finishActivity();
        }
    }
}
