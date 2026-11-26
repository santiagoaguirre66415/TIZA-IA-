<#
.SYNOPSIS
  Envía a Tiza IA un evento de Wompi firmado, igual que lo haría Wompi, para comprobar el webhook.
.DESCRIPTION
  El secreto de eventos se lee de la variable de entorno TIZA_WOMPI_EVENTS_SECRET (no como parámetro, para que no
  quede en el historial de la consola). Úsalo SOLO con secretos de sandbox: un evento APPROVED válido activa el plan.
.EXAMPLE
  $env:TIZA_WOMPI_EVENTS_SECRET = "test_events_..."
  ./scripts/wompi-webhook-smoke.ps1 -BaseUrl https://tu-dominio -Reference TIZA-xxxx -AmountCop 20000
#>
param(
    [Parameter(Mandatory)][string]$BaseUrl,
    [Parameter(Mandatory)][string]$Reference,
    [Parameter(Mandatory)][long]$AmountCop,
    [ValidateSet("APPROVED", "DECLINED", "VOIDED", "ERROR")][string]$Status = "APPROVED",
    [switch]$BadSignature
)

$secret = $env:TIZA_WOMPI_EVENTS_SECRET
if (-not $secret) { throw "Define TIZA_WOMPI_EVENTS_SECRET (secreto de eventos de SANDBOX) antes de ejecutar." }
if ($secret -notmatch "^test_") { Write-Warning "El secreto no empieza por 'test_': ¿seguro que es de sandbox? Un evento APPROVED activaría el plan de verdad." }

$timestamp = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$txId = "SMOKE-" + ([guid]::NewGuid().ToString("N").Substring(0, 12))
$cents = $AmountCop * 100

# Wompi: SHA256( valores de signature.properties en orden + timestamp + secreto de eventos )
$plain = "$txId$Status$cents$timestamp$secret"
$sha = [System.Security.Cryptography.SHA256]::Create()
$checksum = -join ($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($plain)) | ForEach-Object { $_.ToString("x2") })
if ($BadSignature) { $checksum = "0" * 64 }

$event = [ordered]@{
    event     = "transaction.updated"
    data      = @{ transaction = [ordered]@{ id = $txId; status = $Status; reference = $Reference; amount_in_cents = $cents; currency = "COP" } }
    timestamp = $timestamp
    signature = [ordered]@{ properties = @("transaction.id", "transaction.status", "transaction.amount_in_cents"); checksum = $checksum }
}
$body = $event | ConvertTo-Json -Depth 6

$url = $BaseUrl.TrimEnd("/") + "/api/pagos/wompi/webhook"
try {
    $res = Invoke-WebRequest -Uri $url -Method Post -ContentType "application/json" -Body $body -UseBasicParsing
    Write-Host "HTTP $($res.StatusCode) - evento aceptado ($Status, $Reference, $AmountCop COP)" -ForegroundColor Green
} catch {
    $code = $_.Exception.Response.StatusCode.value__
    if ($BadSignature -and $code -eq 401) { Write-Host "HTTP 401 - correcto: el servidor rechazó la firma inválida" -ForegroundColor Green }
    else { Write-Host "HTTP $code - el servidor no aceptó el evento" -ForegroundColor Red; exit 1 }
}
