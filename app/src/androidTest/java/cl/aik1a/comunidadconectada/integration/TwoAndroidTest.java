package cl.aik1a.comunidadconectada.integration;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.widget.*;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.*;
import cl.aik1a.comunidadconectada.R;
import cl.aik1a.comunidadconectada.BuildConfig;
import cl.aik1a.comunidadconectada.CommunityApp;
import cl.aik1a.comunidadconectada.ui.MainActivity;
import cl.aik1a.comunidadconectada.data.*;
import cl.aik1a.comunidadconectada.mqtt.MqttAlertClient;
import org.json.JSONObject;
import org.junit.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;

public class TwoAndroidTest {
    @Rule public ActivityTestRule<MainActivity> activity = new ActivityTestRule<>(MainActivity.class,false,false);
    private final Instrumentation ins=InstrumentationRegistry.getInstrumentation();
    private final Context ctx=ins.getTargetContext();
    private final Bundle args=InstrumentationRegistry.getArguments();
    private boolean sender;
    private JSONObject credentials;
    private NotificationManager notices;
    private String id;
    interface Check { boolean ready() throws Exception; }
    private void until(String label,Check check) throws Exception {
        long end=System.currentTimeMillis()+60000;
        while(System.currentTimeMillis()<end) { if(check.ready()) return; Thread.sleep(200); }
        String[] state={"unavailable"};
        ins.runOnMainSync(()->{TextView v=activity.getActivity().findViewById(R.id.status);state[0]=v==null?"no status":v.getText().toString();});
        shot("failure"); report("failure_status",state[0]);
        if(id!=null) report("failure_canonical_state",String.valueOf(await(alert(id).child("state").get()).getValue()));
        throw new AssertionError("Timeout: "+label+"; UI status="+state[0]);
    }
    private <T> T await(Task<T> task) throws Exception { return Tasks.await(task,30,TimeUnit.SECONDS); }
    private void barrier(String name) throws Exception {
        URL url=new URL("http://10.0.2.2:8765/barrier?name="+name+"&role="+(sender?"A":"B"));
        HttpURLConnection c=(HttpURLConnection)url.openConnection();
        c.setConnectTimeout(10000);c.setReadTimeout(90000);
        assertEquals("barrier "+name,200,c.getResponseCode());c.disconnect();
    }
    private void shot(String name) throws Exception {
        File dir=new File(ctx.getFilesDir(),"ab-evidence"); assertTrue(dir.exists()||dir.mkdirs());
        try(FileOutputStream out=new FileOutputStream(new File(dir,name+".png"))) {
            Bitmap image=ins.getUiAutomation().takeScreenshot(); assertNotNull(image);
            image.compress(Bitmap.CompressFormat.PNG,100,out); image.recycle();
        }
    }
    private void report(String key,String value) throws Exception {
        File dir=new File(ctx.getFilesDir(),"ab-evidence"); dir.mkdirs();
        try(FileWriter out=new FileWriter(new File(dir,"observations.txt"),true)) {out.write(key+"="+value+"\n");}
    }
    private boolean text(int viewId,String needle) {
        boolean[] found={false};
        ins.runOnMainSync(()->{ android.view.View v=activity.getActivity().findViewById(viewId);
            if(v instanceof TextView) found[0]=((TextView)v).getText().toString().contains(needle);
            if(v instanceof ListView) {
                ListAdapter a=((ListView)v).getAdapter();
                if(a!=null) for(int i=0;i<a.getCount();i++) if(String.valueOf(a.getItem(i)).contains(needle)) found[0]=true;
            }
        });return found[0];
    }
    private void tap(int viewId) { onView(withId(viewId)).perform(click()); }
    private void fill(int viewId,String value) { onView(withId(viewId)).perform(replaceText(value),closeSoftKeyboard()); }
    private MqttAlertClient mqtt() throws Exception {
        java.lang.reflect.Field f=MainActivity.class.getDeclaredField("mqtt");f.setAccessible(true);
        return (MqttAlertClient)f.get(activity.getActivity());
    }
    private void connect() throws Exception {
        fill(R.id.mqtt_password,credentials.getString("mqttPassword")); tap(R.id.mqtt_connect);
        until("TLS subscription",()->text(R.id.status,"Escuchando alertas"));
    }
    private DatabaseReference alert(String key) {
        return CommunityApp.database().getReference("communities/comunidad01/alerts/"+key);
    }
    private String latest() throws Exception {
        DataSnapshot s=await(CommunityApp.database().getReference("communities/comunidad01/alerts").orderByChild("createdAt").limitToLast(1).get());
        String key=null; for(DataSnapshot child:s.getChildren()) key=child.getKey(); return key;
    }
    private void activate() throws Exception {
        String previous=latest();tap(R.id.activate_alert);
        onView(withText("Activar")).perform(click());
        until("new persisted incident",()-> {String now=latest();if(now!=null&&!now.equals(previous)) {id=now;return true;} return false;});
        until("broker accepted event",()->"sent".equals(await(alert(id).child("deliveryState").get()).getValue(String.class)));
    }
    private StatusBarNotification notice(String key) {
        for(StatusBarNotification n:notices.getActiveNotifications())
            if(("comunidad01/"+key).equals(n.getTag())) return n;
        return null;
    }
    private void denied(Task<?> task) throws Exception {
        try { await(task); fail("Expected permission rejection"); }
        catch(java.util.concurrent.ExecutionException expected) {
            assertTrue("permission error",String.valueOf(expected.getCause()).toLowerCase().contains("permission"));
        }
    }
    @Test public void coordinatedRealTransport() throws Exception {
        Assume.assumeTrue("Only the dedicated two-Android job supplies role",args.containsKey("role"));
        assertTrue("Dedicated test requires local Firebase flavor",BuildConfig.USE_EMULATORS);
        sender="A".equals(args.getString("role"));
        try(InputStream in=new FileInputStream(new File(ctx.getFilesDir(),"ab-private.json"))) {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream(); byte[] buf=new byte[1024]; int n;
            while((n=in.read(buf))!=-1) bytes.write(buf,0,n);
            credentials=new JSONObject(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
        }
        notices=ctx.getSystemService(NotificationManager.class);
        notices.cancelAll();
        ins.getUiAutomation().grantRuntimePermission(ctx.getPackageName(),"android.permission.POST_NOTIFICATIONS");
        await(FirebaseAuth.getInstance().signInWithEmailAndPassword(credentials.getString("email"),credentials.getString("password")));
        activity.launchActivity(null);until("home profile",()->text(R.id.identity,"311A"));
        try {
            if("publish".equals(args.getString("phase"))) {
                tap(R.id.alerts);connect();activate();shot("published-"+id);report("publish_id",id);return;
            }
            tap(R.id.chat);barrier("chat-listening");
            if(sender) {fill(R.id.body,"AB-live-chat");tap(R.id.send);}
            until("live chat visible",()->text(R.id.list,"AB-live-chat"));
            shot("P03-chat");barrier("chat-observed");
            tap(R.id.back);tap(R.id.products);barrier("products-listening");
            if(sender) {fill(R.id.title,"AB-product");fill(R.id.price,"1500");tap(R.id.send);}
            until("product available",()->text(R.id.list,"DISPONIBLE"));
            shot("P06-available");barrier("product-available");
            if(sender) {
                ins.runOnMainSync(()->{ListView list=activity.getActivity().findViewById(R.id.list);list.performItemClick(list.getChildAt(0),0,list.getAdapter().getItemId(0));});
                onView(withText("Marcar vendido")).perform(click());
            }
            until("product sold live",()->text(R.id.list,"VENDIDO"));
            shot("P06-sold");barrier("product-sold");
            tap(R.id.back);tap(R.id.alerts);connect();barrier("mqtt-subscribed");
            if(sender) activate();
            until("first incident exists",()->(id=latest())!=null);
            until("real MQTT notification",()->notice(id)!=null);
            assertTrue(notice(id).getNotification().extras.getCharSequence("android.text").toString().contains("311A"));
            shot("P07-alert");report("P07_id",id);report("P07_notice",notice(id).getNotification().extras.getCharSequence("android.text").toString());barrier("first-received");
            long seen=ctx.getSharedPreferences("handled-alerts",0).getLong("comunidad01/"+FirebaseAuth.getInstance().getUid()+"/demo-neighbor/"+id,0);
            assertTrue("seen after notice",seen>0);
            if(sender) mqtt().publish("comunidad01","demo-neighbor",id,"Vecino Demo","311A",System.currentTimeMillis());
            barrier("duplicate-published");Thread.sleep(2000);
            assertEquals(seen,ctx.getSharedPreferences("handled-alerts",0).getLong("comunidad01/"+FirebaseAuth.getInstance().getUid()+"/demo-neighbor/"+id,0));
            assertEquals(1,notices.getActiveNotifications().length);report("P08","same persisted timestamp and one active notice");shot("P08-deduplicated");
            barrier("restart-broker");
            until("automatic resubscription",()->text(R.id.status,"Escuchando alertas"));
            notices.cancelAll();String before=id;barrier("reconnected");
            if(sender) activate();
            until("new incident after reconnect",()->{String n=latest();if(n!=null&&!n.equals(before)){id=n;return true;}return false;});
            until("post-reconnect MQTT reception",()->notice(id)!=null);
            shot("P09-reconnected");report("P09_id",id);barrier("reception-after-reconnect");
            if(sender) {
                denied(new AlertRepository().attend("comunidad01",id,"closed"));
                denied(CommunityApp.database().getReference("communities/otra/alerts/nope").get());
                report("P11_P13","neighbor state update and foreign community denied");
            } else {
                notice(id).getNotification().contentIntent.send();
                until("correct detail from notification",()->text(R.id.alert_detail_text,id));
                assertTrue(text(R.id.alert_detail_text,"demo-neighbor"));shot("P07-open-correct-id");
                tap(R.id.alert_read);
                until("one unique read",()->text(R.id.alert_detail_text,"Confirmaciones únicas: 1"));
                denied(new AlertRepository().read("comunidad01",id,"demo-admin"));
                assertEquals(1,await(new AlertRepository().reads("comunidad01",id).get()).getChildrenCount());
                shot("P12-one-read");report("P12","second read rejected; one UID");
                tap(R.id.alert_attend);until("attended incident",()->text(R.id.alert_detail_text,"Incidente: attended"));
                shot("P11-attended");ins.waitForIdleSync();Thread.sleep(300);tap(R.id.alert_close);
                until("closed incident",()->text(R.id.alert_detail_text,"Incidente: closed"));
                assertTrue(text(R.id.alert_detail_text,"MQTT: sent"));shot("P11-closed");
            }
            barrier("states-verified");
            if(!sender) tap(R.id.back);
            mqtt().close();notices.cancelAll();barrier("late-disconnected");
            if(sender) {connect();activate();}
            barrier("old-event-published");
            if(!sender) connect();
            Thread.sleep(3000);
            if(!sender) {assertEquals("no retained notice",0,notices.getActiveNotifications().length);shot("P10-history-no-notice");report("P10","late subscription produced no old notice");}
            barrier("late-verified");
            if(!sender) ins.runOnMainSync(()->activity.getActivity().moveTaskToBack(true));
            barrier("receiver-background");
            if(sender) activate();
            barrier("background-published");Thread.sleep(5000);
            if(!sender) {id=latest();report("P14_background_received",String.valueOf(notice(id)!=null));shot("P14-background");}
            barrier("finished");
            // Validate P04 only after finishing the coordinated UI flow so that
            // RTDB denial checks cannot perturb the initial Espresso navigation.
            // P04: attempt forbidden operations directly through the Android Firebase SDK.
            // This checks RTDB rules, not merely hidden admin UI controls.
            if(sender) {
                String ownUid=FirebaseAuth.getInstance().getUid();
                assertNotNull("Authenticated neighbor UID",ownUid);
                DatabaseReference dbRoot=CommunityApp.database().getReference();
                denied(dbRoot.child("users").child(ownUid).child("role").setValue("admin"));
                assertEquals("neighbor",await(dbRoot.child("users").child(ownUid)
                    .child("role").get()).getValue(String.class));
                java.util.Map<String,Object> forged=new java.util.HashMap<>();
                forged.put("authorUid",ownUid);
                forged.put("authorName","Vecino Demo");
                forged.put("title","Anuncio no autorizado");
                forged.put("body","Un vecino no debe poder publicar avisos oficiales.");
                forged.put("createdAt",ServerValue.TIMESTAMP);
                denied(dbRoot.child("communities").child("comunidad01")
                    .child("announcements").push().setValue(forged));
                report("P04","PASS: neighbor cannot promote own role or publish announcement via Android RTDB SDK");
            }
            report("completed","P03 P04 P06 P07 P08 P09 P10 P11 P12 plus Android RTDB denial; P14 observation only");
        } finally { activity.finishActivity(); }
    }
}
