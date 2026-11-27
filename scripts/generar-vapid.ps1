<#
 Genera un par de claves VAPID (ECDSA P-256) para las notificaciones Web Push. Necesita Java (el mismo JDK del proyecto).
 Uso:  .\scripts\generar-vapid.ps1
 Copia los valores a las variables de entorno TIZA_VAPID_PUBLIC y TIZA_VAPID_PRIVATE.
 La clave PRIVADA es un secreto: guardala en el gestor de contrasenas del cliente, no en el repositorio.
#>
java "$PSScriptRoot\GenerarVapid.java"