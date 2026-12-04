# Diagnóstico de registro Android — 2026-12-02

## Evidencia

- [Run original 46811460320](https://github.com/aik1a/mqtt-android/actions/runs/46811460320): 2/3 pruebas instrumentadas, fallo esperando identidad tras registro.
- [Run diagnóstico 46814270819](https://github.com/aik1a/mqtt-android/actions/runs/46814270819), commit `c49c2797868be450d962aa1762f54f11ddbe9c1e`: 2/3. Firebase, Android build/lint y MQTT pasaron. La interfaz permaneció en registro con «Guardando cuenta y perfil…», Auth presente y lectura de perfil presente.
- La lectura `get()` puede devolver la escritura local pendiente; **no demuestra que RTDB haya confirmado o almacenado el perfil en servidor**. El logcat registra creación Auth y no muestra un error de transporte RTDB; por sí solo no identifica la causa.
- [Run 46815206939](https://github.com/aik1a/mqtt-android/actions/runs/46815206939), commit `f85757f0e01ad404bf384a9fca85dc5b8cc88642`: 2/3; TCP al emulador RTDB accesible, pero el cliente observado nunca informó conexión. Los otros tres jobs aprobaron.
- [Run 46815880998](https://github.com/aik1a/mqtt-android/actions/runs/46815880998), commit `0115dea120a4c45ec6d20d31418667d097b22754`: 2/3 con el mismo estado. Una sonda anónima identificó que el saludo WebSocket anuncia un host loopback; no demuestra que ese dato cause el fallo observado. La sonda temporal se retiró de la reparación.

## Causa identificada y reparación propuesta

En Firebase Database Android 21.0.0, `FirebaseDatabaseComponent` guarda instancias en un mapa cuya clave es `RepoInfo`. La primera referencia aplica los ajustes de emulador y modifica el host de esa misma clave, que participa en su hash. En `MainActivity.onCreate`, `CommunityRepository` obtiene esa primera referencia; posteriores llamadas a `FirebaseDatabase.getInstance()` pueden devolver otra instancia sin configurar. Auth utiliza el emulador, mientras la escritura de perfil queda pendiente en una instancia distinta. Esta secuencia concuerda con los datos observados; el run corregido debe confirmar la reparación de extremo a extremo.

La versión está incluida en [Firebase Android BoM 33.7.0](https://firebase.google.com/support/release-notes/android#bom_v33-7-0); se revisó el [código fuente oficial de Firebase Database 21.0.0](https://dl.google.com/dl/android/maven2/com/google/firebase/firebase-database/21.0.0/firebase-database-21.0.0-sources.jar), en particular `FirebaseDatabaseComponent`, `FirebaseDatabase.ensureRepo` y `RepoInfo`.

La aplicación conserva ahora una instancia configurada en `CommunityApp` y todos los consumidores la comparten. La prueba instrumentada comprueba que el destino siga siendo el emulador después de obtener una referencia, y mantiene el flujo original. No se cambia la configuración Firebase de producción ni las reglas.

El saludo WebSocket que anuncia loopback puede afectar reconexiones en Android; no se ha demostrado que sea la causa de este fallo y la prueba P0 no valida reconexión tras `goOffline()`/`goOnline()`. Sigue como riesgo pendiente de ensayo específico.

## Matriz al momento de la reparación, antes de CI

Los resultados posteriores de la reparación se registran en el [PR borrador #3](https://github.com/aik1a/mqtt-android/pull/3).

| Comprobación | Estado y alcance |
|---|---|
| Creación Auth emulator | Observada en run diagnóstico |
| Confirmación escritura RTDB | Pendiente; el flujo sigue esperando |
| Conexión RTDB | TCP accesible; el cliente observado no conectó en run diagnóstico |
| Flujo UI instrumentado | Falló 1 de 3 |
| Firebase, build/lint, MQTT en run diagnóstico | Aprobados en CI |
| Dos runs completos verdes del SHA final | Pendiente |
| FCM real mqtt-45087, dos Android, fondo/force-stop y 3 usuarios | Pendientes; no ensayados |

La observación adicional registra solo estados de conexión y alcance TCP; el reporte de servidor contiene conteos de categorías, sin volcar registros. Los artifacts automáticos de Android pueden contener identificadores sintéticos y deben manejarse con cautela. No se han modificado reglas ni pruebas de aceptación. Firebase real, FCM y ensayos manuales continúan pendientes.

