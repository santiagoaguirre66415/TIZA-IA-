# Léeme primero

Tiza.ia es una plataforma de consulta jurídica con IA para rectores y directivos docentes de Colombia. Este documento dice
qué leer según quién eres, qué está listo y qué falta. Lo demás está en `docs/`.

## Si eres el docente (evaluación académica)
1. `TRAZABILIDAD.md`: cada requisito del documento (RF-01 a RF-15, RNF-01 a RNF-08) con dónde está y cómo se prueba.
2. `MENSAJE_DOCENTE.md`: la consulta pendiente sobre partir de Java en vez de Python.
3. `PRUEBAS_E2E.md`: cómo ver la aplicación funcionando en un navegador real, sin claves.
4. `postman/`: la colección del hito inicial (POST a Google AI Studio).

## Si eres el cliente (dueño del producto)
1. `ENTREGA_CLIENTE.md`: qué cuentas debes crear a tu nombre y cómo se manejan los secretos.
2. `DESPLIEGUE.md` y `scripts/verificar-configuracion.ps1`: poner la aplicación en producción.
3. `MOVILES.md`: publicar en Play Store y App Store, y las decisiones que te tocan (pagos en las apps).
4. `VALIDACION_USUARIOS.md`: cómo probarla con rectores antes de lanzarla.

## Si eres desarrollador
1. `README.md` (raíz): cómo correrla en local y todas las variables de entorno.
2. `AUTENTICACION.md`, `ROTACION_CLAVE.md`, `REVISION_SEGURIDAD.md`: seguridad.
3. `IA.md` y `OPERACION.md`: proveedores de IA, réplicas, antivirus, alertas, push y búsqueda por significado.
4. `ACCESIBILIDAD.md` y `PRUEBAS_E2E.md`: accesibilidad y pruebas.
5. `WOMPI.md`: pagos.

## Estado en una tabla
| Área | Estado |
|---|---|
| Requisitos del documento | Cumplidos; ver `TRAZABILIDAD.md` para los parciales y su porqué |
| Pruebas automáticas | Java en H2 y PostgreSQL real, y pruebas en navegador con accesibilidad |
| IA | Probada de punta a punta con Ollama local (modelo pequeño); falta probar con un modelo grande |
| Pagos (Wompi) | Probados con simulaciones; falta sandbox con llaves del cliente |
| Correo, Auth0, push, antivirus | Probados con simulaciones; necesitan las cuentas del cliente |
| Apps móviles | Android compila; iOS necesita un Mac o el CI; la publicación depende del cliente |
| Contenido legal | Términos, privacidad y normativa son borradores: requieren abogado |
| Validación con usuarios | Guía lista; falta hacerla |

## Antes de abrir al público (lista corta)
- [ ] Cuentas del cliente creadas y secretos en su bóveda (`ENTREGA_CLIENTE.md`).
- [ ] `scripts/verificar-configuracion.ps1` sin puntos pendientes.
- [ ] IA real con un modelo grande, Wompi en sandbox y correo reales, probados.
- [ ] Términos, privacidad y normativa revisados por un abogado.
- [ ] Prueba con 2 o 3 rectores (`VALIDACION_USUARIOS.md`).
- [ ] Copias de seguridad de la base y clave de cifrado guardada aparte.