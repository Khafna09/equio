# Captura de gastos por correo: estado y continuidad

**Estado:** piloto en staging. Desarrollo en `feature/email-capture`, integración en `deploy/staging`. El último lote de pruebas reales documentado corresponde a `4e66e09`, Flyway V28. No es una autorización para producción. La captura usa reglas deterministas, sin Jev. El [Radar](SPENDING_RADAR.md) se evalúa por separado.

## Qué funciona

1. Postal recibe el reenvío y notifica `email.received`. El backend verifica la firma y la ruta del buzón, encola por cuenta y entrega, y recupera el mensaje por API. El worker reintenta fallos transitorios. Un evento repetido no crea otro borrador.
2. `EmailBody` prefiere texto y convierte HTML sin cargar recursos externos. Limita el tamaño y separa cabeceras de reenvío. Equio no guarda el cuerpo; Postal puede conservar el original.
3. `EmailCandidateService` aplica vetos de seguridad y estado. `EmailTextTriage` clasifica; `BankEmailEvidence` extrae comercio, importe, divisa, fecha y hora. No usar la fecha del correo como fecha de compra. Un signo $ aislado es una pista, nunca una divisa confirmada.
4. En Historial > Borradores de correo se revisa, edita o descarta. El nombre editado se conserva como título. La aprobación exige confirmación humana y los campos obligatorios; se controla la versión y se evita contabilizar dos veces la misma aprobación. La firma de Postal no autentica al banco.
5. `ExpenseDraftService` y `EmailDuplicateEvidence` comparan borradores y movimientos. Se sugieren coincidencias, no se fusionan automáticamente. Un recibo con varios candidatos no debe elegir uno. Las devoluciones no se registran como gastos. Las transferencias requieren confirmar el propósito.

## Evolución y resultados

| Cambio | Evidencia |
| --- | --- |
| Identificación y conciliación | Recibos comerciales, avisos bancarios, importes desglosados y sugerencias con divisa sin confirmar. Postal/POSTALMAIL y Anthropic/BCP son regresiones conocidas, no una muestra independiente. |
| `4d73c70` | Reconciliación de total, importe, cargos y mora; reloj de 12 horas con puntos y espacios. Cálidda (S/ 57,20, 13:36) y PLUZ (S/ 173,50, 13:37) corregidos en los borradores originales. Tres compras adicionales correctas. |
| `4e66e09` | Una devolución explícita prevalece sobre la descripción de la retención original, sin anular el filtro de seguridad. Una constancia bancaria con total y sin señales contradictorias aporta evidencia de pago. 130 pruebas del módulo superadas. |

| Lote | Resultado observado |
| --- | --- |
| Anterior, real | 20/23 (87,0 %): 14 extractos y 9 reenvíos localizados. Ocho originales no localizados, fuera del denominador. Fallaron dos devoluciones y el estado de Bitel. |
| Anterior, simulado | 12/12 por extracción y encaminamiento; 11/12 si se exige reconocer el pago ejecutado. Taller Nube quedó ambiguo, aunque se sugirió correctamente el par. Mercado Vela mostró ambos candidatos. |
| EQ-R8 y Bitel, real | 7/7 en clasificación y campos comprobables. Tres retenciones ignoradas y tres devoluciones a revisión (dos de Google y una de Discord). Bitel S/ 27,95 a las 05:59 ya no aparece ambiguo. |
| EQ-R8, simulado | 3/4 con criterio estricto: dos pagos correctamente interpretados, una factura ignorada y un pago programado que generó revisión ambigua. |

En la última comprobación hubo 11 entregas, 7 borradores pendientes y 4 ignorados, sin movimientos aprobados. El 10/11 (90,9 %) describe solo ese lote. Se repitieron casos conocidos: no extrapolar a otros bancos ni recalcular el lote anterior como si se hubiera repetido entero. No hay una estimación fiable de precisión de duplicados reales. Bitel produjo dos borradores para el mismo pago, un fallo separado de la clasificación.

## Próxima iteración

1. **Pagos programados:** ignorar instrucciones futuras sin ejecución. Probar programación, cancelación, ejecución posterior, confirmaciones mixtas y vencimientos. No confundir una fecha futura de renovación con el cargo actual.
2. **Reenvíos:** detectar el mismo documento con otro ID de Postal. Comparar referencias fiables por cuenta y origen, sin conservar identificadores en claro. No deduplicar solo por comercio, importe y hora: las dos devoluciones de Google coinciden en esos campos y son distintas. Conservar ediciones, descartes y decisiones anteriores.
3. **Evaluación:** etiquetar antes de ejecutar; separar originales, extractos y simulaciones. Reservar bancos y familias de formato inéditos. Medir cobertura, falsos positivos, exactitud por campo, abstenciones y precisión/recall de pares. Contar entregas faltantes aparte. Priorizar facturas pendientes reales frente a constancias, cargos próximos de igual importe y avisos de otros bancos.
4. **Adjuntos:** PDF y comprobantes sin texto aún no se interpretan. Evaluar límites, seguridad y privacidad antes de habilitarlos. No usar IA sin una mejora medida sobre casos reservados.

## Operación del piloto

Usar una base aislada, un equipo Postal dedicado y mensajes sintéticos o redactados. Verificar historial Flyway hasta V28 y RLS antes del arranque. No reutilizar una base antigua con V18/V19 incompatibles. En Render configurar `EQUIO_POSTAL_API_KEY` (acceso completo del equipo de prueba), `EQUIO_POSTAL_WEBHOOK_SECRET` y `APP_EMAIL_POSTAL_ENABLED=true` solo al terminar la configuración. Nunca publicar credenciales en Pages. Registrar solo `email.received` en la URL directa de Render `/api/v1/webhooks/postal`; comprobar rechazo de solicitudes sin firma. No hace falta dominio propio para recibir en el buzón de Postal.

1. Para un buzón, conservar `EQUIO_POSTAL_INBOX_ID` y `EQUIO_POSTAL_OWNER_ID`; añadir `EQUIO_POSTAL_INBOX_ADDRESS` con la dirección de recepción visible en Postal. El ID identifica el buzón; la dirección solo sirve para mostrarla al usuario.
2. Para varios buzones, definir `EQUIO_POSTAL_INBOX_ROUTES` como `uuid1,usuario1,direccion1;uuid2,usuario2,direccion2` con IDs reales verificados independientemente. Sustituye a la configuración de un solo buzón. No reutilizar buzones entre cuentas, ni usar un comodín. Para pausar una cuenta, el operador retira su ruta; no volverá a leerse hasta reactivarla. Para detener el envío, el usuario elimina su filtro.
3. Publicar juntos backend y frontend (el endpoint de aprobación ahora exige versión y moneda). Compilar Pages con `VITE_EMAIL_DRAFTS_ENABLED=true`. Mantener el Radar desactivado para esta prueba; no se modifica su código.
4. En Preferencias > Captura por correo, copiar la dirección asignada. En Gmail desde escritorio: añadirla en Reenvío y completar la verificación. El operador del piloto lee la confirmación en el buzón Postal dedicado y la completa con el usuario; no se maneja desde la UI de Equio. Mantener apagado el reenvío general.
5. Buscar en Gmail por remitente exacto y frase del asunto. Comprobar coincidencias y configurar «Reenviarlo a» solo para ese filtro. Mantener la copia en Gmail. Para Outlook usar una regla selectiva de redirección. Un usuario también puede reenviar manualmente un mensaje sintético sin crear una regla.

En Pages utilizar el [proxy del mismo origen](DEPLOYMENT.md) y comprobar que la sesión persiste al recargar. Para detener el piloto, pausar el webhook y desactivar la variable del backend. Nunca reenviar códigos de seguridad, contraseñas ni datos completos de tarjetas.

## Verificación

Desde `backend`, ejecutar `./mvnw.cmd "-Dtest=com.equio.backend.emailintake.**.*Test" test`. Consultar el [corpus sintético](EMAIL_FIXTURES.md). Para pruebas PostgreSQL usar una base desechable, nunca la del piloto. Comparar la entrega en Postal con `postal_email_deliveries` y el borrador en `email_expense_drafts` bajo el contexto de la cuenta. Revisar estado, motivo, datos y ausencia de movimiento. No aprobar durante una auditoría. Probar aprobación e idempotencia solo en integración aislada.

## Antes de abrir el piloto al público

- Validar con muestras anonimizadas de correo original, formatos HTML, diferentes bancos y notificaciones no financieras; medir cobertura y exactitud sin usar los registros estructurados como prueba de recepción.
- Validar SPF/DKIM/DMARC y metadatos confiables bajo reenvío para marcar un origen como verificado. Por ahora toda alta nueva exige validación humana. No confiar en el campo Para ni el remitente declarado para resolver la cuenta.
- Documentar retención, borrado y accesos en Postal; resolver confirmación autoservicio sin manejo genérico de códigos ni acceso a toda la bandeja. No habilitar comodín hasta comprobar el destinatario SMTP original.
- Decidir política contable de devoluciones parciales, comisiones y movimientos de varias monedas. No aplicar ajustes automáticos. Reevaluar un modelo de IA solo si los casos etiquetados demuestran mejora sobre las reglas locales.
