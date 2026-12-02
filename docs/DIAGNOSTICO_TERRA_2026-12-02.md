# Diagnóstico de registro Android — 2026-12-02

## Evidencia

- [Run original 46811460320](https://github.com/aik1a/mqtt-android/actions/runs/46811460320): 2/3 pruebas instrumentadas, fallo esperando identidad tras registro.
- [Run diagnóstico 46814270819](https://github.com/aik1a/mqtt-android/actions/runs/46814270819), commit `c49c2797868be450d962aa1762f54f11ddbe9c1e`: 2/3. Firebase, Android build/lint y MQTT pasaron. La interfaz permaneció en registro con «Guardando cuenta y perfil…», Auth presente y lectura de perfil presente.
- La lectura `get()` puede devolver la escritura local pendiente; **no demuestra que RTDB haya confirmado o almacenado el perfil en servidor**. El logcat registra creación Auth y no muestra un error de transporte RTDB. La causa raíz sigue sin confirmar.

## Matriz de estado

| Comprobación | Estado y alcance |
|---|---|
| Creación Auth emulator | Observada en run diagnóstico |
| Confirmación escritura RTDB | Pendiente; el flujo sigue esperando |
| Conexión RTDB y espacio de nombres | Pendiente de diagnóstico |
| Flujo UI instrumentado | Falló 1 de 3 |
| Firebase, build/lint, MQTT en run diagnóstico | Aprobados en CI |
| Dos runs completos verdes del SHA final | Pendiente |
| FCM real mqtt-45087, dos Android, fondo/force-stop y 3 usuarios | Pendientes; no ensayados |

La observación adicional registra solo estados de conexión y alcance TCP; el reporte de servidor contiene conteos de categorías, sin volcar registros. Los artifacts automáticos de Android pueden contener identificadores sintéticos y deben manejarse con cautela. No se han modificado reglas ni pruebas de aceptación.
