# Captura de correo: piloto ampliado

Alcance: captura local y revisión humana. No habilitar para público ni para avisos con información real hasta validar tratamiento, borrado y autenticidad de correo reenviado. La [propuesta completa](../architecture/EMAIL_CAPTURE_PLAN.md) sigue siendo el plan de producto, no una lista de cosas ya lanzadas.

## Estado

- Postal valida la entrega y encola por buzón. Un buzón pertenece a una única cuenta. El worker lee texto o convierte HTML a texto sin cargar recursos externos. No usa Jev ni otro servicio de IA.
- El lector local prioriza etiquetas de importe, débito, saldo y fecha; soporta los formatos principales de la muestra de Perú, fechas de recibos en inglés y portugués, y fecha sin hora. Los importes o la divisa dudosos quedan por completar. Un signo $ no se trata como USD. No se estima la hora de la operación desde la del correo.
- En Historial > Borradores de correo se revisa, edita, aprueba o descarta. El nombre editado se muestra como título del gasto importado, aun si tiene categoría. Se pide confirmar que el correo corresponde a un gasto; la firma del webhook no demuestra el origen bancario.
- Se bloquea contabilizar devoluciones y pagos de tarjeta como un gasto. Retiros, rechazos, retenciones y avisos de seguridad identificados no generan gastos. Una transferencia puede revisarse y, si el usuario confirma que fue un gasto, completarse.
- Un reintento del mismo evento no crea otro borrador. El mismo correo reenviado de nuevo tiene otro ID: se buscan gastos con mismo día e importe para que el usuario decida si vincularlo o registrar otro. No se fusionan automáticamente.
- Los errores de transporte o mensajes sin evidencia utilizable siguen como contador técnico. No se persiste el cuerpo del mensaje en Equio. Postal puede conservar el original; verificación, plazos y borrado remoto quedan pendientes.

## Configurar en staging

1. Usar una base aislada y respaldada. El backend aplica V25 después de las migraciones heredadas. No ejecutar contra una base de otro piloto cuyo historial Flyway sea incompatible.
2. Mantener el webhook firmado `email.received` en Render y reutilizar el equipo de prueba. Conservar `APP_EMAIL_POSTAL_ENABLED`, `EQUIO_POSTAL_WEBHOOK_SECRET` y `EQUIO_POSTAL_API_KEY` según [el piloto](POSTAL_PILOT.md).
3. Para un buzón, conservar `EQUIO_POSTAL_INBOX_ID` y `EQUIO_POSTAL_OWNER_ID`; añadir `EQUIO_POSTAL_INBOX_ADDRESS` con la dirección de recepción visible en Postal. El ID identifica el buzón; la dirección solo sirve para mostrarla al usuario.
4. Para varios buzones, definir `EQUIO_POSTAL_INBOX_ROUTES` como `uuid1,usuario1,direccion1;uuid2,usuario2,direccion2` con IDs reales verificados independientemente. Sustituye a la configuración de un solo buzón. No reutilizar buzones entre cuentas, ni usar un comodín. Para pausar una cuenta, el operador retira su ruta; no volverá a leerse hasta reactivarla. Para detener el envío, el usuario elimina su filtro.
5. Publicar juntos backend y frontend (el endpoint de aprobación ahora exige versión y moneda). Compilar Pages con `VITE_EMAIL_DRAFTS_ENABLED=true`. Mantener el Radar desactivado para esta prueba; no se modifica su código.
6. En Preferencias > Captura por correo, copiar la dirección asignada. En Gmail desde escritorio: añadirla en Reenvío y completar la verificación. El operador del piloto lee la confirmación en el buzón Postal dedicado y la completa con el usuario; no se maneja desde la UI de Equio. Mantener apagado el reenvío general.
7. Buscar en Gmail por remitente exacto y frase del asunto. Comprobar coincidencias y configurar «Reenviarlo a» solo para ese filtro. Mantener la copia en Gmail. Para Outlook usar una regla selectiva de redirección. Un usuario también puede reenviar manualmente un mensaje sintético sin crear una regla.

## Prueba controlada

| Prueba | Resultado |
| --- | --- |
| Correo «Compra aprobada», importe y fecha de operación escrita | Aparece para revisión con importe y hora del cuerpo, no la hora del reenvío. |
| Recibo con fecha pero sin hora | Se conserva el día; exige completar la hora para aprobar. |
| Editar nombre, elegir categoría y aprobar | Un movimiento. El nombre se muestra como título. Reintentar la aprobación no cambia el saldo otra vez. |
| Reenviar el mismo aviso con distinto ID de Postal | Se muestra una posible coincidencia; vincularla no suma nada. Si fueron operaciones distintas, confirmarlo expresamente. |
| Rechazo, OTP ficticio, cargo temporal o mensaje ajeno al filtro | No crea movimiento. Comprobar en Postal que el mensaje ajeno al filtro no se reenvió en primer lugar. |
| Segunda cuenta y segundo buzón | Cada usuario solo ve su dirección, sus borradores y posibles coincidencias. |

## Antes de pasar a usuarios reales

- Validar con muestras anonimizadas de correo original, formatos HTML, diferentes bancos y notificaciones no financieras; medir cobertura y exactitud sin usar los registros estructurados como prueba de recepción.
- Validar SPF/DKIM/DMARC y metadatos confiables bajo reenvío para marcar un origen como verificado. Por ahora toda alta nueva exige validación humana. No confiar en el campo Para ni el remitente declarado para resolver la cuenta.
- Documentar retención, borrado y accesos en Postal; resolver confirmación autoservicio sin manejo genérico de códigos ni acceso a toda la bandeja. No habilitar comodín hasta comprobar el destinatario SMTP original.
- Decidir política contable de devoluciones parciales, comisiones y movimientos de varias monedas. No aplicar ajustes automáticos. Reevaluar un modelo de IA solo si los casos etiquetados demuestran mejora sobre las reglas locales.
