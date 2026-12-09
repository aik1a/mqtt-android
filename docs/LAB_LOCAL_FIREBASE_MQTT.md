# Laboratorio local — Comunidad Conectada, Firebase y MQTT

**Alcance:** pruebas en dos emuladores Android sin usar ni modificar Firebase real. Proyecto de prueba: demo-comunidad. Proyecto existente del estudiante: mqtt-45087.

## 1. Preparación Windows SIN Docker

Usar la rama `main` (versión consolidada). Se requiere Node 20+, JDK 17, Android Studio y Eclipse Mosquitto instalado directamente en Windows.

Primera instalación (PowerShell):

    winget install -e --id EclipseFoundation.Mosquitto

Para generar TLS, el script utiliza openssl.exe desde PATH o Git para Windows (habitualmente C:\Program Files\Git\usr\bin\openssl.exe). Si no tienes Git para Windows, instala OpenSSL en PATH. No instalar Docker.

Terminal 1, desde backend:

    npm ci
    npx firebase emulators:start --project demo-comunidad --config ../firebase.json --only auth,database

Terminal 2, desde backend (PowerShell):

    $env:FIREBASE_AUTH_EMULATOR_HOST="127.0.0.1:9099"
    $env:FIREBASE_DATABASE_EMULATOR_HOST="127.0.0.1:9000"
    node seed-emulator.js

Crea dos identidades ficticias:

- demo-neighbor@example.test, UID demo-neighbor, rol neighbor
- demo-admin@example.test, UID demo-admin, rol admin

Las claves de inicio de sesión quedan en backend/.emulator-data/credentials.json, ignorado por Git.

Terminal 3, desde la raíz, PowerShell:

    .\scripts\local-mqtt-windows.ps1 start

El script ejecuta Mosquitto como proceso local, sin Docker. Genera una CA de prueba de 30 días, certificados, permisos MQTT por UID y dos contraseñas aleatorias. Escucha solo en 127.0.0.1:8883, que los emuladores Android alcanzan por ssl://10.0.2.2:8883. Las identidades y contraseñas están en .local-mqtt/windows/credentials.json (ignorado por Git). El cierre usa .\scripts\local-mqtt-windows.ps1 stop. El antiguo script Node con Docker se conserva únicamente como opción alternativa y para CI.

## 2. Instalar la CA de prueba en ambos emuladores

Copiar .local-mqtt/windows/certs/ca.crt a cada emulador:

    adb devices
    adb -s emulator-5554 push .local-mqtt/windows/certs/ca.crt /sdcard/Download/cc-mqtt-ca.crt
    adb -s emulator-5556 push .local-mqtt/windows/certs/ca.crt /sdcard/Download/cc-mqtt-ca.crt

Adaptar los seriales al resultado de adb devices. Luego en cada Android abrir Ajustes > Seguridad > Cifrado y credenciales > Instalar certificado > CA, elegir cc-mqtt-ca.crt. Android puede pedir configurar un bloqueo de pantalla.

Solo el flavor emulator confía en CA de usuario. El flavor production conserva el trust store estándar. Nunca instalar la CA de pruebas en equipos de uso habitual.

**Comprobación rápida del broker:**

    .\scripts\local-mqtt-windows.ps1 status

Si Windows bloquea la ejecución de scripts por política, ejecutar solo este proceso como:

    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\local-mqtt-windows.ps1 start

No hace falta abrir puertos del router ni instalar servicios. La configuración es exclusivamente de laboratorio local.

## 3. Compilar e instalar

Desde la raíz del repositorio en PowerShell:

    .\gradlew.bat assembleEmulatorDebug

Instalar el APK resultante en dos emuladores (Android Studio o adb install). Ambos apuntan a la misma RTDB emulada mediante 10.0.2.2.

Antes de ensayar desconexión/reconexión RTDB, establecer el retorno local en cada emulador:

    adb -s emulator-5554 reverse tcp:9000 tcp:9000
    adb -s emulator-5556 reverse tcp:9000 tcp:9000

La instancia Android conserva el endpoint inicial 10.0.2.2. El servidor RTDB local anuncia una dirección loopback en el saludo; el túnel permite que ese destino siga llegando al anfitrión al reconectar. Repetir tras reiniciar el dispositivo y comprobar con `adb -s SERIAL reverse --list`. La CI configura el mismo túnel antes de las regresiones offline. Esto solo corresponde al laboratorio; no cambia Firebase productivo ni la instancia compartida de CommunityApp.


## 4. Pruebas Android A → Android B

1. Iniciar sesión con vecino en emulador A y administrador en emulador B.
2. Abrir Alertas comunitarias. La pantalla autocompleta el UID y la URL ssl://10.0.2.2:8883.
3. Introducir la contraseña MQTT local correspondiente a cada UID, conectar y confirmar suscripción en ambos.
4. Desde A activar alerta; verificar nodo de alerta en RTDB y recepción/notificación en B.
5. Desde B abrir el incidente, confirmar lectura, marcar atendida y cerrar.
6. Verificar que hay una sola lectura por UID, y que la alerta no se duplica al reenviar el mismo ID.
7. Cortar/restaurar red en uno de los emuladores y comprobar reconexión y resuscripción.
8. Guardar capturas, fecha, commit, resultado real y logs. No presentar una simulación como ejecución.

Broker local detenido con:

    .\scripts\local-mqtt-windows.ps1 stop

## 5. Firebase real existente: mqtt-45087

Este flujo no despliega, modifica ni factura el proyecto real.

1. Guardar el google-services.json original de mqtt-45087 en app/google-services.json (ignorado por Git).
2. Desde la raíz ejecutar:

       node scripts/check-firebase-config.mjs
       .\gradlew.bat assembleProductionDebug

3. Para preflight administrativo opcional, desde backend con credenciales almacenadas solo en el PC:

       $env:GOOGLE_APPLICATION_CREDENTIALS="C:\ruta\privada\service-account.json"
       $env:FIREBASE_DATABASE_URL="https://TU-INSTANCIA.firebasedatabase.app"
       npm run verify:production

   Si hay FCM_TEST_TOKEN, se usa únicamente validateOnly: no genera una notificación real. El envío real exige Android con Google Play Services, una publicación nueva del administrador y el emisor local. Para este último, configurar adicionalmente `$env:FCM_TEST_RECIPIENT_UIDS="UID_VECINO_DE_PRUEBA"` con el UID real de la cuenta ficticia autorizada (o varios UID separados por comas) y ejecutar `npm start` desde `backend`. Sin esa lista explícita el emisor no arranca.
4. Publicar reglas de Firebase exclusivamente después de revisar su efecto sobre datos existentes; nunca enviar service-account ni tokens por chat.

## 6. Qué certifica cada prueba

| Evidencia | Acredita | No acredita |
|---|---|---|
| 18 casos RTDB + 6 tests Node | reglas, perfiles, dispatcher con gateway FCM simulado | entrega FCM real |
| 6 casos TLS/ACL Mosquitto CI | dos clientes sintéticos con TLS, QoS1 y permisos | dos Android reales |
| Prueba instrumental Android | flujo visible en emulador; API 30 y 33 aprobadas en la CI del 7 de diciembre | FCM productivo |
| Demo 2 emuladores | funcionamiento conjunto del cliente Android + broker local | notificaciones tras force-stop |
| Capturas real Firebase | entrega FCM en el dispositivo y las condiciones de la prueba | compatibilidad con todos los Android |

**Cierre académico:** completar los 14 casos obligatorios, las pruebas de usabilidad con tres participantes reales y la auditoría final; no declarar aprobadas pruebas que no se ejecutaron.
