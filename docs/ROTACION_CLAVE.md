# Rotar la clave de cifrado

La clave maestra (`TIZA_ENC_KEY`) protege las consultas, los adjuntos y los secretos de la verificación en dos pasos.
Rotarla significa pasar todo a una clave nueva **sin perder datos y sin dejar la app fuera de servicio**.

## Cómo funciona
- Cada dato cifrado lleva el identificador de la clave con que se cifró (`k1:...`, `k2:...`). Los datos guardados antes de
  existir la rotación no llevan prefijo y se leen como clave `1`.
- La app puede conocer **varias claves a la vez**: la *actual* (con la que escribe todo lo nuevo) y las *anteriores* (solo para leer).
- Un botón del panel de administración vuelve a cifrar los datos viejos con la clave actual, por lotes y sin bloquear a nadie.

## Cuándo rotar
- Sospechas que la clave se filtró, o alguien que la conocía ya no debe tenerla.
- Como higiene periódica (por ejemplo, una vez al año).

## Pasos
1. **Haz una copia de seguridad** de la base de datos y guarda la clave actual en tu gestor de contraseñas.
2. **Genera la clave nueva** (32 bytes en Base64):
   ```powershell
   [Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
   ```
3. **Cambia las variables** del servicio (Railway → Variables). Si la clave actual era la `1`:

   | Variable | Valor |
   |---|---|
   | `TIZA_ENC_KEY` | la clave **nueva** |
   | `TIZA_ENC_KEY_ID` | `2` (sube el número en cada rotación; **nunca reutilices un id**) |
   | `TIZA_ENC_PREVIOUS_KEYS` | `1:<la clave vieja en Base64>` (varias: `1:...,2:...`) |

4. **Redespliega.** Desde ese momento la app lee con ambas claves y escribe con la nueva.
5. Entra a **Administración → Cifrado de datos** y pulsa **«Migrar los datos a la clave actual»**. Espera a que diga
   *«Nada: todo está con la clave actual»*. Puedes repetirlo las veces que haga falta; no cambia nada ya migrado.
   - Si aparece *«N dato(s) ilegibles»*: son filas que no se pudieron descifrar (clave perdida o dato dañado). Revisa los
     registros del servidor (`No se pudo migrar ...`). Una fila ilegible **no detiene** a las demás.
6. **Retira la clave anterior** solo cuando no haya pendientes y ya no necesites leer copias de seguridad hechas con ella:
   borra `TIZA_ENC_PREVIOUS_KEYS` y redespliega. Si no estás seguro, déjala: no hace daño.

## Advertencias
- **Las copias de seguridad de la base de datos anteriores a la migración siguen cifradas con la clave vieja.** Para restaurarlas
  necesitarás esa clave: guárdala junto con esas copias hasta que las descartes.
- Si pierdes una clave que todavía protege datos, **esos datos no se pueden recuperar**. No hay puerta trasera.
- Rotar esta clave **no** cambia `TIZA_JWT_SECRET`. Si rotas también el secreto de los tokens, todas las sesiones se cierran
  (los usuarios deben ingresar de nuevo).
- La app no arranca si un id de clave se repite, si el formato de `TIZA_ENC_PREVIOUS_KEYS` es incorrecto o si alguna clave
  no mide exactamente 32 bytes.

## Qué se migra
Consultas (títulos y mensajes), adjuntos (nombre y contenido) y secretos de verificación en dos pasos. Las contraseñas no
dependen de esta clave (usan BCrypt).
