# Integración de producto

Rama de trabajo: `integration/equio-next`. Una rama compartida para la base de producto y sus siguientes incrementos; no implica activar ni desplegar las funciones.

| Frente | Estado | Siguiente paso |
| --- | --- | --- |
| Presupuestos y Dashboard | Integrados: día de renovación, períodos, reversión de cierre, reapertura, pozo, Historial y reportes. | Revisar la rama antes de promoverla a `develop`. |
| Correo (Postal) | Piloto integrado y desactivado por defecto. Incluye recepción firmada, cola, clasificación inicial, extracción desde texto, borradores, aprobación, descarte y contador de correos que requieren revisión. | Probar el webhook del proveedor, lectura de correo, reenvío real y, cuando corresponda, llamada a Jev. La revisión individual de ambiguos, adjuntos y el alta autoservicio de varios buzones no están implementados. |
| Gastos hormiga | [Especificación de Radar](SPENDING_RADAR_SPEC.md) integrada; sin motor, interfaz ni planificador implementados. Plan híbrido Java + Jev; sin dependencia de Postal para analizar historial. | Calibrar reglas y agrupación con Jev, validar privacidad y falsos positivos/negativos antes de implementar y habilitar avisos. |
| «¿Me alcanza?» | Idea para decisiones personales: importe y fecha, reservas y comparación de escenarios; sin mensajería ni cotizaciones. No implementada. | Probar el flujo con decisiones reales antes de desarrollar. |
| Detección de suscripciones | Descartada. Las referencias en el inventario anterior son históricas. | Ninguno. |

## Migraciones y publicación

- La rama conserva `V17` de renovación y `V18` de reapertura. Correo introduce `V20` y `V21`. El `V19` del piloto anterior queda fuera de la rama unificada.
- El staging anterior tiene otro historial de Flyway. No apuntar esta rama a su base ni modificar `flyway_schema_history` para forzar el arranque.
- Mantener `APP_EMAIL_POSTAL_ENABLED` y `VITE_EMAIL_DRAFTS_ENABLED` sin habilitar hasta verificar el piloto con una cuenta aislada. Ver [operación de Postal](../operations/POSTAL_PILOT.md).
- Usar `.github/workflows/security-ci.yml` como referencia de verificación. La prueba PostgreSQL de correo usa datos sintéticos y no contacta Postal ni Jev.
