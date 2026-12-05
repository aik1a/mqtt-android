#!/usr/bin/env python3
"""Two independent Android API 33 clients, local Firebase and native TLS Mosquitto.
No production configuration or FCM credentials are used. Only allowlisted evidence
is exported; credentials and CA private keys remain in .local-mqtt/ and runner temp.
"""
import concurrent.futures, hashlib, http.server, json, os, pathlib, secrets, shutil
import socket, subprocess, threading, time, urllib.parse

ROOT=pathlib.Path(__file__).resolve().parents[1]
OUT=ROOT/"ab-results"
PRIVATE=ROOT/".local-mqtt"/"two-android"
SDK=pathlib.Path(os.environ["ANDROID_HOME"])
PKG="cl.aik1a.comunidadconectada"
SERIALS={"A":"emulator-5580","B":"emulator-5582"}
PROCS=[]
BROKER=None
def run(args, **kw):
    kw.setdefault("timeout",60)
    result=subprocess.run([str(a) for a in args], capture_output=True, **kw)
    if result.returncode:
        safe=result.stderr.decode(errors="replace")[:700] if pathlib.Path(str(args[0])).name in ("adb","avdmanager") else ""
        raise RuntimeError(pathlib.Path(str(args[0])).name+" exited "+str(result.returncode)+" "+safe)
    return result
def adb(role,*args,**kw):
    return run([SDK/"platform-tools/adb","-s",SERIALS[role],*args],**kw)
def broker():
    global BROKER
    if BROKER is not None:
        BROKER.terminate();BROKER.wait(timeout=15)
    log=open(PRIVATE/"broker.log","ab")
    native=PRIVATE/"mosquitto-native"
    if not native.exists():
        shutil.copy2(shutil.which("mosquitto"),native)
    BROKER=subprocess.Popen([str(native),"-c",str(PRIVATE/"mosquitto.conf")],stdout=log,stderr=log)
    time.sleep(2)
    if BROKER.poll() is not None:
        print((PRIVATE/"broker.log").read_text(errors="replace")[-4000:],flush=True)
        raise RuntimeError("Native TLS broker failed to start")
def prepare_broker():
    PRIVATE.mkdir(parents=True,exist_ok=True)
    run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-sha256","-days","2",
         "-keyout",PRIVATE/"ca.key","-out",PRIVATE/"ca.crt","-subj","/CN=CC-CI-CA"])
    run(["openssl","req","-new","-newkey","rsa:2048","-nodes","-keyout",PRIVATE/"server.key",
         "-out",PRIVATE/"server.csr","-subj","/CN=10.0.2.2"])
    (PRIVATE/"tls.ext").write_text("subjectAltName=IP:10.0.2.2,IP:127.0.0.1,DNS:localhost\nextendedKeyUsage=serverAuth\n")
    run(["openssl","x509","-req","-in",PRIVATE/"server.csr","-CA",PRIVATE/"ca.crt",
         "-CAkey",PRIVATE/"ca.key","-CAcreateserial","-out",PRIVATE/"server.crt",
         "-days","2","-sha256","-extfile",PRIVATE/"tls.ext"])
    users={}
    for i,uid in enumerate(["demo-neighbor","demo-admin"]):
        users[uid]=secrets.token_urlsafe(24)
        run(["mosquitto_passwd","-b",*(["-c"] if i==0 else []),PRIVATE/"passwords",uid,users[uid]])
    (PRIVATE/"acl").write_text(
        "user demo-neighbor\ntopic write comunidades/comunidad01/alertas/demo-neighbor\ntopic read comunidades/comunidad01/alertas/+\n"
        "user demo-admin\ntopic write comunidades/comunidad01/alertas/demo-admin\ntopic read comunidades/comunidad01/alertas/+\n")
    (PRIVATE/"mosquitto.conf").write_text(
        "listener 8883 127.0.0.1\nallow_anonymous false\npersistence false\n"+
        "".join(k+" "+str(PRIVATE/v)+"\n" for k,v in [
            ("password_file","passwords"),("acl_file","acl"),("certfile","server.crt"),("keyfile","server.key")]))
    broker()
    return users

COND=threading.Condition()
ARRIVALS={}
class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def do_GET(self):
        q=urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
        name=q.get("name",[""])[0];role=q.get("role",[""])[0]
        if not self.path.startswith("/barrier?") or role not in SERIALS:
            self.send_error(400);return
        with COND:
            roles=ARRIVALS.setdefault(name,set());roles.add(role)
            if len(roles)==2:
                if name=="restart-broker": broker()
                print("BARRIER",name,"A+B",flush=True)
                COND.notify_all()
            ok=COND.wait_for(lambda: len(roles)==2,timeout=75)
        self.send_response(200 if ok else 504);self.end_headers()
        self.wfile.write(b"ready" if ok else b"peer timeout")

def boot(role):
    name="CC_CI_"+role
    avd_home=pathlib.Path(os.environ["ANDROID_AVD_HOME"])
    avd_path=avd_home/(name+".avd")
    run([SDK/"cmdline-tools/latest/bin/avdmanager","create","avd","--force","--name",name,
         "--package","system-images;android-33;google_apis;x86_64","--device","pixel_4","--path",avd_path],input=b"no\n")
    (avd_home/(name+".ini")).write_text("avd.ini.encoding=UTF-8\npath="+str(avd_path)+"\ntarget=android-33\n")
    log=open(PRIVATE/("emulator-"+role+".log"),"wb")
    proc=subprocess.Popen([str(SDK/"emulator/emulator"),"-avd",name,"-port",SERIALS[role].split("-")[1],
        "-no-window","-no-audio","-no-snapshot","-no-boot-anim","-gpu","swiftshader_indirect",
        "-memory","2048","-cores","2","-accel","on"],stdout=log,stderr=log)
    PROCS.append(proc)
    deadline=time.monotonic()+600
    while time.monotonic()<deadline:
        if proc.poll() is not None: raise RuntimeError("Emulator exited: "+role)
        try:
            if adb(role,"shell","getprop","sys.boot_completed",timeout=10).stdout.strip()==b"1": break
        except (subprocess.SubprocessError,OSError,RuntimeError): pass
        time.sleep(3)
    else: raise TimeoutError("Android boot timed out: "+role)
    # Emulator debug-only user CA store. Standard certificate and hostname
    # validation remain enabled; the production flavor never trusts user CAs.
    adb(role,"root");time.sleep(3);adb(role,"wait-for-device")
    h=run(["openssl","x509","-in",PRIVATE/"ca.crt","-subject_hash_old","-noout"]).stdout.decode().strip()
    adb(role,"shell","mkdir","-p","/data/misc/user/0/cacerts-added")
    adb(role,"push",PRIVATE/"ca.crt","/data/local/tmp/cc-ca.crt")
    adb(role,"shell","cp","/data/local/tmp/cc-ca.crt","/data/misc/user/0/cacerts-added/"+h+".0")
    adb(role,"shell","chmod","644","/data/misc/user/0/cacerts-added/"+h+".0")
    adb(role,"shell","chown","system:system","/data/misc/user/0/cacerts-added/"+h+".0")
    adb(role,"shell","restorecon","-RF","/data/misc/user/0/cacerts-added")
    adb(role,"reverse","tcp:9000","tcp:9000")
    adb(role,"shell","settings","put","system","screen_off_timeout","1800000")
    adb(role,"shell","input","keyevent","KEYCODE_WAKEUP");adb(role,"shell","wm","dismiss-keyguard")
    for apk in [ROOT/"app/build/outputs/apk/emulator/debug/app-emulator-debug.apk",
                ROOT/"app/build/outputs/apk/androidTest/emulator/debug/app-emulator-debug-androidTest.apk"]:
        adb(role,"install","-r","-t",apk)
    adb(role,"shell","pm","grant",PKG,"android.permission.POST_NOTIFICATIONS")
    account=ACCOUNTS[0 if role=="A" else 1].copy()
    account["mqttPassword"]=MQTT["demo-neighbor" if role=="A" else "demo-admin"]
    f=PRIVATE/("private-"+role+".json");f.write_text(json.dumps(account));f.chmod(0o600)
    adb(role,"push",f,"/data/local/tmp/ab-private.json")
    adb(role,"shell","chmod","644","/data/local/tmp/ab-private.json")
    adb(role,"shell","run-as",PKG,"mkdir","-p","files")
    adb(role,"shell","run-as",PKG,"cp","/data/local/tmp/ab-private.json","files/ab-private.json")
    adb(role,"shell","rm","/data/local/tmp/ab-private.json")
    return {"serial":SERIALS[role],"android":adb(role,"shell","getprop","ro.build.version.release").stdout.decode().strip(),
            "api":adb(role,"shell","getprop","ro.build.version.sdk").stdout.decode().strip(),
            "reverse":adb(role,"reverse","--list").stdout.decode().strip()}

def instrument(role,phase="full"):
    result=run([SDK/"platform-tools/adb","-s",SERIALS[role],"shell","am","instrument","-w",
        "-e","class","cl.aik1a.comunidadconectada.integration.TwoAndroidTest",
        "-e","role",role,"-e","phase",phase,
        PKG+".test/androidx.test.runner.AndroidJUnitRunner"],timeout=900)
    text=result.stdout.decode(errors="replace")
    (OUT/(role+"-"+phase+"-instrumentation.txt")).write_text(text)
    if "OK (1 test)" not in text or "FAILURES!!!" in text:
        print(text[-12000:],flush=True)
        raise RuntimeError("Android instrumented test failed: "+role+" "+phase)
def collect(role):
    dest=OUT/role;dest.mkdir(exist_ok=True)
    names=adb(role,"shell","run-as",PKG,"ls","files/ab-evidence").stdout.decode().splitlines()
    for name in names:
        if name.endswith(".png") or name=="observations.txt":
            data=adb(role,"exec-out","run-as",PKG,"cat","files/ab-evidence/"+name).stdout
            (dest/name).write_bytes(data)

OUT.mkdir(exist_ok=True)
summary={"head_sha":json.loads(pathlib.Path(os.environ["GITHUB_EVENT_PATH"]).read_text()).get("pull_request",{}).get("head",{}).get("sha",os.environ.get("GITHUB_SHA")),"checkout_sha":os.environ.get("GITHUB_SHA"),"date":time.strftime("%Y-%m-%dT%H:%M:%SZ",time.gmtime()),
         "variant":"emulatorDebug","firebase_project":"demo-comunidad","fcm_real":"BLOCKED: no authorized production configuration",
         "cases":{}}
try:
    os.environ["ANDROID_AVD_HOME"]=str(PRIVATE/"avds")
    pathlib.Path(os.environ["ANDROID_AVD_HOME"]).mkdir(parents=True,exist_ok=True)
    run([SDK/"platform-tools/adb","start-server"])
    MQTT=prepare_broker()
    ACCOUNTS=json.loads((ROOT/"backend/.emulator-data/credentials.json").read_text())
    server=http.server.ThreadingHTTPServer(("0.0.0.0",8765),Handler)
    threading.Thread(target=server.serve_forever,daemon=True).start()
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        futures={r:pool.submit(boot,r) for r in SERIALS}
        summary["devices"]={r:f.result() for r,f in futures.items()}
    run([SDK/"platform-tools/adb","devices","-l"])
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        futures=[pool.submit(instrument,r) for r in SERIALS]
        errors=[]
        for f in futures:
            try:f.result()
            except Exception as e:errors.append(str(e))
        if errors:raise RuntimeError("; ".join(errors))
    for case in ["P03","P06","P07","P08","P09","P10","P11","P12"]:
        summary["cases"][case]="PASS: coordinated Android A/B"
    summary["cases"]["P04"]="PASS: Android neighbor direct RTDB SDK blocked announcement creation and self-assignment as admin (FCM real is separate P05)"
    summary["cases"]["P13"]="PARTIAL: Android RTDB denial; broker ACL covered separately"
    summary["cases"]["P14"]="PARTIAL: foreground and background observed; final-state checks follow"
    # After the B test finishes its Activity, use a real Android A publisher.
    instrument("A","publish")
    dump=adb("B","shell","dumpsys","notification","--noredact").stdout.decode(errors="replace")
    summary["activity_finished_notification_records"]=sum("NotificationRecord(" in l and PKG in l for l in dump.splitlines())
    adb("B","shell","am","force-stop",PKG)
    instrument("A","publish")
    dump=adb("B","shell","dumpsys","notification","--noredact").stdout.decode(errors="replace")
    summary["force_stopped_notification_records"]=sum("NotificationRecord(" in l and PKG in l for l in dump.splitlines())
    summary["result"]="PASS_EXECUTED_CASES; FCM and full P13/P14 remain separate"
except Exception as e:
    summary["result"]="FAILED";summary["error"]=type(e).__name__+": "+str(e)
    for log in PRIVATE.glob("emulator-*.log"):
        lines=[line for line in log.read_text(errors="replace").splitlines() if any(word in line for word in ["ERROR","FATAL","error while loading"]) and "token" not in line.lower()]
        print(log.name,"\n".join(lines[-10:]),flush=True)
    raise
finally:
    for role in SERIALS:
        try:collect(role)
        except Exception:pass
    summary["barriers"]={k:sorted(v) for k,v in ARRIVALS.items()}
    (OUT/"summary.json").write_text(json.dumps(summary,indent=2))
    for proc in PROCS:
        if proc.poll() is None:proc.terminate()
    if BROKER and BROKER.poll() is None:BROKER.terminate()
