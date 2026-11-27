# Operación: réplicas, antivirus, alertas, notificaciones y búsqueda por significado

Todo lo de este documento es **opcional** y gratuito. Si no configuras nada, la aplicación funciona igual (con las salvedades que se indican).

## 1. Varias réplicas
- El **límite de intentos** (login, registro, IA…) cuenta en la base de datos (tabla `rate_limits`), así que todas las réplicas comparten el mismo contador. En PostgreSQL usa una sola sentencia atómica; está probado con concurrencia real.
- Si la base no responde, cada instancia cae a un contador en memoria (mejor un límite imperfecto que dejar a todos sin entrar).
- `TIZA_RATE_LIMIT_STORE=memory` fuerza el contador en memoria (una sola instancia o pruebas).
- Las sesiones, el cupo y los pagos ya vivían en la base de datos; la lista de tareas programadas (avisos de vencimiento, limpiezas) corre en cada réplica y es segura de repetir.

## 2. Antivirus de adjuntos
- **Siempre activo:** se rechaza la firma de prueba EICAR (así se comprueba que la revisión funciona sin un virus real).
- **ClamAV (opcional, software libre):** `TIZA_CLAMAV_HOST` (y `TIZA_CLAMAV_PORT`, por defecto 3310). Cada archivo se envía al servidor `clamd` (protocolo INSTREAM) antes de guardarse. Para probarlo en local:
  ```powershell
  docker run -d --name clamav -p 3310:3310 clamav/clamav:stable
  $env:TIZA_CLAMAV_HOST = "localhost"
  ```
  ClamAV tarda unos minutos en descargar sus firmas la primera vez y necesita ~1–2 GB de memoria.
- Si ClamAV no responde, **se rechaza el archivo** (fail-closed). Con `TIZA_CLAMAV_FAIL_OPEN=true` se acepta y queda un aviso en el registro.
- Límite honesto: un antivirus reduce el riesgo, no lo elimina. Los adjuntos solo se guardan cifrados y el texto de los PDF se envía a la IA; nunca se ejecutan.

## 3. Alertas de errores por webhook
- `TIZA_ALERT_WEBHOOK_URL` = la dirección de un webhook de entrada de **Discord, Slack o Teams** (gratis). Cada error 500 inesperado envía un aviso con la ruta, el tipo de excepción y un mensaje corto.
- Nunca incluye contenido de consultas ni datos de usuarios. El mismo error se avisa una vez cada 10 minutos y hay un máximo de 10 por hora.
- Complementa (no reemplaza) un monitoreo de disponibilidad externo sobre `/actuator/health` (por ejemplo UptimeRobot, plan gratuito). Sentry es otra opción si el cliente la prefiere: requiere su cuenta y su DSN.

## 4. Notificaciones Web Push
1. Genera las claves VAPID (una sola vez) y guárdalas en la bóveda de contraseñas del cliente:
   ```powershell
   .\scripts\generar-vapid.ps1      # necesita Java; imprime TIZA_VAPID_PUBLIC / TIZA_VAPID_PRIVATE
   ```
2. Define `TIZA_VAPID_PUBLIC`, `TIZA_VAPID_PRIVATE` y `TIZA_VAPID_SUBJECT` (`mailto:` del cliente).
3. En `/cuenta.html` aparece "Avisos en este dispositivo". Hoy se avisa cuando el plan está por vencer, además del correo.
- Los avisos van **cifrados de extremo a extremo** hacia el navegador (RFC 8291) y firmados con VAPID (RFC 8292). Solo se aceptan los servicios de push conocidos (FCM, Mozilla, Windows, Apple): una lista blanca evita que un usuario haga que el servidor llame a direcciones internas.
- **iPhone:** solo funcionan si la app está **instalada en la pantalla de inicio** (iOS 16.4 o superior). Dentro de la app nativa de Capacitor (WebView) no hay Web Push; para eso haría falta APNs, que necesita la cuenta de desarrollador de Apple del cliente.
- Con la app nativa se añadió el plugin **Compartir** de Capacitor ("Compartir" en cada respuesta, con la hoja nativa del sistema). Es una función nativa real para la revisión de Apple, pero no garantiza por sí sola la aprobación (ver `MOVILES.md`).

## 5. Búsqueda por significado en la normativa
Por defecto la búsqueda es léxica (BM25): encuentra las palabras que escribió el usuario. Con embeddings también encuentra el **sentido** ("acoso entre alumnos" ↔ "bullying escolar").
- Activación: `TIZA_RAG_EMBEDDINGS=true`. Usa el mismo proveedor que el chat (`TIZA_AI_PROVIDER`): Gemini (`gemini-embedding-001`), OpenAI (`text-embedding-3-small`) u **Ollama gratis** (`ollama pull nomic-embed-text`). El modelo se cambia con `TIZA_RAG_EMBEDDING_MODEL`.
- En el panel (Normativa) aparece cuántos fragmentos están indexados y un botón para indexar. Los fragmentos nuevos o editados se indexan solos en segundo plano.
- Se combina con BM25 (fusión por rangos). Si el servicio de embeddings falla, la búsqueda cae a BM25 sin romperse. `TIZA_RAG_MIN_SIMILARITY` (0,55) ajusta qué tan parecido debe ser.
- Privacidad: el texto de la consulta se enmascara (correos y números largos) antes de enviarse a calcular su vector, igual que en el chat. Cada consulta del Plan Avanzado hace una llamada adicional al servicio de embeddings.
- **No está probado con un proveedor real**, solo con un servicio simulado. Con Gemini u OpenAI el cálculo puede tener costo según el plan del cliente.

## 6. Regenerar una respuesta
"Regenerar" en la última respuesta vuelve a preguntar lo mismo con el contexto anterior y **reemplaza** la respuesta (y su valoración). Cuesta **una consulta** del cupo, igual que una respuesta nueva; si la IA falla, se conserva la anterior y se devuelve la consulta. No reenvía el texto de los archivos adjuntos de esa pregunta.