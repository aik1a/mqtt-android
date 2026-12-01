# Comunidad Conectada — Estado auditado al 01-12-2026

## Línea base, rama y trazabilidad

- Línea base: `ev5/mvp`, commit `a4bd8d68a6bb28c13422b7ba89a0fbe1e4cfb921`.
- Implementación propuesta en `feat/chat-autonomous-20261201` (PR [#1](https://github.com/aik1a/mqtt-android/pull/1)). Mantener PR como borrador hasta completar las pruebas manuales.
- CI ejecutado satisfactoriamente para commit `9899273d`: [GitHub Actions 46717572757](https://github.com/aik1a/mqtt-android/actions/runs/46717572757).
- Jobs aprobados: `assembleEmulatorDebug`, `testEmulatorDebugUnitTest`, `lintEmulatorDebug`, pruebas unitarias Node.js y pruebas de reglas/integ. con Firebase Emulator Suite.
- Evidencia generada: artifact `android-reports-apk` del workflow (APK del flavor emulator y reportes). Ese APK no contiene configuración Firebase real ni prueba FCM real.

## Avance verificable

| Área | Evidencia en código y CI | Limitación |
|---|---|---|
| Autenticación y perfiles | Código existente, unit tests, reglas RTDB | Flujo Android instrumental no ejecutado en este workflow |
| Chat y publicaciones | Pruebas de dos clientes RTDB | No se validaron dos pantallas Android |
| Productos disponible/vendido | Regla owner-only, publicación/actualización y tests positivos/negativos | Falta captura de UI |
| Anuncios | Backend Node, reglas, receptor FCM y compilación Android | Pendiente entrega real FCM y navegación desde aviso |
| MQTT | Cliente Paho TLS, QoS1, retain=false, suscripción y manejo de duplicados, compila | Falta broker operativo con ACL, 2 dispositivos y pruebas de reconexión reales |
| Alertas e incidentes | Persistencia RTDB, estados y reglas; pruebas pasan | Falta prueba completa Android→MQTT→Android |
| Confirmación de lectura | RTDB por UID y restricciones de única escritura; tests pasan | Falta demostración de interfaz y contador |
| Seguridad | Reglas Firebase evaluadas en emulador | ACL de EMQX no desplegadas ni ensayadas |
| Resiliencia | Código de reconexión y reintento | P08/P09/P10/P14 requieren ejecución real |
| Informe | Anexo técnico actualizado y matriz editable preparada | No atribuir pruebas manuales no ejecutadas |

## Condiciones de cierre antes de aprobar

1. Provisionar un broker MQTT con TLS válido y credenciales por UID; publicar política ACL que limite publicación del usuario y suscripción de su comunidad.
2. Ejecutar P07–P10 y P13 con dos emuladores/dispositivos conectados al mismo RTDB/broker.
3. Configurar Firebase real (credenciales fuera de repositorio), emisor Node.js y probar P05 (anuncio FCM real, app abierta y segundo plano, apertura de detalle).
4. Ejecutar P14 y registrar resultados observables por estado de Android, sin prometer entrega universal.
5. Reunir pruebas de usabilidad de tres participantes reales.
6. Integrar sus capturas y logs, y completar los 14 resultados P01–P14 sin inventar aprobaciones.
7. Aplicar matriz interna de 100 puntos con mínimo 90 **más puertas críticas obligatorias**; evaluar la rúbrica docente de 100 puntos por separado.

No existe evidencia suficiente para declarar **aprobado el proyecto completo**. Se acredita el build y pruebas automatizadas, no la evaluación práctica integral.
