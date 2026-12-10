# Revisión de seguridad de las funciones nuevas

Revisión del código agregado después de la versión con 2FA y sesiones por dispositivo: OAuth/Auth0, notificaciones push,
exportar y eliminar cuenta, regenerar, alertas por webhook, antivirus, limitador compartido y búsqueda por significado.
La hizo el mismo asistente que escribió el código, leyendo el código y probando casos de abuso: **no sustituye una revisión
independiente ni una prueba de penetración**.

## Corregido en esta revisión
| # | Hallazgo | Riesgo | Corrección | Prueba |
|---|---|---|---|---|
| 1 | El limitador usaba ventanas fijas alineadas al reloj: repartiendo los intentos en el cambio de ventana se podía hacer casi el doble | Más intentos de fuerza bruta de los permitidos | Ventana deslizante (cuenta la ventana anterior ponderada) | `RateLimiterWindowEdgeTest` |
| 2 | Las claves del limitador (IP, correos en "olvidé mi contraseña") podían recuperarse a partir de un SHA-256 simple | Datos personales en una tabla técnica | Se guarda HMAC-SHA256 con el secreto JWT y separación de dominio; los contadores previos se respetan durante su TTL | `RateLimiterDbTest` |
| 3 | Las alertas de error incluían la primera línea del mensaje de la excepción, que puede citar un correo o un número | Datos personales enviados a Slack/Discord | El mensaje se enmascara igual que lo que va a la IA | `ErrorAlerterTest` |
| 4 | Una cuenta creada con Auth0 (sin contraseña) se podía eliminar solo con una sesión reciente | Un token robado podía borrar la cuenta | Ahora exige 2FA activa y un código válido; la edad de una sesión no cuenta como reautenticación | `AccountDeletionTest` |
| 5 | El service worker aceptaba como "ruta propia" una URL que empieza por `//` (otro dominio) | Una notificación podría abrir otro sitio | Solo rutas del propio sitio (`/algo`, no `//algo`) | revisión del código |
| 6 | Exportar datos fallaba en PostgreSQL (transacción de solo lectura que escribía la auditoría) | Función rota en producción | Transacción normal | `ImprovementsPostgresTest` |

## Revisado sin hallazgos
- **OAuth/OIDC:** `state` comparado en tiempo constante, `nonce`, PKCE S256, firma y audiencia del `id_token` con las claves del proveedor; las redirecciones son a rutas fijas; el error se muestra como texto (sin HTML).
- **Push:** solo servicios de push conocidos (lista blanca), sin credenciales en la URL, claves con tamaño exacto; mensajes cifrados (RFC 8291) y firmados (RFC 8292); una suscripción ajena no se puede borrar.
- **Exportar datos:** solo el titular autenticado, con límite de frecuencia y registro en la bitácora; no incluye contraseñas ni secretos de 2FA.
- **Regenerar, renombrar, valorar:** se comprueba siempre que el caso sea del usuario (404 si no lo es, sin revelar que existe).
- **Comprobante de pago:** los datos se pintan como texto; la referencia viaja en el fragmento de la URL.
- **Búsqueda por significado:** la consulta se enmascara antes de enviarse al servicio de embeddings.

## Riesgos aceptados (decisión del cliente)
- **Vincular por correo con Auth0:** si alguien entra con Auth0 y su correo **verificado** coincide con una cuenta existente, se vinculan. Es seguro mientras el proveedor solo marque como verificados los correos que de verdad lo están; conviene no habilitar en Auth0 conexiones que no verifiquen el correo.
- **Contenido del service worker:** guarda copia de las páginas (no de los datos, que vienen de la API). Al cerrar sesión en un equipo compartido quedan las páginas en caché, sin información del usuario.
- **Antivirus:** reduce el riesgo, no lo elimina. Los adjuntos nunca se ejecutan.

## Pendiente
- Antes de abrir al público, una revisión independiente y una prueba de penetración básica.
- Revisar que `TIZA_REQUIRE_ADMIN_2FA` siga en `true` en producción y que las claves (`TIZA_ENC_KEY`, VAPID, Auth0) estén solo en la bóveda del cliente.
