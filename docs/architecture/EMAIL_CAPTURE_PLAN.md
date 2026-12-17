# Captura de gastos por correo: plan de producto e implementación

17/12/2026 · Propuesta, no despliegue. Referencia: piloto `integration/equio-next` (f0fb5f5) y revisión local `feature/spending-radar` (7877fe4). [Operación del piloto](../operations/POSTAL_PILOT.md).

La subrama `codex/email-capture` continúa con un piloto local sin Jev. El avance, las decisiones que cambiaron y los requisitos para probar con Postal están en [Piloto ampliado](../operations/EMAIL_CAPTURE_BETA.md).

**Objetivo:** de una notificación elegida por el usuario a un movimiento exacto, editable y aprobado una sola vez. Un correo es evidencia de un evento, no una orden de contabilizar. Varios correos pueden describir el mismo movimiento. Un hilo puede contener varios eventos.

**Decisión:** empezar por alertas del banco, no por todas las tiendas. Reenvío selectivo sin permisos de lectura de la bandeja, extracción local verificable, Jev para resolver ambigüedades y ordenar candidatos, revisión humana para registrar. Sin servicio de embeddings, reranker externo, OCR ni aprobación automática en la primera versión. Es un frente independiente del Radar; no detectar suscripciones.

## 1. Qué tenemos y qué falta

| Área | Implementado en el piloto | Brecha |
| --- | --- | --- |
| Entrada | Postal firma `email.received`; controlador valida firma y buzón, cola PostgreSQL con reintentos, worker consulta el mensaje por ID y comprueba IDs. | Un solo buzón asociado a un propietario en variables de entorno. No hay alta individual ni comprobación de que el banco originase el mensaje. |
| Lectura | Asunto y texto plano; ignora `otp_token`. Límites: 256 KiB de respuesta, 8192 caracteres de texto y 512 de asunto. | Falta HTML seguro, reenvíos, separar partes de un hilo, distinguir remitente, banco y comercio, y explicar mensajes incompletos. |
| Decisión | Reglas locales y Jev opcional. Las compras claras pueden no invocarlo. El modelo recibe cuatro indicadores, no el correo. | No distingue dos correos con las mismas señales y significados distintos. No ordena importes, comercios ni categorías. |
| Campos | Un importe positivo distinto y una fecha/hora distinta. La descripción se envía como `null`. | No resuelve importes con roles diferentes, fechas en palabras, hora ausente ni concepto. |
| Bandeja | Historial: lista hasta 100 pendientes, contador de revisión, aprobar y descartar. | No hay edición previa, paginación ni resolución individual de ambiguos. La cola no conserva campos ni causa suficiente para reconstruirlos. |
| Registro | Aprobación transaccional con aislamiento por usuario, validación, bloqueo y retorno del movimiento si ya se aprobó. Solo moneda del perfil. | Falta validar el recorrido real, gestionar monedas distintas y reconocer reenvíos nuevos, recibos y movimientos manuales del mismo gasto. |

El usuario confirmó que apareció un borrador con acciones. No equivale a comprobar que se aprobó, que se llamó a Jev ni que el reenvío automático funciona.

## 2. Evidencia: 136 registros estructurados

125 BCP, 9 Google Play, 1 Postal y 1 TypeSafe AI. La muestra ya fue seleccionada y transformada. No contiene los originales MIME, asuntos, direcciones de envío, autenticación ni una muestra representativa de correo ordinario. No permite medir precisión real, validar filtros del banco ni saber qué campos se perdieron en la transformación. No entrenar ni subir estos datos al proveedor.

| Casos mutuamente excluyentes | n | Tratamiento esperado, sujeto a comprobar el original |
| --- | ---: | --- |
| Consumos de débito sin prefijo PLIN ni marca temporal | 79 | Candidatos, no 79 gastos netos. Confirmar estado, conciliar devoluciones y duplicados. |
| Consumos de débito con descriptor PLIN | 12 | Posible pago a una persona o negocio. Preguntar finalidad; no inferir compra de un nombre. |
| Consumos con autorización temporal | 3 | No contabilizar; asociar con liberación o cargo definitivo. |
| Transferencias a terceros | 12 | Preguntar si fue compra, transferencia, préstamo, devolución u otro. Ocho incluyen cambio. |
| Yapeo | 1 | Igual que PLIN: el canal no determina la finalidad. |
| Compras rechazadas | 11 | No registrar, incluso con importe positivo (4); los otros 7 son cero. |
| Devoluciones | 4 | Buscar cargo original y distinguir liberación, devolución parcial o total. Nunca otro gasto. |
| Retiros | 3 | Cambio a efectivo, no consumo. Si existe comisión explícita tratarla por separado. |
| Recibos de pedido o servicio | 11 | Distinguir pagado de facturado. Buscar cargo coincidente antes de sugerir alta. |

**Controles útiles para desarrollo:**

- 94 consumos = 79 + 12 + 3. En toda la muestra hay 25 casos de finalidad potencialmente ambigua (12 PLIN + 12 transferencias + 1 Yape); no son 25 gastos confirmados.
- Fechas: 124 en español con mes escrito y AM/PM, 9 con mes abreviado, segundos y GMT-5, 1 numérica con hora y 2 solo con fecha (portugués e inglés). Solo la numérica encaja directamente en el patrón de fecha del piloto. Es compatibilidad de formato, no una tasa de acierto.
- Moneda: 126 con S/, 9 con $ y 1 con US$. Un signo $ aislado no determina la divisa. En los 8 casos de cambio, dividir el total en soles por la tasa y redondear a dos decimales reproduce el importe mostrado. La operación inversa puede diferir por redondeo. Usar el débito explícito, no reconstruirlo.
- 125 referencias presentes; las 11 ausentes corresponden a rechazos. Cuatro pares comparten fuente, referencia, medio, importe y descriptor entre cargo y devolución. Tres son autorizaciones temporales; el otro no lleva esa marca. Hay dos autorizaciones de igual importe en el mismo minuto con referencias distintas. No deduplicar solo por texto, fecha y monto ni descartar una devolución por repetir referencia.
- El campo combinado comercio/destinatario tiene valor en todos los registros; puede ser una persona, intermediario, cajero o producto. No certifica qué se compró. Falta probar casos realmente sin comercio, sin monto y sin fecha.

## 3. Experiencia de conexión y reenvío

### Flujo recomendado: Gmail web primero

1. **Preferencias > Captura por correo > Conectar**. Explicar qué se reenvía, dónde se procesa y cómo detenerlo. Ofrecer «Reenviar uno» y «Configurar automáticamente con filtros». La segunda opción es un asistente, no acceso completo a Gmail.
2. Elegir Gmail, Outlook u otro. Elegir **un emisor** con alertas de compras, no todas las tarjetas ni todos los comercios. Proponer una plantilla por remitente y tipo de aviso. Si no existe, partir de un correo conocido con «Filtrar mensajes similares». Permitir introducir remitente y fragmento de asunto sin entregar la bandeja ni el cuerpo.
3. Equio asigna una dirección privada revocable. En Gmail web: Configuración > Ver todos los ajustes > Reenvío y correo POP/IMAP > Añadir una dirección de reenvío. Pegar la dirección. **Mantener desactivado el reenvío general**.
4. Gmail envía la verificación al destino. En el piloto, el operador de la cuenta de prueba verifica manualmente con Postal. En autoservicio, vincular primero la dirección Gmail demostrada al usuario autenticado y abrir una sesión corta para esa solicitud. Validar destino, autenticidad, proveedor y cuenta de origen. Solo entonces facilitar el paso de confirmación al titular, con acción explícita y uso único. Nunca seguir enlaces recibidos automáticamente ni revelar códigos de otras cuentas. Si no se puede verificar la relación, bloquear. Esto es un flujo de configuración separado, nunca un borrador ni una excepción general para OTP.
5. Buscar con el filtro propuesto y revisar en Gmail una muestra de coincidencias. Combinar remitente exacto y asunto específico; eliminar coincidencias con alertas de acceso, claves, publicidad y estados de cuenta. Si la regla no separa bien los mensajes, seguir en manual. Una exclusión por palabras no garantiza privacidad.
6. En opciones de búsqueda > Crear filtro > Reenviarlo a > dirección verificada > Crear filtro. No borrar, archivar ni marcar como leído. Solo se reenvían automáticamente coincidencias nuevas. Para un correo anterior, reenviarlo manualmente una vez.
7. Equio muestra «Esperando primer aviso», «Recibido» o el motivo de fallo, con opción de probar. El usuario comprueba en Historial que solo entra lo elegido. No pedir una compra real como requisito.
8. **Pausar** en Equio bloquea el procesamiento, no detiene lo que Gmail envía a Postal. **Desconectar** indica cómo borrar el filtro y la dirección en Gmail, revoca la ruta en Equio y aplica la política de borrado. Verificar que ya no llega correo.

Ejemplo de **búsqueda de prueba**, no de remitente real. Sustituir dirección y frases por las observadas en la bandeja. No activar con datos inventados.

```text
from:avisos@banco.example {subject:"consumo con tarjeta" subject:"compra aprobada" subject:"devolución"} -subject:"código" -subject:"promoción"
```

No agrupar emisores y asuntos indiscriminadamente. Si las devoluciones o anulaciones llegan desde otra dirección, ofrecer una segunda regla relacionada. Una nueva tarjeta del mismo banco queda cubierta solo si coincide con la regla. Un servicio nuevo queda cubierto si el banco envía una alerta que coincide; para obtener su recibo detallado se añade la fuente voluntariamente. Un banco nuevo se añade una vez. **Equio no puede descubrir un mensaje que nunca recibió.**

### Alternativas y decisión de infraestructura

| Alternativa | Ventaja | Límite / decisión |
| --- | --- | --- |
| Reenvío manual | Sin conexión permanente, útil en móvil o con emisor desconocido. | Más trabajo, puede perder metadatos. Mantener siempre. |
| Filtros Gmail / reglas Outlook | Sin permisos para leer la bandeja. | Configuración inicial en web. En Outlook: Configuración > Correo > Reglas > Agregar regla > condiciones de remitente y asunto > Redirigir a. Validar que la organización permita salida externa. |
| Gmail API solo para filtros | Tras verificar destino, permitir crear/eliminar filtros con consentimiento. | No resuelve por sí sola el alta del destino en Gmail personal. Revisar permisos, verificación y revocación antes de invertir. |
| Gmail/Graph con lectura del buzón | Descubrimiento e importación histórica. | Mayor alcance y coste de cumplimiento; ni solicitarlo ni reenviar todo en v1. |
| Buzón Postal generado por usuario | Asignación segura mediante identidad del buzón, sin dominio propio para el piloto. | Límite de buzones por plan; comprobar cuota real del equipo antes de ampliar. |
| Subdominio propio y buzón comodín | Una dirección aleatoria por usuario, sin un buzón físico por persona. | Solo si se obtiene de manera fiable el destinatario SMTP de entrega. No asumir alias con `+` en Postal ni que el encabezado Para sea ese destino. |
| Cloudflare Email Worker | Expone destinatario del sobre SMTP; posible alternativa a Postal para entrada a escala. | Requiere dominio, adaptar recepción MIME y autenticar la entrega al backend. Evaluar solo si Postal no resuelve el enrutamiento. |

**Condición antes de escalar:** preguntar a Postal si entrega el `RCPT TO` original, en qué campo confiable, por destinatario y bajo reenvío automático, CCO y múltiples alias en un mismo buzón. Probarlo con dos cuentas. El webhook documenta `to/cc` como cabeceras, no como el sobre. Mientras no esté demostrado, usar buzones separados con asignación 1:1. No asignar por remitente, por texto reenviado ni por nombre del banco.

## 4. Procesamiento y responsabilidades de Jev

1. **Recepción:** verificar firma y antigüedad sobre el cuerpo original; validar buzón, ruta activa y usuario por datos del proveedor. Encolar idempotentemente y responder sin esperar a Jev. Revalidar la ruta antes de procesar. La firma de Postal prueba la entrega del proveedor, no que el banco autorizó un pago.
2. **Privacidad y origen:** separar la verificación de reenvío del correo financiero. Descartar OTP, claves, enlaces de acceso y mensajes de seguridad antes de llamar a IA. Evaluar señales de autenticación confiables cuando estén disponibles; no confiar en cabeceras citadas dentro del cuerpo. Un origen dudoso no produce un borrador listo. Evitar que un tercero pueda inundar la cuenta: ruta revocable, límites por usuario y fuente, cuarentena y bloqueo.
3. **Normalización en Java:** texto plano o HTML convertido a texto preservando filas, etiquetas y valores; no cargar imágenes, enlaces ni adjuntos. Separar el bloque reenviado del texto del usuario, pies, publicidad e historial citado sin perder la operación. Si hay varios eventos, aislar bloques o pasar a revisión, sin mezclar campos. En v1 no procesar PDF, imágenes ni adjuntos cifrados.
4. **Extracción local:** producir candidatos por campo con identificador efímero, ubicación final en el bloque, etiqueta, valor tipado, origen y validaciones. Combinar patrones generales con adaptadores por plantilla e idioma. Banco desconocido: ruta genérica conservadora, sin regla manual obligatoria para cada banco. Evitar un diccionario mundial de comercios.
5. **Clasificación:** aplicar primero exclusiones inequívocas. Para ambiguos enviar a Jev únicamente etiquetas y fragmentos mínimos redactados. Separar clase, estado y dirección. Si falta evidencia, permitir «desconocido». Nunca transformar una factura por pagar en gasto por contener un importe.
6. **Reordenamiento de candidatos:** generar lista corta local por campo; preferir relación etiqueta-valor, mismo bloque, estado y consistencia de moneda. Jev selecciona entre identificadores existentes, incluida la opción «ninguno». Si solo hay un candidato sin etiqueta ni prueba de cargo, no gana por descarte.
7. **Validación local:** comprobar que cada ID pertenece al campo y al evento, evidencias, formatos, redondeo, dirección y coherencia. Un veto explícito o contradicción domina al modelo. Resolver duplicados y devoluciones antes de decidir. Ninguna salida de IA escribe en el historial.
8. **Revisión humana:** listo, por completar, posible coincidencia o no registrable. Registrar el motivo y versiones del analizador y modelo sin conservar el cuerpo como log. Solo la aprobación crea un gasto.

### Contrato de extracción

| Dato | Regla | Si falta o hay conflicto |
| --- | --- | --- |
| Fuente, emisor, canal | Diferenciar proveedor receptor (Postal), banco, comercio, aplicación de pago y tipo de medio. Postal también puede ser un comercio. | Fuente desconocida; no atribuir por logotipo o texto libre. |
| Clase | Compra, recibo, transferencia, pago P2P, retiro, comisión, devolución, pago de tarjeta, informativo u otro. | Revisión de tipo. Un recibo puede respaldar una compra existente. |
| Estado y dirección | Confirmado, pendiente, retenido, rechazado, revertido o incierto; salida, entrada, interno o desconocido. | No listo si falta confirmación de salida o hay indicios de devolución. |
| Importe y moneda | Decimal exacto. Identificar cargo efectivo, importe original, subtotal, descuento, comisión, impuesto, saldo, límite y tasa como roles distintos. Usar ISO 4217 y formato local; no sumar conceptos ya incluidos. | Si solo aparece $, se requiere país/plantilla y evidencia inequívoca o confirmación. Sin importe correcto no aprobar. |
| Cambio | Guardar importe original y débito real con sus monedas y tipo de cambio explícito. Validar orientación y precisión. | Si no existe equivalente en moneda del perfil, bloquear aprobación actual; permitir en futuro confirmar débito real sin sustituir silenciosamente el original. |
| Fecha y hora | Prioridad: operación explícita > fecha explícita sin hora > fecha original del mensaje como sugerencia > recepción como última referencia. Separar emisión, recepción y operación. Aceptar meses locales, setiembre/septiembre, AM/PM, segundos y zonas. | No sustituir silenciosamente por hora del reenvío. Mostrar «Hora no indicada»; pedir la hora para aprobar mientras el contrato requiera fecha-hora. Si se admite solo fecha, adaptar también movimientos, orden e informes. Para fecha estimada exigir confirmación. |
| Comercio y destinatario | Separar procesador de comercio, persona de negocio y producto de vendedor. Conservar solo el descriptor permitido para corregir. | Nombre editable «Compra con tarjeta» o «Pago por confirmar». No inventar producto, negocio ni finalidad. |
| Nombre y categoría | Si hay alias confirmado por ese usuario, preferirlo; si no, descriptor limpio. Solo sugerir entre categorías válidas del usuario y «Sin categoría». | Se puede aprobar sin categoría. No inferir una compra de comida solo por haberse realizado en un supermercado. |
| Referencia y medio | Preservar ceros iniciales; para conciliación usar huella con clave por usuario y emisor. Medio enmascarado solo si aporta valor. | No recopilar números completos, PIN, CVV, claves, códigos de acceso ni nombres privados innecesarios. |
| Evidencia | Por campo: origen, rol, certeza, validación, indicador de edición y motivo de incertidumbre. | Mostrar al usuario por qué se pide completar. No incluir cuerpos en telemetría. |

### Jev: decisiones cerradas, no transcripción libre

Usar `Choice` de TypeSafe para resolver opciones. El estado actual envía indicadores de compra, dinero, confirmación y duda. Ampliar con relaciones y etiquetas ya depuradas, no con correos crudos. No enviar nombres de personas, importes exactos, identificadores, datos de tarjeta ni texto arbitrario del usuario. Si no se puede redactar con seguridad, revisión local.

Ejemplo ficticio de representación lógica (no es el cuerpo HTTP):

```json
{
  "block": "B1",
  "signals": ["compra completada", "salida", "tarjeta"],
  "money": [
    {"id":"A","label":"importe de compra","currency":"USD"},
    {"id":"B","label":"total debitado","currency":"PEN"},
    {"id":"C","label":"saldo disponible","currency":"PEN"}
  ],
  "dates": [{"id":"D","label":"fecha de operacion"},{"id":"E","label":"emision"}],
  "choices": {"kind":"purchase","status":"confirmed","debit":"B","original":"A","occurred":"D"}
}
```

`choices` ilustra la respuesta esperada y **no** se envía como evidencia. Java recupera los valores de B, A y D. Una fecha o monto inventado, ID ajeno, «ninguno» o respuesta inválida no se persiste como hecho. La categoría es una decisión separada: usar primero reglas personales; si no hay señal segura y no sensible, no consultarla.

- Primer pase: clase, estado y dirección cuando las reglas no resuelven; varias preguntas cerradas sobre la misma evidencia cuando corresponda.
- Segundo pase opcional: solo si elegir entre dos candidatos válidos cambia el débito, moneda, fecha o posible duplicado, y existe evidencia adicional. No repetir la misma pregunta hasta lograr un «sí». Si hay desacuerdo, revisión. Nunca deshacer un rechazo explícito.
- Punto de partida para la clasificación existente: probabilidad ≥ 0,90 y confianza ≥ 0,80, no precisión medida. Evaluar también diferencia entre primera y segunda opción; calibrar por tarea sobre ejemplos etiquetados antes de aplicar umbrales a campos nuevos. No heredar presupuesto ni umbrales del Radar.
- Presupuesto propio por usuario y global. Evitar llamadas por reintentos idénticos. Medir llamadas, tokens reales de entrada y salida, latencia y aciertos adicionales. Ante indisponibilidad, cuota agotada o respuesta corrupta, conservar la revisión manual.

## 5. Bandeja y conciliación

**Historial > Borradores de correo** muestra contadores y listas de «Listos», «Por completar» y «Posibles duplicados». Incidencias técnicas aparte. Los descartes automáticos no generan notificaciones de gastos. No mostrar al usuario términos de modelo ni puntuaciones como garantías.

- **Listo:** nombre editable, monto y moneda, fecha/hora con origen, categoría opcional, fuente y medio seguro. «Aprobar», «Editar» y «Descartar». Al editar: «Guardar borrador», «Guardar y aprobar» o «Cancelar». Nunca perder el trabajo por el refresco de 15 segundos.
- **Por completar:** mostrar el problema concreto y solicitar solo lo necesario. Ejemplo: «¿Fue un gasto?» con «Sí, completar», «Transferencia» y «No registrar». Un pago a una persona puede ser una compra o no. No crear transferencias contables si ese tipo no está soportado.
- **Posible duplicado:** comparar con borrador o movimiento previo. «Es el mismo» vincula sin sumar; «Son distintos» conserva ambos; «Revisar después» no escribe. No sustituir un nombre editado por datos del recibo sin permiso.
- **Después de aprobar:** enlace al movimiento creado, actualización de saldo, presupuesto e historial. Editar en Historial modifica ese movimiento, no crea otro. El descarte no altera el saldo. Ofrecer «Recordar este nombre para este comercio» solo con permiso y clave estable, nunca global para todas las operaciones de una pasarela o persona.

**Nombre visible:** el historial actual prioriza categoría sobre descripción. Para que el nombre editado sobreviva, usar inicialmente `description` (máximo 150 caracteres) como concepto y mostrarlo como título en movimientos importados; categoría como dato secundario. No modificar la presentación de los manuales sin decisión de producto. Si se necesita además una nota independiente, separar campos mediante migración. Mantener descriptor original depurado y corrección separados.

**Cuatro controles distintos:**

1. Entrega: mismo usuario, buzón y mensaje de Postal → no reejecutar. No depender solo del ID del webhook.
2. Evento: mismo usuario, emisor, referencia fiable, clase/estado, importe y moneda compatibles → vincular evidencia del reenvío. Ante conflicto o referencia reutilizable, revisar. Un cargo y su reversión son eventos diferentes.
3. Operación: banco y comercio, o registro manual y aviso, pueden no compartir referencia. Comparar importe, moneda, tiempo, descriptor y medio. Si solo coinciden monto y día, no fusionar ni eliminar. Si existe una posibilidad razonable, preguntar. Probar ambos órdenes de llegada.
4. Resolución: transacción atómica, bloqueo y versión del borrador. Repetir la misma aprobación devuelve el mismo movimiento. Ediciones concurrentes, aprobaciones incompatibles y descartes enfrentados deben mostrar conflicto y recargar. Antes de insertar, volver a comprobar coincidencias.

Para una devolución recibida antes de aprobar, mostrar el cargo vinculado y lo devuelto; una liberación de retención no es gasto ni ingreso. Si el cargo ya se aprobó, proponer ajuste explícito y trazable, sin borrar movimientos ni modificar saldos automáticamente. No habilitar contabilidad de reembolsos hasta definir parciales, suma máxima, comisiones, moneda y periodos cerrados.

## 6. Lista de trabajo ordenada

Las casillas son trabajo pendiente, no afirmaciones de implementación. P0 y P1 se prueban con datos sintéticos o anonimizados; antes de correo personal se exige el control de privacidad de P0. No abrir a terceros hasta completar P2 y P3.

### P0 · Cerrar el piloto y proteger los datos

- [ ] **01. Validar aprobación y descarte** en staging con dos avisos ficticios independientes. Registrar saldo inicial, aprobar uno, refrescar y repetir la misma solicitud: un movimiento y un débito. Descartar el otro: cero cambios. Reentregar evento: cero borradores extra.
- [ ] **02. Verificar fallos e identidad.** Firma incorrecta, buzón distinto, respuesta de otro mensaje, reintento tras caída, límites de tamaño y acceso cruzado. Fallar de forma segura, sin leer otro buzón ni perder el trabajo.
- [ ] **03. Privacidad operativa.** Revisar accesos del equipo Postal, rotar credenciales expuestas, validar condiciones de tratamiento, retención y borrado en Postal, Equio, copias y proveedores. Sin cuerpos ni secretos en logs. Definir plazos concretos y probar eliminación, incluyendo mensajes ignorados. No prometer borrado remoto sin verificarlo.
- [ ] **04. Preparar corpus.** Conseguir muestras anonimizadas de asunto y cuerpo, texto y HTML con etiquetas y formato preservados; incluir reenvío manual y automático. No pedir acceso al Gmail completo. Guardar ejemplos sintéticos en pruebas, nunca el archivo personal.

### P1 · Edición y lectura correcta

- [ ] **05. Modelo de revisión.** Añadir migración Flyway nueva, sin editar V20/V21: evidencia mínima por evento, campos opcionales, procedencia, motivo, precisión temporal, estado, versión, vínculo a movimiento y huellas. RLS, permisos y eliminación por propietario. Mantener la cola de transporte separada.
- [ ] **06. API de revisión.** Listar por estado con paginación, consultar detalle y guardar cambios con control de versión. Reutilizar aprobación/descarte existentes. Permitir resolver casos incompletos sin inventar una fecha ni importe para satisfacer restricciones. Diferenciar error temporal de falta de información.
- [ ] **07. Editor y nombre.** Implementar los botones de la sección 5, validación de campos y categorías propias, nombre en Historial, preservación de cambios al refrescar y errores específicos. Probar móvil, escritorio, teclado y traducciones.
- [ ] **08. Lectura robusta.** Separar MIME/HTML y contenido reenviado. Admitir las cinco familias de fecha observadas, monedas, decimales, miles y roles de monto. Cubrir medianoche, mediodía, cambio de día y fechas inválidas. No inferir el producto.
- [ ] **09. Reglas financieras.** Separar estado, clase y dirección. Cubrir las nueve filas de la matriz, más ingresos, pagos de tarjeta, transferencias propias, avisos de vencimiento, comisiones y facturas no pagadas. Bloquear claves, publicidad y phishing sin remitirlos a Jev.
- [ ] **10. Conciliación.** Implementar los cuatro controles de la sección 5, incluidas devoluciones fuera de orden, dos consumos legítimos iguales y registro manual previo. No permitir contabilizar dos veces al resolver en paralelo.

### P2 · Automatización y precisión

- [ ] **11. Jev y reordenamiento.** Implementar preguntas por rol, valores permitidos, abstención, validación de respuestas y límites. Comparar reglas solas, reglas + Jev y segundo pase selectivo con el mismo conjunto reservado. Probar que no salen datos personales ni se aceptan instrucciones del mensaje.
- [ ] **12. Alta por usuario.** Sustituir el propietario fijo en controlador y worker por rutas verificadas y revocables. Mantener modo de piloto aislado. Verificar límite y coste de buzones en el plan contratado; resolver la prueba SMTP con dos usuarios antes de habilitar comodín.
- [ ] **13. Asistente Gmail.** Crear plantillas de filtros por emisor, dominio y país con ejemplos revisados, verificación segura, instrucciones para escritorio, vista previa local en Gmail y prueba de recepción. No deducir remitentes reales del JSON.
- [ ] **14. Outlook y desconexión.** Reglas selectivas, alternativa manual, pausa, eliminación del filtro, rotación de ruta y bloqueo ante filtración. Comprobar que no se siga procesando una ruta desactivada, incluso con eventos pendientes.

### P3 · Criterio de salida

- [ ] **15. Prueba integral controlada.** Dos usuarios, dos buzones, un correo financiero por usuario y controles de promoción, seguridad y fuente no elegida. Comprobar en el proveedor qué se reenvió, no solo qué descartó Equio. Reconstruir con identificadores opacos cada etapa hasta el movimiento.
- [ ] **16. Evaluación independiente.** Etiquetar por evento y por campo antes de ejecutar. Separar entrenamiento de reglas, calibración y evaluación por emisor, plantilla y fecha. Incluir al menos un banco no usado en el desarrollo, otros idiomas, mensajes sin comercio y casos negativos reales anonimizados.
- [ ] **17. Lanzamiento limitado.** Consentimiento informado, activación por cuenta, límites independientes, alertas de caída y cambios de plantilla, métricas sin contenido, procedimiento de pausa y reversión. Mantener modo manual si el modelo falla.

### Medición y aceptación

- Medir por separado **filtro** (qué llegó y qué se perdió según muestra revisada por el titular), **clasificación** (precisión y cobertura de gastos listos), **campos** (exactitud de importe + moneda, fecha, hora solo cuando exista, comercio y categoría), **conciliación** (duplicados omitidos y fusiones erróneas) y **experiencia** (ediciones, abandonos y tiempo hasta aprobar).
- Precisión = listos correctos / todos los listos. Cobertura de listos = gastos confirmados correctamente listos / gastos confirmados de referencia. Publicar numerador, denominador y abstenciones por emisor. No contar revisiones como aciertos automáticos ni usar aprobación como única verdad. Medir aparte si la persona pudo resolverlas.
- Requisitos bloqueantes en el conjunto de aceptación: cero cruces de usuarios, cero credenciales enviadas al modelo, cero movimientos sin aprobación, cero duplicados por reintento, cero rechazos o retenciones listos para registrar y ningún listo con importe o moneda incorrectos. Esto no garantiza cero errores en producción.
- Mantener Jev solo donde reduzca revisiones o recupere casos correctos sin aumentar errores críticos. Comparar coste por borrador correcto adicional y latencia p95. No comprar servicios nuevos basándose en esta muestra.

## 7. Referencias para desarrollo

- Backend: [controlador Postal](../../backend/src/main/java/com/equio/backend/emailintake/controllers/PostalWebhookController.java), [worker](../../backend/src/main/java/com/equio/backend/emailintake/infrastructure/PostalDeliveryWorker.java), [triaje](../../backend/src/main/java/com/equio/backend/emailintake/domain/EmailTextTriage.java), [extractor](../../backend/src/main/java/com/equio/backend/emailintake/domain/ExpenseEvidenceExtractor.java), [Jev](../../backend/src/main/java/com/equio/backend/emailintake/infrastructure/JevEmailClassifier.java) y [aprobación](../../backend/src/main/java/com/equio/backend/emailintake/services/ExpenseDraftService.java).
- Frontend: [bandeja](../../equio_frontend/src/features/history/EmailDraftsPanel.tsx) e [historial](../../equio_frontend/src/features/history/HistoryPage.tsx).
- Postal: [recepción, buzones, asignación y campos](https://postal.so/en/docs/receber-emails). Cloudflare: [destinatario del sobre SMTP](https://developers.cloudflare.com/email-service/api/route-emails/email-handler/).
- Gmail: [verificación y reenvío selectivo](https://support.google.com/mail/answer/10957?hl=es), [filtros](https://support.google.com/mail/answer/6579?hl=es), [operadores](https://support.google.com/mail/answer/7190?hl=es), [restricciones de alta por API](https://developers.google.com/workspace/gmail/api/reference/rest/v1/users.settings.forwardingAddresses/create) y [API de filtros](https://developers.google.com/workspace/gmail/api/guides/filter_settings).
- Microsoft: [reglas de Outlook](https://support.microsoft.com/es-es/outlook/mail/use-rules-to-automatically-forward-messages). TypeSafe: [Choice](https://docs.typesafe.ai/primitives/choice).
