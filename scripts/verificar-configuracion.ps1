<#
 Verifica la configuracion de Tiza IA sin llamar a ningun servicio de pago ni imprimir secretos.
 Uso:   .\scripts\verificar-configuracion.ps1 -EnvFile .env
        .\scripts\verificar-configuracion.ps1 -EnvFile .env -ComprobarAuth0
 Lee un archivo con lineas CLAVE=valor (como .env.example) y comprueba lo obligatorio en produccion.
 Con -ComprobarAuth0 consulta el descubrimiento OpenID Connect publico del emisor (no necesita credenciales).
#>
param(
  [string]$EnvFile = ".env",
  [switch]$ComprobarAuth0
)
$ErrorActionPreference = "Stop"
if (-not (Test-Path $EnvFile)) { Write-Host "No existe $EnvFile" -ForegroundColor Red; exit 2 }

$cfg = @{}
foreach ($line in Get-Content $EnvFile) {
  if ($line -match '^\s*#' -or $line -notmatch '=') { continue }
  $k, $v = $line.Split('=', 2)
  $cfg[$k.Trim()] = $v.Trim().Trim('"')
}
$fail = 0
function Ok($m)   { Write-Host "  [OK]   $m" -ForegroundColor Green }
function Bad($m)  { Write-Host "  [FALTA] $m" -ForegroundColor Red; $script:fail++ }
function Warn($m) { Write-Host "  [AVISO] $m" -ForegroundColor Yellow }
function Has($k)  { return $cfg.ContainsKey($k) -and $cfg[$k] -ne "" }

Write-Host "Obligatorio en produccion"
if ($cfg["SPRING_PROFILES_ACTIVE"] -eq "prod") { Ok "perfil prod" } else { Bad "SPRING_PROFILES_ACTIVE=prod" }
if ((Has "TIZA_PUBLIC_URL") -and $cfg["TIZA_PUBLIC_URL"].StartsWith("https://") -and -not $cfg["TIZA_PUBLIC_URL"].EndsWith("/")) { Ok "TIZA_PUBLIC_URL con https y sin barra final" } else { Bad "TIZA_PUBLIC_URL (https://dominio, sin barra final)" }
if ((Has "TIZA_JWT_SECRET") -and $cfg["TIZA_JWT_SECRET"].Length -ge 32) { Ok "TIZA_JWT_SECRET (>= 32 caracteres)" } else { Bad "TIZA_JWT_SECRET (>= 32 caracteres)" }
$keyOk = $false
if (Has "TIZA_ENC_KEY") { try { $keyOk = ([Convert]::FromBase64String($cfg["TIZA_ENC_KEY"])).Length -eq 32 } catch { $keyOk = $false } }
if ($keyOk) { Ok "TIZA_ENC_KEY (Base64 de 32 bytes)" } else { Bad "TIZA_ENC_KEY (Base64 de exactamente 32 bytes)" }
if ((Has "TIZA_ADMIN_EMAIL") -and (Has "TIZA_ADMIN_PASSWORD") -and $cfg["TIZA_ADMIN_PASSWORD"].Length -ge 10) { Ok "administrador inicial" } else { Bad "TIZA_ADMIN_EMAIL y TIZA_ADMIN_PASSWORD (>= 10 caracteres)" }
foreach ($k in "DB_URL", "DB_USER", "DB_PASSWORD") { if (Has $k) { Ok $k } else { Bad $k } }
if ((Has "DB_URL") -and -not $cfg["DB_URL"].StartsWith("jdbc:postgresql:")) { Warn "DB_URL no parece de PostgreSQL" }
foreach ($k in "SPRING_MAIL_HOST", "SPRING_MAIL_USERNAME", "SPRING_MAIL_PASSWORD", "TIZA_MAIL_FROM") { if (Has $k) { Ok $k } else { Bad "$k (sin correo no llegan verificacion ni recuperacion)" } }
if (Has "GEMINI_API_KEY") { Ok "GEMINI_API_KEY" } else { Bad "GEMINI_API_KEY" }

Write-Host "Pagos (Wompi)"
foreach ($k in "TIZA_WOMPI_PUBLIC_KEY", "TIZA_WOMPI_INTEGRITY_SECRET", "TIZA_WOMPI_EVENTS_SECRET") { if (Has $k) { Ok $k } else { Warn "$k vacio: los pagos no funcionaran en produccion" } }
if ((Has "TIZA_WOMPI_PUBLIC_KEY")) {
  $sandbox = $cfg["TIZA_WOMPI_PUBLIC_KEY"].StartsWith("pub_test_"); $apiSandbox = ($cfg["TIZA_WOMPI_API_URL"] -like "*sandbox*")
  if ($sandbox -ne $apiSandbox) { Bad "las llaves y TIZA_WOMPI_API_URL no coinciden (sandbox vs produccion)" } else { Ok "llaves y URL de Wompi coherentes" }
}

Write-Host "OAuth 2.0 / Auth0 (opcional)"
if ((Has "TIZA_OIDC_ISSUER") -and (Has "TIZA_OIDC_CLIENT_ID")) {
  Ok "emisor y Client ID definidos"
  if (-not (Has "TIZA_OIDC_CLIENT_SECRET")) { Warn "TIZA_OIDC_CLIENT_SECRET vacio (Auth0 'Regular Web Application' lo exige)" }
  if ($ComprobarAuth0) {
    try {
      $url = $cfg["TIZA_OIDC_ISSUER"].TrimEnd('/') + "/.well-known/openid-configuration"
      $d = Invoke-RestMethod -Uri $url -TimeoutSec 15
      foreach ($f in "authorization_endpoint", "token_endpoint", "jwks_uri", "issuer") { if ($d.$f) { Ok "descubrimiento: $f" } else { Bad "descubrimiento sin $f" } }
      if ($d.code_challenge_methods_supported -and ($d.code_challenge_methods_supported -contains "S256")) { Ok "el proveedor admite PKCE S256" } else { Warn "no se pudo confirmar PKCE S256" }
    } catch { Bad "no se pudo leer $url : $($_.Exception.Message)" }
  }
  Write-Host "  Recuerda registrar en Auth0: $($cfg['TIZA_PUBLIC_URL'])/api/auth/oidc/callback"
} else { Warn "Auth0 sin configurar: el boton no aparecera" }

Write-Host ""
if ($fail -eq 0) { Write-Host "Todo lo obligatorio esta listo." -ForegroundColor Green; exit 0 }
Write-Host "$fail punto(s) por corregir." -ForegroundColor Red; exit 1