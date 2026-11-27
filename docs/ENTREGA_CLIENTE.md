# Entrega al cliente: de quién es cada cuenta

Regla: **todo lo que cuesta dinero, guarda datos de personas o identifica a la empresa debe estar a nombre del cliente**,
no del desarrollador. El desarrollador trabaja con acceso delegado que el cliente puede retirar cuando quiera.

## 1. Cuentas, titular y qué se necesita
| Servicio | Titular | Qué crea el cliente | Notas |
|---|---|---|---|
| **GitHub** | Cliente | Organización o cuenta con el repositorio **privado** | El desarrollador entra como colaborador. Al entregar, el cliente queda como propietario |
| **Railway** | Cliente | Cuenta, método de pago y proyecto (app + PostgreSQL) | El desarrollador entra como miembro del proyecto. El costo lo paga el cliente |
| **Google AI (Gemini)** | Cliente | Proyecto de Google Cloud / AI Studio con facturación | Conviene el nivel de pago: el gratuito puede usar los datos para mejorar productos de Google, y aquí hay datos de menores. Confirmar condiciones vigentes |
| **Wompi** | Cliente (persona jurídica o natural con RUT) | Cuenta de comercio verificada | Pide documentos del negocio y cuenta bancaria del cliente. Los pagos llegan a **su** cuenta |
| **Auth0** | Cliente | Tenant propio y la aplicación *Regular Web Application* | Callback: `https://DOMINIO-DEL-CLIENTE/api/auth/oidc/callback` |
| **Correo (SMTP)** | Cliente | Cuenta en Brevo/Resend y verificación de **su dominio** (SPF/DKIM) | Remitente `no-reply@dominio-del-cliente` |
| **Dominio y DNS** | Cliente | El dominio comprado a su nombre | Sin esto los correos caen en spam y el HTTPS no es propio |
| **Gestor de contraseñas** | Cliente | Bóveda compartida con el responsable técnico del cliente | Aquí viven todos los secretos |

## 2. Secretos: quién los ve
- Los **genera el cliente** (o el desarrollador en una videollamada, sin guardarlos) y los pega directamente en las
  *Variables* de Railway. El desarrollador no necesita conocerlos.
- Nunca por chat, correo ni en el repositorio (`.env` está ignorado por git).
- **`TIZA_ENC_KEY` es crítica:** sin ella no se puede leer ninguna consulta guardada. Copia en la bóveda del cliente, aparte de la base de datos.
- Antes de entregar, **rotar** todo lo que el desarrollador haya usado en pruebas (claves de Wompi sandbox, Gemini, contraseña del administrador, `TIZA_JWT_SECRET`).

## 3. Datos del cliente que van en la aplicación
Hoy están como borradores con campos entre corchetes y los debe completar el cliente con su asesor legal:
- **Términos y condiciones** y **política de privacidad** (`static/terminos.html`, `static/privacidad.html`): razón social, NIT, dirección,
  correo de contacto y responsable del tratamiento de datos (Ley 1581 de 2012).
- **Marca:** logo, nombre comercial y colores si difieren de Tiza.ia (`static/img/`, `DESIGN.md`).
- **Planes y precios:** los edita el administrador en `/admin.html` (hoy Básico $20.000 y Avanzado $100.000; cupos 100 y 400).
- **Normativa de la base de conocimiento:** la carga el administrador con los PDF oficiales (ver `docs/normativa/README.md`).
- **Administrador inicial:** `TIZA_ADMIN_EMAIL` debe ser el correo del cliente, y la primera vez activa su verificación en dos pasos.

## 4. Orden recomendado
1. El cliente crea las cuentas de la tabla (1) y entrega acceso delegado al desarrollador.
2. Se completa `.env` en la bóveda y se valida con `scripts/verificar-configuracion.ps1 -EnvFile .env -ComprobarAuth0`.
3. Despliegue siguiendo `docs/DESPLIEGUE.md` (empezando con Wompi en *sandbox*).
4. Pruebas con el cliente: registro, correo de verificación, consulta con IA real, pago de prueba, recuperar contraseña.
5. Cambio a Wompi **producción** (llaves y `TIZA_WOMPI_API_URL` de producción) y revisión legal publicada.
6. Entrega: transferir la propiedad del repositorio, retirar al desarrollador de Railway/Auth0/Wompi si el cliente lo decide, y entregar `docs/` como manual.

## 5. Después de la entrega
- **Copias de seguridad** de PostgreSQL activadas y la clave de cifrado guardada aparte (`docs/DESPLIEGUE.md`, sección 5).
- **Dependabot** abre PR de actualizaciones cada semana (`.github/dependabot.yml`); alguien debe revisarlos.
- **Rotación de la clave de cifrado:** `docs/ROTACION_CLAVE.md`.
- **Administrador que pierde su 2FA y sus códigos:** se recupera por base de datos (`docs/AUTENTICACION.md`).
- Definir quién da soporte y bajo qué acuerdo (fuera del alcance del código).