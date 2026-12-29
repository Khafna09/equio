# Estado del producto

La integración local en `deploy/staging` reúne `feature/email-capture`, `feature/spending-radar-llm` y `feature/me-alcanza`. La presencia de código no implica activación, integración en develop ni autorización para producción.

| Frente | Estado | Continuación |
| --- | --- | --- |
| Presupuestos y Dashboard | Renovación, períodos, reversión de cierre, reapertura, pozo, Historial y reportes. | Validar días 29–31 y regresiones financieras. |
| [Correo](EMAIL_CAPTURE.md) | Piloto de staging, reglas locales y revisión humana. | Reenvíos repetidos, pagos programados y pruebas independientes. |
| [Radar](SPENDING_RADAR.md) | Reglas locales, preferencias, planificador y avisos internos. Jev retirado. | Comparar modelos en la sonda sintética y validar con D006 antes del piloto. |
| [¿Me alcanza?](ME_ALCANZA.md) | Propuesta sin implementación. | Validar la vista bajo Metas de ahorro y la consulta de saldos por presupuesto o categoría. |
| Detección de suscripciones | Descartada. | No confundir con la lectura de recibos de renovación. |

## Ideas pendientes de validar

Recordar nombres y categorías solo con permiso explícito, sin modificar el historial. Permitir revisar y borrar preferencias. Destacar cambios de importe sin alertas repetidas. No deducir pagos de previsiones. Mantener el registro manual y la confirmación humana. El acceso Premium y los precios no están definidos por estas pruebas.

## Integración

Consultar [despliegue](DEPLOYMENT.md) y [arquitectura](ARCHITECTURE.md). V17–V18 corresponden a presupuestos, V20–V21 a recepción de correo, V22–V24 a Radar y V25–V28 a revisión y conciliación de correo. No reutilizar el historial Flyway del piloto antiguo ni forzar versiones. Validar en base desechable antes de avanzar por PR y CI.
