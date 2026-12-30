# ¿Me alcanza? | Especificación de producto y cálculo

**Estado:** primera versión en `feature/me-alcanza`, disponible en `/me-alcanza`. El frontend calcula en céntimos con el saldo mensual, un presupuesto activo o un importe manual. La reserva, los pagos y los ingresos de la simulación no se guardan. Solo se registra un gasto al confirmar el formulario habitual. No requiere correo, Radar, IA ni conexión bancaria.

El resto del documento describe el diseño objetivo. La API específica, los escenarios guardados y los promedios históricos no forman parte de esta versión.

## 1. La decisión que resuelve

Antes de comprometer dinero, quiero saber **cuánto puedo gastar, en qué momento y qué quedaría comprometido**. La pregunta puede ser «¿pido comida?», «¿puedo ir al concierto el sábado?», «¿compro ahora o después del pago?» o «¿cuánto puedo destinar a un viaje?». No implica un negocio, una cotización, una respuesta a un cliente ni una obligación de identificar el comercio.

La diferencia frente al Dashboard, un presupuesto o una calculadora es que compara dos futuros con la misma información: **sin hacer el gasto y haciéndolo**. Una compra puede caber hoy y dejar a la persona sin dinero el día del alquiler. También puede respetar el efectivo y exceder el presupuesto de ocio. La interfaz debe distinguir ambos problemas.

**Principios de producto**

- La fecha del gasto es opcional. Hoy es un valor visible y editable. La fecha de cobro nunca es obligatoria.
- La persona decide qué proteger. Querer ahorrar S/ 500 no significa haber comprometido S/ 500 hoy. No inferir necesidades ni culpas por una categoría.
- El resultado principal es dinero, no una puntuación. Mostrar el límite con las condiciones que lo hacen válido y, si hay déficit, su primer día y su causa.
- Simular no reserva, mueve, presta ni registra dinero. Ninguna acción real se ejecuta al cerrar, comparar, guardar o cambiar una hipótesis.
- El motor no necesita aprender hábitos. El usuario puede consultar sin historial y sin explicar qué quiere comprar.

## 2. Qué se puede reutilizar

| Dato existente | Uso correcto | Lo que no representa |
|---|---|---|
| Dashboard mensual | Ingresos menos gastos del período. Contexto opcional. | Efectivo disponible hoy, saldo bancario o dinero acumulado. |
| Dashboard por presupuesto | Total del presupuesto menos deducción de ahorro y gasto del período seleccionado. | Dinero en una cuenta. Puede cambiar con el selector del Dashboard. |
| Presupuestos | Consultar capacidad restante, vigencia, categoría y relación padre/hijo. | Una lista de facturas con fecha. Un presupuesto fijo no implica un pago pendiente. |
| Metas y fondo de ahorro | Mostrar lo que ya está apartado y permitir proteger un aporte futuro explícito. | Dinero adicional para gastar ni obligación de aportar todo lo que falta. |
| Movimientos | Contexto y registro final. Los aportes a metas pueden ser gastos y los retiros ingresos. | Una agenda futura. El alta de movimientos admite fechas pasadas o presentes. |
| Perfil | Divisa, idioma y formato de hora. | La zona horaria debe confirmarse para este flujo; no depender de que Radar esté activo. |

Referencias: [DashboardServiceImpl](../backend/src/main/java/com/equio/backend/dashboard/services/DashboardServiceImpl.java), [BudgetCalculationService](../backend/src/main/java/com/equio/backend/budgets/services/BudgetCalculationService.java), [SavingGoalServiceImpl](../backend/src/main/java/com/equio/backend/savings/services/SavingGoalServiceImpl.java), [CreateMovementRequest](../backend/src/main/java/com/equio/backend/transactions/dto/requests/CreateMovementRequest.java).

**Dato nuevo imprescindible:** dinero utilizable ahora, expresado en la moneda del perfil. En la primera consulta preguntar «¿Cuánto tienes disponible entre efectivo y cuentas que puedes usar?». Aclarar que no incluya crédito ni dinero ya separado. Permitir un único importe aproximado. Si incluye ahorros, ofrecer restar una cantidad concreta una sola vez y mostrar el resultado. No sumar cuentas automáticamente ni precargar el balance del Dashboard como si fuera efectivo.

En una consulta posterior ofrecer el último importe con fecha y botón **Confirmar o actualizar**, no renovarlo silenciosamente. Si cambió el saldo o la persona no lo conoce, permitir **Solo revisar mi presupuesto** sin dictamen de liquidez. No es necesario guardar una foto del saldo en la primera versión.

## 3. Recorrido y vistas

### 3.1 Entrada

En el panel izquierdo, **¿Me alcanza?** aparece debajo de **Metas de ahorro**, con icono de calculadora y vista propia. Acceso contextual en un presupuesto: **Probar un gasto** precarga esa categoría y período, nunca un saldo de efectivo.

En móvil, hoja a pantalla completa con encabezado, cerrar y una acción inferior accesible sin tapar el teclado. En escritorio, panel lateral de ancho suficiente para leer subtotales y fechas. El flujo conserva el contexto al volver. Estilos, formatos, modo oscuro y componentes existentes de Equio. No usar únicamente colores para distinguir estados.

### 3.2 Consulta rápida

Dos modos: **Probar un gasto** y **Ver mi límite**. En el primero el teclado numérico abre en importe. En el segundo se muestran los saldos disponibles sin pedir un precio ni datos adicionales.

El selector permite elegir **Dinero disponible**, **Presupuesto activo**, **Categoría con presupuesto activo** o **Saldo del mes**. Mostrar importe, origen y período. Solo la primera opción requiere confirmar efectivo. Las demás calculan el margen de la fuente elegida, no la liquidez. No sumar saldos entre sí.

Si una cena de S/ 120 supera los S/ 70 restantes de Ocio, mostrar el exceso de S/ 50 y ofrecer **Ajustar a S/ 70**, **Probar otra fecha** o **Revisar presupuesto**. Cambiar de fecha dentro del mismo ciclo no repone el límite. No modificar el presupuesto automáticamente. El promedio de gasto mensual queda fuera de esta fase.

- **Importe** con moneda y separador local. **Hoy** como fecha de pago; tocar para cambiar. **Categoría** y **Nota** opcionales. Se puede escribir «Cena» sin elegir restaurante.
- **Disponible hoy** confirmado solo para evaluar efectivo. Mostrar el dinero apartado fuera del cálculo si la persona lo indicó.
- **Proteger**: importe que no quiere tocar, por ejemplo S/ 100 para emergencias. Puede elegir expresamente cero. Mostrar compromisos conocidos y el período hasta el que se revisan.
- **Ver resultado**. Si no hay compromisos declarados, ofrecer **Añadir pagos pendientes** o **Solo calcular lo que quedaría hoy**. Esta segunda opción no afirma que el resto del mes esté cubierto.

No pedir cuenta, banco, fecha de nómina ni explicación para acceder. La información avanzada se muestra cuando modifica la respuesta.

### 3.3 Compromisos y horizonte

Hoja **¿Qué debe quedar cubierto?** con tres acciones: **Añadir pago**, **Añadir ingreso** y **Apartar dinero**. Se puede volver al resultado sin perder lo escrito.

- Pago: importe, fecha o «sin fecha», etiqueta opcional. Ejemplos: alquiler, recibo, comida de la semana. Un pago sin fecha se protege desde hoy; no se inventa un vencimiento.
- Ingreso: importe, fecha y estado **Previsto** o **Incierto**. Si no tiene fecha no financia una compra. Un ingreso futuro previsto solo se usa en el escenario condicional. Si ya llegó, se actualiza el saldo y se retira de los futuros.
- Aparte: colchón mínimo dentro del disponible o reserva específica ya separada fuera de él. Si se aparta para un pago que también está listado, vincularlo y contabilizarlo una sola vez. El colchón permanece protegido durante el horizonte.
- Horizonte: por defecto hasta 30 días desde hoy o hasta la fecha de compra si es posterior. Mostrar las fechas exactas y permitir acortar o ampliar, sin terminar antes de la compra. Advertir si un pago conocido queda fuera y ofrecer incluirlo. En MVP, máximo 90 días desde hoy. No confundir horizonte con frecuencia del Radar.
- Si la persona no conoce todos los pagos, marcar «Con lo que has indicado». No sugerir que faltan cero. Si declara que falta un pago importante sin importe, no dar una respuesta definitiva.

### 3.4 Resultado

Orden de lectura: **respuesta → máximo bajo los supuestos → día más ajustado → explicación → alternativas**. Mostrar la fecha de actualización de la base, el período revisado y el número de compromisos. El resultado se recalcula al cambiar una hipótesis, sin escribir en el historial.

| Estado | Ejemplo de texto | Acción principal |
|---|---|---|
| Cabe | «Te alcanza con los pagos indicados. Te quedarían S/ 25 de margen el día más ajustado». | Ver detalle |
| Justo | «Te alcanza justo. No quedaría margen por encima de lo que apartaste». | Probar menos |
| No cabe | «Te faltan S/ 30 el 5 de enero para cubrir el alquiler y mantener tu reserva». | Ver alternativas |
| Depende de un ingreso | «Solo te alcanza si recibes S/ 500 antes de pagar». | Comparar sin ese ingreso |
| Ya hay un déficit | «Incluso sin esta compra, te faltarían S/ 40 el día 5». | Revisar pagos |
| Información parcial | «Después de pagar quedarían S/ 500 hoy. No hemos comprobado los próximos pagos». | Añadir pagos |
| Sin base suficiente | «No sabemos cuánto tienes disponible». | Indicar disponible / Solo presupuesto |

Un aviso independiente indica «En Ocio te quedan S/ 70. Esta compra supera ese presupuesto en S/ 50». No confundir límite de categoría con falta de efectivo. Si se pidió proteger también el presupuesto, mostrar **Máximo respetando ambos**.

El detalle despliega una línea por fecha con saldo antes y después, ingresos condicionales, pagos y dinero protegido. Ofrecer **Sin la compra** y **Con la compra**. Mostrar el mínimo, no solo el saldo final. El texto debe funcionar sin gráfico.

### 3.5 Alternativas y comparación

- **Ajustar importe**: control numérico con atajo al máximo. No elegir por el usuario.
- **Cambiar fecha**: primera fecha viable dentro del período y motivo. Si la viabilidad depende de un ingreso, indicarlo. No sugerir «espera a cobrar» si el cobro no se ha indicado.
- **Comparar**: hasta tres escenarios con la misma base, por ejemplo cenar S/ 60, salir S/ 120 o esperar. Comparar costo, margen mínimo, fecha crítica y efecto en presupuesto. Son alternativas excluyentes, no se suman.
- **Editar datos**: corregir saldo o compromisos para todos los escenarios. No sugerir liberar un ahorro o eliminar un pago indispensable para producir un resultado favorable.
- **Registrar gasto**: solo tras confirmar que ya ocurrió. Abrir el formulario existente con importe, nota y categoría precargados. Confirmar fecha real y revisar duplicados. Cerrar sin guardar no registra nada. Una compra futura solo puede mantenerse como simulación.

### 3.6 Vistas posteriores al MVP

**Mis decisiones**: lista privada de escenarios guardados explícitamente, con estado «Por revisar» si cambió la base. Abrir, duplicar, comparar, actualizar o eliminar. Ninguno cuenta como gasto. Para comprometer dinero de verdad, crear una acción distinta y explícita de reserva y prevenir que la compra se compute dos veces. Recordatorios solo optativos. No se requiere una notificación para consultar.

## 4. Cálculo interno

### 4.1 Entradas y normalización

Usar importes enteros en unidades mínimas o BigDecimal exacto. Fecha local y zona IANA, con reloj inyectable para pruebas. No calcular días dividiendo milisegundos entre 24 horas. Hoy es el día de la consulta; el saldo es una foto del momento actual, no del inicio del día. Solo incluir hechos pendientes desde ese momento. Cada compromiso tiene identificador, tipo, monto, fecha opcional y estado. En el MVP, los compromisos son hipótesis de la sesión.

- **D:** dinero utilizable hoy. Si la persona ingresó el total incluyendo fondos inmovilizados, primero restar esos fondos. Si D ya es neto, no restar otra vez.
- **R:** colchón que debe quedar intacto. No es un gasto y no se descuenta cada día.
- **P:** pagos pendientes no cubiertos por dinero ya excluido de D. Cuando un pago de S/ 300 ya tiene S/ 100 separados fuera de D, solo proteger S/ 200. Pago sin fecha: descontar una vez al inicio como reserva.
- **I:** ingresos futuros previstos con fecha. Inciertos o sin fecha quedan fuera de la respuesta principal.
- **G:** gasto propuesto, positivo, con fecha F. **H:** último día incluido. En consulta de límite se calcula sin G.
- **B:** capacidad restante de un presupuesto aplicable. No es un ingreso ni un pago.

### 4.2 Dos trayectorias, dos escenarios de ingreso

Calcular primero sin la compra y después con ella. Para cada una, evaluar una versión sin ingresos futuros y otra que admite ingresos previstos. No presentar ingresos previstos como dinero recibido. Si un ingreso incierto pudiera cambiar la decisión, permitir probarlo como hipótesis aislada.

1. Iniciar con D menos pagos protegidos sin fecha. Registrar el margen inicial: saldo menos R.
2. Ordenar fechas desde hoy hasta H. Procesar en cada día pagos, compra y luego ingresos. Por defecto un ingreso del mismo día no cubre un pago anterior. Si la persona confirma el orden, recalcular la hipótesis con ese ingreso antes. En el MVP basta una marca explícita «antes del pago» para ingresos que preceden a todos los débitos del día.
3. Registrar saldo y margen después de cada evento y al final de cada día, incluso si el día no tiene pagos. La trayectoria con compra resta G una sola vez en F. En compras futuras no modificar el saldo actual.
4. El margen mínimo de toda la trayectoria determina si se mantienen todos los compromisos. Registrar primera fecha negativa, fecha del mínimo y qué evento provocó el déficit. Si el saldo es positivo pero el margen es negativo, explicar que se invadiría la reserva, no que la cuenta quedaría en rojo.
5. Para calcular el máximo de una compra única en F, tomar el mínimo del margen sin compra desde el instante previsto de pago hasta H, incluidos los eventos intradía. Si antes de F ya hubo un déficit, no ofrecer un máximo que prometa cubrir todo el período. Mostrar el déficit previo y, si procede, la capacidad posterior como dato separado. Si no hay déficit previo, el máximo es ese mínimo limitado inferiormente a cero.
6. Si la base ya falla sin compra, avisar primero, aunque un cobro posterior compense el saldo. Si solo falla con compra, distinguir el monto faltante en el primer día del déficit máximo. Si ambas variantes futuras difieren, presentar la condición explícita. No usar la etiqueta «te alcanza» sin indicar qué se ha incluido.
7. Para sugerir otra fecha, ejecutar el mismo cálculo con F desplazada día por día, sin alterar pagos ni H. Conservar la primera que cumple la condición completa. Si no hay una, decirlo. Si se protege un presupuesto, volver a determinar su vigencia para cada fecha.

**Cálculo del presupuesto.** Usar el saldo restante efectivo de los presupuestos activos que correspondan a la fecha y al gasto. Restar solo compromisos futuros que todavía no están en el gasto contabilizado y que pertenecen al mismo período y ámbito. Una asignación hija no se suma al padre: comprobar cada límite aplicable y tomar el menor disponible. No descontar del efectivo todo el presupuesto restante. Si varias categorías o ciclos generan ambigüedad, pedir elección. Si el ciclo futuro no existe, indicar «Sin presupuesto confirmado para esa fecha»; no extrapolar el actual. Si tiene saldo negativo, mostrar el exceso existente aparte. Un pago sin fecha no se imputa a un ciclo por adivinación.

### 4.3 Ejemplo reproducible

Hoy es 2 de enero. Disponible S/ 620. Colchón S/ 100. Alquiler S/ 350 el día 5. Recibo S/ 80 el día 6. Ingreso previsto S/ 500 el día 8. Cena S/ 120 hoy. Se revisan los días 2 a 31 y no hay otros compromisos. Presupuesto de ocio restante: S/ 70.

| Momento | Sin cena | Con cena | Margen con cena tras proteger S/ 100 |
|---|---:|---:|---:|
| 2 de enero | 620 | 500 | 400 |
| 5, alquiler | 270 | 150 | 50 |
| 6, recibo | 190 | 70 | -30 |
| 8, si llega el ingreso | 690 | 570 | 470 |

**Resultado:** «Puedes pagar la cena hoy, pero el día 6 te faltarían S/ 30 para mantener tu reserva. Tu máximo hoy es S/ 90. Si también quieres respetar Ocio, es S/ 70».

Esperar hasta el día 9 permite gastar S/ 120 sin tocar la reserva si el ingreso llega. El presupuesto de Ocio sigue excedido en S/ 50. Si se confirma que se cobra antes de pagar el día 8, esa fecha también sirve. Si no llega el ingreso, la capacidad sigue siendo S/ 90. Sin el recibo, el máximo hoy cambiaría a S/ 170; no se debe ocultar qué compromiso modificó el resultado.

## 5. Excepciones y pruebas de aceptación

| Caso | Comportamiento esperado |
|---|---|
| Sin historial o presupuesto | Funciona con saldo y compromisos manuales. No inventar una categoría. |
| Sin saldo / saldo cero | Ausencia es desconocido; cero es un valor válido. Solo calcular presupuesto si hay datos. |
| Monto cero, negativo, excesivo o precisión inválida | Validar en campo. Modo límite sin importe; no redondear una compra de forma silenciosa. |
| Pago sin fecha o sin importe | Proteger el importe desde hoy. Si se desconoce, señalar que la evaluación está incompleta. |
| Pago pasado impago | Preguntar si continúa pendiente. Si sí, proteger desde hoy; si se pagó y el saldo ya lo incluye, no descontar. |
| Saldo desconocido tras una compra | Solicitar actualización. No sumar el historial a una foto del saldo. |
| Ingreso y pago el mismo día | Débito primero salvo confirmación. Verificar mínimo intradía aunque el saldo final sea positivo. |
| Pago programado duplicado | Identificar por vínculo explícito. No borrar un pago solo por coincidir importe o fecha. |
| El margen es exactamente cero | «Te alcanza justo». Un céntimo adicional cambia a insuficiente. |
| Ya existe déficit antes de la compra | Separarlo del impacto causado por la compra. No ofrecer una fecha como solución falsa. |
| Meta o ahorro ya descontado | No volver a restar el aporte, el fondo y la meta. Solo considerar la parte futura elegida. |
| Mes nuevo, presupuesto cerrado o categoría eliminada | Revalidar contexto; mostrar sin presupuesto si falta uno vigente. Nunca sustituirlo silenciosamente. |
| Cambio de moneda | No reinterpretar importes. Exigir nueva base en la moneda elegida. Sin conversión automática en MVP. |
| Compra con crédito o cuotas | No sumar la línea de crédito al efectivo. En MVP evaluar solo un pago único; no prometer viabilidad de una financiación. |
| Cambio de fecha, zona, saldo o datos durante la consulta | Marcar resultado anterior como desactualizado y volver a calcular con la nueva base. |
| Error de red o doble toque | Conservar borrador en memoria. No mostrar un resultado antiguo como vigente; no duplicar registros. |
| Sesión cerrada o cambio de usuario | Vaciar estado y evitar exposición de datos del usuario anterior. |

**Pruebas adicionales:** comparar una compra de S/ 90 y otra de S/ 90,01 en el ejemplo; confirmar que el mínimo ocurre el día 6 y que el saldo positivo del día 8 no lo oculta. Verificar que mover la fecha no cambia el saldo de hoy. Validar fin de mes, año bisiesto, cambio de zona, orden intradía, solapamientos, unidades monetarias y accesibilidad por teclado. Nunca crear un movimiento antes de confirmarlo en el formulario habitual.

## 6. Arquitectura propuesta

- Frontend: flujo en una hoja con estados de borrador, edición, cálculo, resultado y revisión. Reutilizar selector de fecha, formatos monetarios, componentes de presupuesto y formulario de movimientos. Mantener el borrador en memoria, sin almacenamiento persistente ni importes en URL.
- Backend: módulo de decisiones con motor puro y determinista, separado del Dashboard. Una operación de consulta autenticada, por ejemplo **POST /api/v1/affordability/preview**, sin escrituras. Resolver el usuario desde la sesión, consultar presupuestos autorizados y calcular sobre una lectura consistente. No aceptar saldos presupuestarios calculados por el cliente. Aplicar autorización, aislamiento por usuario, protección CSRF y no registrar notas ni importes en telemetría.
- Contrato de respuesta: fecha de cálculo, moneda, alcance, hipótesis, advertencias, saldos por evento, mínimos y fechas, déficit base y con gasto, máximo por efectivo, máximo por presupuesto, primera fecha viable y explicación por códigos traducibles. Devolver «desconocido» distinto de cero. Estado de la compra y estado del presupuesto separados.
- Sin llamadas a modelos. En el futuro, un asistente podría convertir «cena de 80 el sábado» en un borrador editable; nunca resolver montos, confirmar ingresos ni registrar un movimiento por sí solo.
- Para el MVP no hace falta una migración: no persistir las simulaciones. Para conservar saldos, compromisos recurrentes o escenarios en una siguiente fase, diseñar entidades por usuario, caducidad, eliminación y reconciliación explícita. No confundir un saldo manual con una cuenta conectada.

## 7. Entrega y validación

1. **Prototipo:** probar con una salida espontánea, un pago antes del sueldo, una compra sin fecha de cobro, un presupuesto agotado y una persona con ingresos variables. Preguntar a cada participante cuánto puede gastar y por qué. Si interpreta el saldo como dinero libre o el límite como garantía, revisar la interfaz.
2. **MVP:** importe o límite, saldo manual, pagos y reservas, ingreso opcional, horizonte, resultado explicable, alternativas de monto/fecha y registro manual posterior. Sin agenda, IA, suscripción obligatoria ni dependencia de correo.
3. **Segunda fase:** confirmar último saldo, guardar compromisos y comparación de tres decisiones, revisiones optativas. Si se ofrece en Premium, probar el valor de reutilizar datos y comparar escenarios; no ocultar riesgos detrás del pago.
4. **Fase avanzada:** gastos en varios pagos, cuotas con fechas y costes explícitos, cuentas con saldos independientes y escenarios de ingresos variables. No presentar probabilidades sin evidencia. Mantener una opción de consulta sin compartir detalles.

**Indicadores:** comprensión correcta del límite y de la fecha crítica, tiempo hasta primera respuesta, abandonos por pasos, correcciones de saldo, uso de alternativas y retorno voluntario. Registrar solo eventos agregados y estados, nunca datos financieros en analítica. Para liberar el MVP exigir cero errores aritméticos, falsas garantías en pruebas de déficit, registros involuntarios o filtraciones entre usuarios. No medir el éxito por cuántas compras se hacen.
