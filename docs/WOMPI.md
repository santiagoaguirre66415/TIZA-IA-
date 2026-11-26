# Probar Wompi en sandbox (paso a paso)

Todo el código de pagos ya está hecho y probado con simulaciones. Falta comprobarlo contra Wompi real; eso requiere
**tu cuenta y tus llaves**, así que estos pasos los haces tú. Los datos de prueba exactos están en la documentación
oficial de Wompi (docs.wompi.co, sección "Datos de prueba en sandbox"); no los copio aquí para no desactualizarlos.

## 1. Llaves de sandbox
En el panel de comercios de Wompi, modo **pruebas**, sección *Desarrolladores*, copia:

| Wompi | Variable de Tiza IA |
|---|---|
| Llave pública (`pub_test_...`) | `TIZA_WOMPI_PUBLIC_KEY` |
| Secreto de integridad (`test_integrity_...`) | `TIZA_WOMPI_INTEGRITY_SECRET` |
| Secreto de eventos (`test_events_...`) | `TIZA_WOMPI_EVENTS_SECRET` |

Además `TIZA_WOMPI_API_URL=https://sandbox.wompi.co/v1`. La llave privada **no** se usa. Nunca subas estos valores a git.

## 2. Una URL pública para el webhook
Wompi necesita llamar a tu servidor, así que `localhost` no sirve. Tienes dos caminos:

- **Recomendado:** despliega primero en Railway (ver `DESPLIEGUE.md`) y prueba allí.
- **En tu equipo:** abre un túnel HTTPS (por ejemplo `cloudflared tunnel --url http://localhost:8080` o ngrok) y usa esa URL en
  `TIZA_PUBLIC_URL`. Mientras Wompi esté configurado, la pasarela simulada queda desactivada a propósito.

## 3. Registrar la URL de eventos
En Wompi (sandbox) → *Desarrolladores* → URL de eventos, escribe:

```
https://TU-DOMINIO/api/pagos/wompi/webhook
```

## 4. Prueba de punta a punta
1. Regístrate en Tiza IA con un correo real y **verifica el correo** (sin eso no se puede contratar).
2. Elige un plan: te lleva al checkout de Wompi. Paga con los datos de prueba de la documentación (aprobada y también declinada).
3. Al volver a la app deberías ver "¡Pago confirmado!" y el plan activo con su cupo.
4. En `/cuenta.html` el pago aparece como *Pagado* (o *Rechazado* si usaste una tarjeta declinada).
5. Cierra la pestaña **antes** de volver a Tiza IA en otra prueba: el plan debe activarse igual por el webhook.

## 5. Comprobar solo el webhook (sin pagar)
`scripts/wompi-webhook-smoke.ps1` envía un evento firmado como lo haría Wompi. Usa **solo secretos de sandbox**:

```powershell
$env:TIZA_WOMPI_EVENTS_SECRET = "test_events_..."
./scripts/wompi-webhook-smoke.ps1 -BaseUrl https://TU-DOMINIO -Reference TIZA-... -AmountCop 20000
./scripts/wompi-webhook-smoke.ps1 -BaseUrl https://TU-DOMINIO -Reference TIZA-... -AmountCop 20000 -BadSignature   # debe dar 401
```

La referencia (`TIZA-...`) aparece en *Historial de pagos* de `/cuenta.html` tras iniciar un checkout.

## 6. Qué comprueba el servidor (por si algo no se activa)
- La firma del evento (SHA-256 con tu secreto de eventos): si el secreto está mal, responde 401.
- El monto y la moneda coinciden con lo registrado al iniciar el checkout (si cambiaste el precio del plan mientras tanto, vale el anterior).
- El pago pertenece al usuario y no se acredita dos veces.
- Revisa la bitácora en `/admin.html`: `PAYMENT_APPROVED`, `PAYMENT_MISMATCH`, etc.

## 7. Pasar a producción
Cambia a las llaves `pub_prod_...`, `prod_integrity_...`, `prod_events_...`, `TIZA_WOMPI_API_URL=https://production.wompi.co/v1`
y registra la URL de eventos también en el modo producción de Wompi (es independiente de la de sandbox).
