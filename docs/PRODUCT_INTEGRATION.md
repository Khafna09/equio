# Estado del producto

La rama `codex/email-capture` continúa sobre el trabajo de Radar. La presencia de código no implica activación, integración en develop ni autorización para producción.

| Frente | Estado | Continuación |
| --- | --- | --- |
| Presupuestos y Dashboard | Renovación, períodos, reversión de cierre, reapertura, pozo, Historial y reportes. | Validar días 29–31 y regresiones financieras. |
| [Correo](EMAIL_CAPTURE.md) | Piloto de staging, reglas locales y revisión humana. | Reenvíos repetidos, pagos programados y pruebas independientes. |
| [Radar](SPENDING_RADAR_SPEC.md) | Motor, preferencias, vista local, planificador y avisos internos. Trabajo pausado; Jev no es la solución elegida. | Conservar [validación](SPENDING_RADAR_VALIDATION_HISTORY.md); reabrir con datos reservados nuevos. |
| ¿Me alcanza? | Idea, sin implementación. | Comparar saldo disponible y reservas antes de una decisión personal, con importe y fecha opcional. No generar mensajes a clientes ni presupuestos de negocio. |
| Detección de suscripciones | Descartada. | No confundir con la lectura de recibos de renovación. |

## Ideas pendientes de validar

Recordar nombres y categorías solo con permiso explícito, sin modificar el historial. Permitir revisar y borrar preferencias. Destacar cambios de importe sin alertas repetidas. No deducir pagos de previsiones. Mantener el registro manual y la confirmación humana. El acceso Premium y los precios no están definidos por estas pruebas.

## Integración

Consultar [despliegue](DEPLOYMENT.md) y [arquitectura](ARCHITECTURE.md). V17–V18 corresponden a presupuestos, V20–V21 a recepción de correo, V22–V24 a Radar y V25–V28 a revisión y conciliación de correo. No reutilizar el historial Flyway del piloto antiguo ni forzar versiones. Validar en base desechable antes de avanzar por PR y CI.
