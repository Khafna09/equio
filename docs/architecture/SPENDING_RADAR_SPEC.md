# Radar de gastos frecuentes: especificación de producto e implementación

Estado: propuesta consolidada para el piloto, sin implementación. Rama de trabajo: `integration/equio-next`. Esta especificación prevalece sobre el [plan anterior y sus observaciones](SPENDING_RADAR_PLAN.md).

## 1. Promesa y límites

Equio avisa cuando varias compras que individualmente podrían pasar inadvertidas forman un hábito y muestra cuánto sumaron. El usuario no necesita configurar un presupuesto, consultar un panel ni categorizar todo. El aviso describe los movimientos registrados, no todo lo que la persona gastó. «Frecuente» no significa «pequeño», «innecesario» ni «ahorro posible».

La entrega principal es una notificación dentro de Equio; el detalle sirve para verificarla. Sin cambios al Dashboard financiero, suscripciones, correos, asesoramiento automático ni escritura sobre movimientos. Sin Jev, diccionario manual de sinónimos, Redis ni base vectorial dedicada. Web Push es una ampliación opcional, no un requisito para el piloto.

## 2. Recorrido y diseño de la interfaz

1. En Ajustes > Preferencias, «Resumen de gastos frecuentes» permite elegir semanal, cada dos semanas (valor inicial), mensual o desactivado. Guardado inmediato, confirmación accesible y reversión si falla. «Cada dos semanas» son 14 días, no el día 1 y 15 de cada mes.
2. Al vencer el período, Equio prepara como máximo un resumen útil por cuenta. No muestra mensajes de aprendizaje periódicos, anuncios de «no encontramos nada» ni ventanas modales que interrumpan la creación de un movimiento.
3. En sesión, una campana con indicador de no leído y un aviso discreto permiten abrir el resumen. Al volver después de unos días, se ve el último pendiente, no una sucesión de avisos atrasados. Actualizar la bandeja al abrir la app, recuperar el foco y periódicamente mientras esté visible; no hace falta mantener una conexión permanente.
4. Ejemplo de aviso: **«Café: 6 compras de hasta S/ 10 sumaron S/ 60 en los últimos 30 días»**. El detalle incluye fechas exactas, ocho compras en total por S/ 104 y cuáles seis forman el subtotal. En móvil, lista de una columna; fechas y montos legibles, sin depender de color. Identificar expresamente grupos basados solo en categoría.
5. Acciones secundarias: «Ver movimientos», «Son gastos distintos», «No mostrar este patrón» y «Deshacer». La primera abre el detalle autorizado; la segunda permite separar una nota del grupo y recordar esa separación para esta cuenta; la tercera silencia avisos de ese grupo, sin borrar gastos. Los patrones silenciados se restauran desde las preferencias. Leer un aviso en un dispositivo también lo marca leído en el otro.
6. Opcionalmente, «Considerar compras de hasta…» guarda un límite elegido por la persona. No es una pregunta obligatoria. Guardar también la unidad confirmada: cambiar un símbolo de presentación no equivale a convertir los importes. Si hay mezcla real de monedas sin trazabilidad, no sumar ni proyectar períodos conocidos como incompatibles.
7. Traducir mensajes, fechas, plurales y acciones en ES/EN; probar tema oscuro, teclado, lector de pantalla, foco al cerrar y pantallas estrechas. Mientras carga el detalle no sustituir contenido anterior por una suma de cero. Si falla, permitir reintentar.

## 3. Qué datos entran

Spring Boot lee por usuario movimientos manuales de gasto positivos. No incluye ingresos, movimientos de metas ni transferencias internas identificadas. La fecha corresponde al movimiento, no al momento en que se escribió. Un gasto sin nota ni categoría permanece en Historial, pero no se usa para inferir identidad.

Guardar una zona horaria IANA de la cuenta, inicializada desde el navegador. Para resúmenes automáticos, cerrar el período al último día local completo: intervalo de consulta desde el inicio de ese día menos 89 días hasta el inicio del día siguiente, extremo superior excluido. Usar Clock inyectable y tres bloques de 30 días; notificar cada 14 días no convierte el cálculo en una suma de 14 días. Si falta zona válida, resolverla antes de programar el primer envío, sin adivinarla por idioma.

Lectura ordenada y acotada a 2.001 filas con categoría opcional en la misma consulta. Más de 2.000 gastos: no publicar resultados incompletos; medir frecuencia del caso. Menos de diez gastos o menos de 14 días entre primero y último: esperar, sin aviso. Son límites iniciales del piloto.

## 4. Agrupar notas sin diccionario

- Primero normalizar espacios, mayúsculas y variantes ortográficas simples sin destruir números significativos ni el texto original. Las coincidencias exactas forman la referencia de comparación del piloto.
- Para notas distintas, evaluar un codificador multilingüe pequeño de la familia [multilingual E5](https://arxiv.org/abs/2402.05672). Genera una representación numérica por nota distinta; comparar solo candidatos de la misma cuenta. No entrenar un modelo propio. La similitud encuentra candidatos, no demuestra equivalencia.
- Comparar cada candidato con ejemplos representativos del grupo, no fusionar por cadenas de coincidencias. Una categoría incompatible, una corrección negativa del usuario o evidencia textual contradictoria impiden la unión. Monto semejante no identifica una compra. Calibrar la puntuación mínima y la separación respecto al segundo candidato con ejemplos reservados; ante duda, conservar grupos separados. «Café molido 250 g» frente a «cafecito para llevar» debe ser un control negativo.
- Con categoría pero sin nota útil, crear un grupo separado por ID de categoría. «Tambo» puede identificar un comercio, no el producto; «Yape» no identifica ni producto ni destinatario. Sin evidencia no inventar etiquetas. Usar una descripción representativa real; no generar narrativas con IA.
- Usar identidad de grupo estable por cuenta, independiente de la etiqueta visible y versión del modelo. Registrar exclusiones de pertenencia y silencios; no reintroducir una unión rechazada tras recalcular. Ante cambios de modelo validar compatibilidad antes de trasladar silencios. Cada movimiento cuenta una sola vez.
- Calcular representaciones por lote, reutilizarlas por cuenta y versión, invalidarlas al editar o borrar la nota. Si falla el modelo, no bloquear movimientos ni publicar como «nuevo» un patrón que solo cambió por degradación: usar coincidencia exacta cuando sea inequívoca o posponer el aviso.

## 5. Detectar, priorizar y explicar

Para cada grupo tomar sus compras de los últimos 30 días. Ordenar los importes de menor a mayor, recorrer los valores distintos y agregar juntos los empates. Elegir el menor límite L para el que las compras de importe ≤ L cumplen simultáneamente:

- Al menos cuatro compras en tres fechas distintas.
- Al menos siete días entre la primera y la última.
- Al menos la mitad de las compras del grupo en esos 30 días.

Si el usuario elige un límite, usar el valor elegido y omitir solo la condición de la mitad. Sin candidato válido no hay hallazgo. Sumar con BigDecimal los movimientos del subconjunto y, por separado, los del grupo completo. No usar percentiles globales, promedios de ingresos o porcentajes del presupuesto. Sin límite personal hablar de «frecuentes», no etiquetar automáticamente seis pagos de S/ 300 como gastos pequeños.

Primero excluir grupos silenciados y hallazgos repetidos. Propuesta para el piloto: un patrón ya comunicado vuelve a ser candidato solo con al menos dos fechas de compra nuevas desde el aviso anterior y una variación de al menos 25 % del subtotal, comparando ventanas de igual duración y el mismo límite; cambiar de etiqueta o límite no constituye por sí solo una novedad. Si el subtotal anterior es cero, no dividir por cero: tratar como reaparición solo si cumple de nuevo la regla completa. Estos valores son ajustables tras el piloto. Sin límite personal priorizar menor L, después más días distintos y mayor subtotal; con límite personal, mayor subtotal primero. Desempate estable. Mostrar un solo hallazgo principal.

Proyección secundaria y condicional: aplicar el mismo límite a los tres bloques; exigir el hábito actual y al menos tres fechas distintas en cada uno de los dos bloques previos. Mostrar suma elegible de 90 días × 365 / 90, redondeada al presentar, únicamente como escenario. Nunca como ahorro garantizado. Sin evidencia suficiente mostrar solo importes observados.

## 6. Generación, entrega y consistencia

El planificador de Spring Boot busca cuentas con próxima ejecución vencida en lotes pequeños. Procesar después del cierre local; para mensual usar mes calendario con ajuste por fin de mes. Al cambiar frecuencia reprogramar sin duplicar. Al desactivar cancelar trabajo pendiente y no entregar avisos nuevos. Ante indisponibilidad recuperar solo el período pendiente más reciente; no enviar una ráfaga al reiniciar.

PostgreSQL conserva configuración y próxima ejecución, preferencias/correcciones, pertenencias estables y resúmenes con período, importes, referencias y estado de lectura. Separar identidad del período de estado leído/entregado. Una restricción única por cuenta y período lógico, adquisición temporal del trabajo y escritura transaccional impiden que dos instancias creen dos avisos. Registrar también evaluaciones sin hallazgo y avanzar la próxima fecha. No mantener una transacción abierta durante la inferencia.

Un resumen refleja la fecha en que se calculó. Si luego se corrige o elimina un movimiento, invalidar el detalle afectado y recalcular o retirar el hallazgo; no exponer notas eliminadas desde una copia histórica ni volver a notificar por esa corrección. Si se borra la cuenta, eliminar también avisos, representaciones y preferencias.

Contrato propuesto: lectura paginada de avisos y detalle por ID, marcado leído idempotente, consulta/edición de preferencias y acciones idempotentes para silenciar, restaurar o separar. Usar sesión autenticada, protección de escrituras existente y respuestas privadas no almacenables en caché compartida. La UI no dispara el análisis masivo.

## 7. Tecnología, seguridad y costos

| Pieza | Función y condición operativa |
| --- | --- |
| React / Cloudflare Pages | Presentar bandeja, aviso, detalle y preferencias. No enviar datos financieros a analítica de interfaz. |
| Java / Spring Boot / Render | Programación, lectura autorizada, cálculo exacto y API. La entrega a tiempo requiere proceso activo o una ejecución externa programada; una instancia dormida no garantiza puntualidad. |
| PostgreSQL / Neon | Datos, deduplicación y aislamiento. El planificador necesita descubrir trabajo vencido, no permiso general para leer finanzas: limitar esa operación a IDs y vencimientos; procesar cada cuenta con contexto RLS propio. Aplicar FORCE RLS, permisos mínimos, controles de dueño y pruebas entre cuentas. No otorgar BYPASSRLS al backend. |
| Inferencia por lotes | Evaluar modelo cuantizado y runtime compatible, por ejemplo ONNX Runtime. Medir memoria máxima y latencia junto a Spring antes de habilitarlo en la misma instancia. Si compiten por memoria o CPU, separar únicamente el proceso de inferencia. Proteger representaciones como datos privados; no registrar notas ni vectores. |
| Web Push, opcional | Con permiso explícito, enviar aviso genérico sin importe ni comercio a la pantalla bloqueada. Al tocar, autenticar antes de mostrar detalle. Si se deniega o falla, queda la bandeja interna. |

No hay pago por consulta a Jev. Sí hay costos de desarrollo, evaluación, memoria/CPU de inferencia, almacenamiento y lecturas periódicas incluso si el usuario no abre Equio. No prometer costo incremental cero ni una cantidad de usuarios sin medir concurrencia, notas distintas y tamaño de los lotes.

## 8. Implementación y salida a piloto

1. **Base verificable:** fixtures sintéticos ES/EN, motor de importes y fechas sin IA, desglose visible y referencia de coincidencia exacta. Pruebas de límites, empates, cambio de símbolo, fin de mes, fechas locales, reembolsos que no son gastos elegibles y concentración en un fin de semana.
2. **Agrupación:** comparar el modelo contra la referencia en notas reservadas, con expresiones peruanas, errores, ambigüedad y categorías sin nota. Medir pares mal fusionados y hábitos recuperados, no solo similitud promedio. No habilitarlo si no recupera hábitos adicionales con una tasa de fusiones erróneas aceptada antes del ensayo.
3. **Persistencia y entrega:** preparar migraciones sobre PostgreSQL desechable y comprobar historial Flyway antes de asignar versiones. No aplicar en staging de correos con V18 divergente. Actualizar comprobaciones de RLS y restore según migraciones efectivamente aplicadas, y registrar las clases PostgreSQL nuevas en CI.
4. **Producto completo:** preferencias, bandeja y detalle accesibles en ES/EN. E2E con dos cuentas, dos dispositivos, perdido/recuperado el foco, edición de movimiento, rechazo de agrupación, desactivación, reintentos y dos ejecuciones simultáneas. Verificar ausencia de duplicados y que subtotal y total concuerdan exactamente con sus movimientos.
5. **Piloto reversible:** activar por bandera, inicialmente con cuentas voluntarias. Medir retraso de entrega, duración del lote, memoria, casos truncados, avisos repetidos, utilidad y hábitos omitidos. Sin etiquetas de métricas por persona. Desactivar generación o inferencia por separado sin afectar la creación de movimientos. Evaluar Web Push después, sin confundir una notificación interna persistente con entrega al dispositivo cerrado.

Listo para lanzamiento cuando la separación entre cuentas, sumas, corrección de grupos y entrega idempotente estén demostradas; los usuarios entiendan por qué recibieron el aviso; y la carga de lotes no degrade la API principal. Esta especificación no autoriza despliegues ni uso de datos reales para entrenar.
