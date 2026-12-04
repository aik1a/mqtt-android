# Comunidad Conectada — Plan de corrección para Terra

**Fecha:** 2026-12-02
**Repositorio:** `aik1a/mqtt-android`
**Rama auditada:** `feat/chat-autonomous-20261201` (PR #1, borrador; **no fusionar**).
**Commit de referencia inicial:** `1f0e3e42dedbc5f42cfd6ea2c7173707e2155f67`.
**Issue de seguimiento:** [#2 — encargo a Terra](https://github.com/aik1a/mqtt-android/issues/2), abierto y pendiente de ejecución.

## 1. Diagnóstico confirmado y límites

- Última ejecución examinada: [GitHub Actions #46811460320](https://github.com/aik1a/mqtt-android/actions/runs/46811460320).
- `firebase` aprobado, `mqtt_tls_acl` aprobado, `android` (compilación, unit tests, lint) aprobado.
- `android_instrumentation` falló en `FirebaseFlowTest.registerChatProductProfileLogoutAndLogin`, tras arrancar el emulador y ejecutar 3 tests: **2 pasaron y 1 falló**.
- Error concreto: `java.lang.AssertionError: Expected UI text: Vecino UI` después de pulsar `Registrarme`. No está demostrado si falló Auth, la escritura/lectura RTDB, la navegación o la sincronización de interfaz; **no asumir la causa**.
- Archivos de análisis: `FirebaseFlowTest.java`, `AuthUiTest.java`, `MainActivity.java` (`registration`, `loadProfile`, `home`), `AuthRepository.java`, `CommunityApp.java`, `Profile.java`, `database.rules.json`, `.github/workflows/verify.yml`.
- Pruebas manuales con ADB y **dos emuladores quedan pospuestas** por decisión del usuario. El broker Mosquitto TLS local en Windows arrancó; no exigir Docker ni instalación adicional para esta fase.
- Firebase real `mqtt-45087` y FCM real **siguen pendientes** de credenciales y pruebas válidas; no afirmar despliegue. Sin secretos, contraseñas, service accounts, tokens o claves en commits/CI/issues.

## 2. Trabajo ordenado por prioridad

### T01 · P0 · Obtener evidencia diagnóstica

1. Inspeccionar el artifact `android-device-test-results` del run fallido, logs de instrumentación y capturas/árbol de vista disponibles. Reproducir en CI con Firebase Auth y RTDB Emulator Suite, sin PC del usuario.
2. Mejorar el helper `waitText` solo para reportar, al fallar, pantalla visible y mensaje de estado (`R.id.status`), etapa de autenticación y presencia/ausencia de perfil; excluir correos, contraseñas y tokens de los logs.
3. Distinguir claramente: rechazo de validación, creación de usuario, denegación de escritura RTDB, error de lectura, UI en pantalla equivocada, problema de ciclo de vida o condición de carrera.
**Salida:** evidencia + diagnóstico específico y reproducible; no inventar un bug.

### T02 · P0 · Reparación mínima y trazable

1. Corregir la causa raíz en lógica Android, integración Firebase o test, **según evidencia**.
2. Mantener registro atómico en términos funcionales: Auth y perfil deben quedar consistentes para permitir acceso; conservar camino legítimo `Completar perfil` si Auth creó la cuenta pero falló RTDB.
3. No debilitar reglas RTDB, no suprimir aserciones, no marcar pruebas `ignore`, no introducir `Thread.sleep` como única solución y no añadir credenciales de producción.
4. Si el fallo es flakiness del test, esperar por condición observable y usar entorno aislado/identificadores únicos; justificar la diferencia con un defecto de producción.
**Salida:** diff acotado, explicación de causa raíz y test de regresión.

### T03 · P0 · Ejecutar verificación completa

- `assembleEmulatorDebug`, `testEmulatorDebugUnitTest`, `lintEmulatorDebug` en verde.
- Firebase Emulator Suite: unitarios e integración/reglas en verde.
- MQTT TLS/ACL y smoke test del broker local en verde.
- Instrumentación Android: **3/3 pasando**, incluido registro → perfil → chat → productos → edición de nombre → logout → login.
- Verificar **dos ejecuciones consecutivas exitosas** del workflow con el SHA corregido. Si alguna falla, documentar causa y corregir antes de declarar cierre.
- Adjuntar URL exacta de runs, artefactos de reportes y APK generado; registrar SHA de los commits.

### T04 · P1 · Auditoría de cierre

1. Actualizar el registro de evidencias y matriz técnica sin puntuar como aprobados ensayos no realizados.
2. Identificar riesgos restantes y relacionarlos con casos P01–P14 y los criterios de aceptación.
3. Mantener explícitamente **pendientes**: FCM extremo a extremo en `mqtt-45087`, prueba Android↔MQTT↔Android con dos emuladores, casos de fondo/force-stop y tres pruebas de usabilidad reales.
4. Solicitar revisión del orquestador. No fusionar PRs ni declarar nota ≥90/100 sin puertas críticas y evidencia.

## 3. Método de ejecución y entrega de Terra

- Rol: **Codificador especializado Terra**. El orquestador conserva auditoría, puntaje, integración y decisión final.
- Leer este plan y PR #1; trabajar en rama nueva `fix/terra-android-ui-flow-20261202` desde `feat/chat-autonomous-20261201`.
- Abrir PR borrador **contra la rama `feat/chat-autonomous-20261201`**, no contra `main` ni `ev5/mvp`.
- Implementar T01→T04 en ese orden; dejar commits claros, pruebas automáticas y evidencia enlazada.
- Máximo dos intentos de reparación localizada antes de informar bloqueo y diagnóstico.
- No modificar el broker local Windows salvo que un defecto verificado sea relevante para el fallo de UI; no instalar Docker ni pedir ADB para completar P0.
- Conservar `main` y PR #1 sin merge. No presentar intentos, mocks ni pruebas sintéticas como ejecuciones reales en producción.

## 4. Formato obligatorio de respuesta del agente

| Campo | Contenido |
|---|---|
| Diagnóstico | Causa confirmada y evidencia, o pendiente si no se pudo reproducir |
| Cambios | Rutas de archivos y justificación |
| Build/pruebas | Comandos, resultados reales y enlaces a Actions |
| Entrega | Rama, commit SHA y URL del PR borrador |
| Pendientes | Pruebas bloqueadas por acceso, ADB o producción |
| Veredicto | `LISTO PARA AUDITORÍA` o `BLOQUEADO`, sin autoaprobar cierre |

## 5. Prompt de derivación — Terra

> Eres **Terra**, agente codificador para el repositorio `aik1a/mqtt-android`. Ejecuta el plan `docs/PLAN_CORRECCION_TERRA_2026-12-02.md` en orden T01–T04. Trabaja desde `feat/chat-autonomous-20261201` en `fix/terra-android-ui-flow-20261202`, en un PR borrador contra esa rama. Reproduce y diagnostica el fallo instrumental de `FirebaseFlowTest` en el run 46811460320 (`Expected UI text: Vecino UI`); corrige la causa, no los síntomas; mantén seguridad de Firebase y pruebas sin omitir. Repite CI hasta obtener 3/3 pruebas Android y dos runs verdes consecutivos en el SHA final; documenta evidencia, diffs, commits y PR. **No uses Docker, no dependas del ADB del usuario, no accedas a credenciales reales, no declares FCM real validado ni fusiones a main.** Informa el resultado de forma breve con SHA, builds, pruebas y bloqueos. El orquestador decidirá la aprobación.

**Estado de traspaso:** plan preparado para Terra. Un issue GitHub sirve como ticket de derivación; por sí solo no ejecuta al agente.
