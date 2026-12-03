package cl.aik1a.comunidadconectada.mqtt;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import androidx.test.platform.app.InstrumentationRegistry;
import cl.aik1a.comunidadconectada.data.AlertRepository;
import org.junit.Test;
import static org.junit.Assert.*;

/** verify.yml revokes the runtime permission between instrumentation processes. */
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
public class NotificationRecoveryTest {
    @Test public void runtimeRevocationRecoveryAndChannelBlock() {
        android.app.Instrumentation instrumentation=InstrumentationRegistry.getInstrumentation();
        Context context=instrumentation.getTargetContext();
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        MqttAlertClient client=new MqttAlertClient(context,new AlertRepository(),ignored -> { });
        String key="comunidad01/receiver/sender/revoked";
        try {
            assertEquals(PackageManager.PERMISSION_DENIED,context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS));
            assertFalse(manager.areNotificationsEnabled());
            assertFalse(client.notifyOnce(key,"comunidad01","revoked","Vecino demo","311A"));
            assertFalse(context.getSharedPreferences("handled-alerts",0).contains(key));
            instrumentation.getUiAutomation().grantRuntimePermission(context.getPackageName(),Manifest.permission.POST_NOTIFICATIONS);
            assertEquals(PackageManager.PERMISSION_GRANTED,context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS));
            assertTrue(client.notifyOnce(key,"comunidad01","revoked","Vecino demo","311A"));
            assertFalse(client.notifyOnce(key,"comunidad01","revoked","Vecino demo","311A"));
            // The successful event from the previous process must still be deduplicated.
            assertFalse(client.notifyOnce("comunidad01/receiver/sender/permission-retry","comunidad01","permission-retry","Vecino demo","311A"));
            manager.createNotificationChannel(new NotificationChannel("community_alerts","Alertas comunitarias",NotificationManager.IMPORTANCE_NONE));
            assertEquals(NotificationManager.IMPORTANCE_NONE,manager.getNotificationChannel("community_alerts").getImportance());
            assertFalse(client.notifyOnce("blocked-channel","comunidad01","blocked-channel","Vecino demo","311A"));
            assertFalse(context.getSharedPreferences("handled-alerts",0).contains("blocked-channel"));
        } finally {client.close();manager.cancelAll();}
    }
}
