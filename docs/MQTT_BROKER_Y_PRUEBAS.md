# MQTT — Configuración y pruebas verificables

Proyecto: Comunidad Conectada (Android Java, Firebase RTDB y MQTT).

**Estado:** cliente implementado en código. **Pendiente:** demostrar broker configurado, ACL y las pruebas P07–P10, P13 y P14 en equipos reales.

## Contrato técnico

- Biblioteca: Eclipse Paho Java 1.2.5, MQTT 3.1.1.
- Transporte: ssl://servidor:8883 con TLS y certificado validado.
- Tópico de publicación: comunidades/{cid}/alertas/{uidPropio}.
- Tópico de suscripción: comunidades/{cid}/alertas/+.
- QoS 1; retain desactivado; sesión limpia; reconexión automática y resuscripción.
- JSON: id, communityId, uid, name, home, createdAt y state.
- El receptor comprueba la alerta en RTDB antes de notificar.
- Deduplicación local por comunidad, receptor, emisor e ID (almacén acotado a 200 registros aproximadamente).
- RTDB guarda historial, confirmación de lectura y estado del incidente.
- Notificaciones locales sujetas a permiso y ciclo de vida de Android.

## Configuración del broker y ACL

Crear credenciales individuales por residente; **la sesión Firebase no autoriza automáticamente MQTT**. El administrador del broker debe asociar cada credencial a su UID y comunidad. No insertar contraseñas compartidas en el APK ni el repositorio.

| Operación | Tópico | Permiso |
|---|---|---|
| PUBLICAR | comunidades/comunidad01/alertas/{UID propio} | Permitir |
| PUBLICAR | Tópicos ajenos o de otra comunidad | Denegar |
| SUSCRIBIR | comunidades/comunidad01/alertas/+ | Permitir |
| SUSCRIBIR | Tópicos de otra comunidad y # global | Denegar |

Las opciones precisas dependen de la versión y edición de EMQX. Documentar la versión, las reglas ACL instaladas, la cadena TLS y pruebas negativas. No desactivar la verificación del certificado.

## Demostración con dos equipos

1. Entrar a la app desde cuentas Firebase distintas de la misma comunidad.
2. Abrir Alertas comunitarias en A y B.
3. Escribir servidor TLS, usuario y contraseña MQTT de cada residente (no se guardan las contraseñas).
4. Conectar y verificar aceptación de la suscripción por el broker.
5. Activar alerta en A. Confirmar en B notificación local, nombre, vivienda e ID; comparar historial RTDB.
6. Intentar publicar desde A en tópico de otro UID: el broker debe rechazarlo.
7. Probar una reconexión, repetición de UUID, lectura de alerta y transición de estados.

## Casos P07–P14 y evidencias mínimas

| Caso | Resultado exigido | Evidencias |
|---|---|---|
| P07 | A publica y B recibe; RTDB contiene incidente | Captura B, log MQTT, nodo RTDB |
| P08 | El mismo UUID dos veces genera un aviso | Dos publicaciones y una notificación |
| P09 | Pérdida/red recuperada; reintento conserva ID | Estados, conexión y una suscripción |
| P10 | Suscripción posterior no repite alerta histórica | Historial y ausencia de aviso |
| P11 | Vecino no cambia estados; admin atiende y cierra | Denegación RTDB y pantallas |
| P12 | Una confirmación por UID pese a pulsar dos veces | Nodo alertReads y contador |
| P13 | Firebase y broker rechazan credenciales y comunidad ajenas | Denegaciones y ACL |
| P14 | Comportamiento real en app abierta, fondo, cerrada, forzada y sin permisos | Captura y log por estado |

Para cada prueba guardar fecha, commit, APK, Android, modelo de dispositivo, usuarios de prueba, pasos, resultado real, evidencia y estado. La usabilidad debe incluir al menos tres participantes reales.

## Límites y riesgos

MQTT QoS1 no demuestra lectura humana ni entrega a todos. Android puede suspender o finalizar la app en segundo plano y un force-stop impide recepción. Las credenciales broker requieren reingreso si termina el proceso. Una escritura RTDB pendiente no se garantiza después de terminar el proceso sin persistencia offline habilitada. Una falla MQTT después de guardar el incidente permite reintentar con el mismo ID sin duplicar el historial. **No marcar un caso como aprobado sin ejecutarlo.**
