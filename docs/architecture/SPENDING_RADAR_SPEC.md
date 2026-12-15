# Radar de gastos frecuentes: especificación de producto e implementación

Estado: propuesta consolidada para el piloto, sin implementación. Rama de trabajo: `integration/equio-next`. Esta especificación prevalece sobre el [plan anterior y sus observaciones](SPENDING_RADAR_PLAN.md).

## 1. Promesa y límites

Equio avisa cuando varias compras que individualmente podrían pasar inadvertidas forman un hábito y muestra cuánto sumaron. El usuario no necesita configurar un presupuesto, consultar un panel ni categorizar todo. El aviso describe los movimientos registrados, no todo lo que la persona gastó. «Frecuente» no significa «pequeño», «innecesario» ni «ahorro posible».

La entrega principal es una notificación dentro de Equio; el detalle sirve para verificarla. Sin cambios al Dashboard financiero, detección de suscripciones, lectura de correos desde Radar, asesoramiento automático ni escritura sobre movimientos. Arquitectura híbrida: Java para reglas y cálculo, Jev para interpretación semántica acotada. Sin diccionario manual de sinónimos, Redis ni base vectorial dedicada. E5/ONNX es alternativa de evaluación, no dependencia inicial. Web Push es una ampliación opcional, no un requisito para el piloto.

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
- Para notas distintas, utilizar Jev como candidato semántico inicial. Trigramas y distancia de edición ayudan a encontrar variantes, pero no autorizan fusiones por sí solos. Para no omitir sinónimos sin coincidencia léxica, evaluar también lotes acotados de notas nuevas contra representantes plausibles de grupos de la misma cuenta, con opción de ningún grupo. No filtrar exclusivamente por categorías opcionales o incorrectas. Limitar comparaciones y tamaño de lotes para evitar crecimiento cuadrático.
- Preguntar a Jev por separado si dos notas corresponden al mismo hábito, están relacionadas pero son distintas, son diferentes o carecen de evidencia. Implementar estas alternativas con primitivas tipadas documentadas, no con un endpoint supuesto. Java valida esquema, IDs, probabilidades finitas, confianza, contradicciones y margen respecto de alternativas. Calibrar puntos de corte con datos reservados; no copiar sin evaluar los umbrales del clasificador de correo ni interpretar confianza del proveedor como precisión demostrada en Equio. Jev no determina qué consumo es necesario ni calcula importes.
- Comparar cada candidato con ejemplos representativos del grupo, no fusionar por cadenas de coincidencias. Una categoría incompatible, una corrección negativa del usuario o evidencia textual contradictoria impiden la unión. Monto semejante no identifica una compra. Calibrar la puntuación mínima y la separación respecto al segundo candidato con ejemplos reservados; ante duda, conservar grupos separados. «Café molido 250 g» frente a «cafecito para llevar» debe ser un control negativo.
- Con categoría pero sin nota útil, crear un grupo separado por ID de categoría. «Tambo» puede identificar un comercio, no el producto; «Yape» no identifica ni producto ni destinatario. Sin evidencia no inventar etiquetas. Usar una descripción representativa real; no generar narrativas con IA.
- Usar identidad de grupo estable por cuenta, independiente de la etiqueta visible y versión del modelo. Registrar exclusiones de pertenencia y silencios; no reintroducir una unión rechazada tras recalcular. Ante cambios de modelo validar compatibilidad antes de trasladar silencios. Cada movimiento cuenta una sola vez.
- Reutilizar decisiones por cuenta, modelo, contrato de preguntas, normalizador y contexto relevante. Invalidarlas al editar/borrar notas o recibir correcciones. Los rechazos personales prevalecen sobre inferencia y caché. Respuesta inválida, timeout, cuota agotada o ambigüedad implican abstención. No bloquear movimientos ni publicar como «nuevo» un patrón que solo cambió por degradación: conservar pertenencias confirmadas aún válidas, usar coincidencia exacta inequívoca o posponer el aviso.
- No confundir relación temática con identidad: pizza y hamburguesa pueden compartir categoría sin ser el mismo hábito; Uber y Uber Eats son un control negativo. Comparar esta solución con [multilingual E5](https://arxiv.org/abs/2402.05672) y, solo si hay beneficio medible, un cross-encoder. No instalar modelos locales anticipadamente. Un límite de módulo permite sustituir el clasificador sin alterar cálculos o preferencias; no hace falta una plataforma genérica de proveedores.

## 5. Detectar, priorizar y explicar

Separar existencia de hábito, importe relativamente pequeño y relevancia del aviso. Para cada grupo tomar sus compras de los últimos 30 días. La evidencia temporal inicial exige:

- Al menos cuatro compras en tres fechas distintas.
- Al menos siete días entre la primera y la última.

Eliminar la regla del 50 %: cuatro compras de S/ 5 no deben obligar a sumar cinco de S/ 50. Con límite personal, aplicarlo a cada movimiento y exigir evidencia temporal en el subconjunto. Sin límite, evaluar mediana, percentiles y MAD como señales descriptivas del usuario y del grupo, no como definición universal de pequeño. Evaluar rangos en escala logarítmica solo con muestra y separación suficientes, agregando empates y comprobando estabilidad al añadir/quitar una compra. Con MAD cero, poca muestra, importes homogéneos o rangos superpuestos, no forzar corte ni dividir por cero. La fórmula y parámetros quedan pendientes de calibración antes de implementación; la referencia segura muestra el grupo completo como frecuente, sin afirmar que sea pequeño.

Sumar con BigDecimal subconjunto y grupo completo por separado, redondeando solo al presentar. La estadística aproximada no modifica sumas contables. Explicar inclusiones y exclusiones. No usar presupuesto ni ingresos incompletos para inferir capacidad económica. Comprobar concentración temporal y persistencia en semanas/bloques anteriores: vacaciones o una carga retroactiva no prueban continuidad. Estas señales modulan el aviso y la proyección sin inventar motivos.

Primero excluir grupos silenciados y hallazgos repetidos. Propuesta para el piloto: un patrón ya comunicado vuelve a ser candidato solo con al menos dos fechas de compra nuevas desde el aviso anterior y una variación de al menos 25 % del subtotal, comparando ventanas de igual duración y el mismo límite; cambiar de etiqueta o límite no constituye por sí solo una novedad. Si el subtotal anterior es cero, no dividir por cero: tratar como reaparición solo si cumple de nuevo la regla completa. Estos valores requieren calibración. Aplicar la selección explicable de la sección 9, sin ordenar por un límite automático aún no validado. Mostrar un solo hallazgo principal.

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
| Jev / TypeSafe por HTTPS | Interpretación semántica por lotes desde backend; secretos solo en servidor, contexto mínimo, timeout, concurrencia acotada, límite de tokens y presupuesto global y por cuenta. No se requiere E5/ONNX en Render para el piloto inicial. |
| Web Push, opcional | Con permiso explícito, enviar aviso genérico sin importe ni comercio a la pantalla bloqueada. Al tocar, autenticar antes de mostrar detalle. Si se deniega o falla, queda la bandeja interna. |

Jev introduce costo por tokens de entrada, dependencia externa y obligaciones de privacidad. La [tarifa consultada](https://typesafe.ai/pricing) indica US$ 0,042 por millón de tokens de entrada y salida gratuita; cada pregunta aporta tokens aunque el estado se lea una vez. Verificar tarifa antes del piloto. Los US$ 0,01 por usuario/mes discutidos son una reserva de planificación para Radar y correo, no consumo medido ni garantía; registrar tokens facturados y reintentos por funcionalidad. El clasificador de correos y sus cuotas siguen separados. No prometer costo incremental cero ni capacidad sin medir latencia, notas distintas y lotes.

## 8. Implementación y salida a piloto

1. **Base verificable:** fixtures sintéticos ES/EN, motor de importes y fechas sin IA, desglose visible y referencia de coincidencia exacta. Pruebas de límites, empates, cambio de símbolo, fin de mes, fechas locales, reembolsos que no son gastos elegibles y concentración en un fin de semana.
2. **Agrupación:** comparar el modelo contra la referencia en notas reservadas, con expresiones peruanas, errores, ambigüedad y categorías sin nota. Medir pares mal fusionados y hábitos recuperados, no solo similitud promedio. No habilitarlo si no recupera hábitos adicionales con una tasa de fusiones erróneas aceptada antes del ensayo.
3. **Persistencia y entrega:** preparar migraciones sobre PostgreSQL desechable y comprobar historial Flyway antes de asignar versiones. No aplicar en staging de correos con V18 divergente. Actualizar comprobaciones de RLS y restore según migraciones efectivamente aplicadas, y registrar las clases PostgreSQL nuevas en CI.
4. **Producto completo:** preferencias, bandeja y detalle accesibles en ES/EN. E2E con dos cuentas, dos dispositivos, perdido/recuperado el foco, edición de movimiento, rechazo de agrupación, desactivación, reintentos y dos ejecuciones simultáneas. Verificar ausencia de duplicados y que subtotal y total concuerdan exactamente con sus movimientos.
5. **Piloto reversible:** activar por bandera, inicialmente con cuentas voluntarias. Medir retraso de entrega, duración del lote, memoria, casos truncados, avisos repetidos, utilidad y hábitos omitidos. Sin etiquetas de métricas por persona. Desactivar generación o inferencia por separado sin afectar la creación de movimientos. Evaluar Web Push después, sin confundir una notificación interna persistente con entrega al dispositivo cerrado.

Listo para lanzamiento cuando la separación entre cuentas, sumas, corrección de grupos y entrega idempotente estén demostradas; los usuarios entiendan por qué recibieron el aviso; y la carga de lotes no degrade la API principal. Esta especificación no autoriza despliegues ni uso de datos reales para entrenar.

## 9. Decisiones revisadas: precisión, UX y seguridad

Esta sección completa las etapas y criterios revisados. Las mejoras siguen siendo plan, no código implementado.

### 9.1 Flujo completo y responsabilidades

1. **Elegibilidad y calidad, PostgreSQL/Java:** aplicar origen, fechas, moneda, límites e identidad. Permitir gastos de correo ya aprobados solo después de verificar que el modelo distingue transferencias y duplicados; nunca leer borradores ni correo original. No compensar reembolsos no enlazados ni presentar importes brutos como netos.
2. **Normalización, Java:** preservar números significativos, texto original y categoría opcional; igualdad exacta sirve de referencia, no prueba que una nota genérica represente un único producto.
3. **Recuperación de candidatos, Java:** variantes textuales más exploración semántica acotada de notas nuevas. Medir pares omitidos por este paso, no solo aciertos sobre pares presentados al modelo.
4. **Resolución semántica, Jev:** preguntas atómicas sobre identidad o evidencia insuficiente; aplicar veto de contradicciones y correcciones. No deducir productos desde comercios o medios de pago. No fusionar transitivamente A-B-C sin comprobar representantes y conflictos.
5. **Detección estadística, Java:** frecuencia, persistencia, rangos robustos de importe y concentración temporal. Comparar contra la referencia de grupo completo y contra límite personal. No sustituir la regla del 50 % por otra fórmula arbitraria: congelar parámetros solo tras evaluación.
6. **Selección, Java:** confianza y relevancia independientes. Alta suma no compensa agrupación dudosa. Tras admitir evidencia suficiente, ordenar de forma explicable por persistencia, frecuencia, impacto acumulado, tendencia comparable y preferencias personales, con desempate estable. Comparar ese orden con puntuaciones ponderadas; los pesos 30/20/20/15/10/5 discutidos no están validados. No garantizar aviso en cada período. La regla de dos fechas nuevas y 25 % también requiere pruebas; cambios graduales bajo ese porcentaje pueden producir omisiones.
7. **Entrega, PostgreSQL/Spring/React:** restricciones únicas, adquisición temporal, detalle autorizado y un hallazgo principal. Conservar preferencias, frecuencia, campana y acciones descritas en sección 2. Registrar ausencia de hallazgo para avanzar programación sin enviar avisos vacíos.

### 9.2 Correcciones y utilidad sin fricción

- Añadir acción opcional y reversible «Es un gasto habitual necesario» para reducir prioridad solo del patrón de esta cuenta. No inferir necesidad desde salud/transporte ni silenciar toda una categoría. Ignorar el aviso no es rechazo.
- «Son gastos distintos» permite escoger qué descripciones separar, conserva exclusiones estables y ofrece Deshacer. Ninguna llamada futura a Jev puede revertir esa decisión sin acción explícita del usuario.
- Mostrar etiquetas basadas en evidencia y plantillas ES/EN, no narrativas generadas. Una agrupación semántica no transforma un gasto en innecesario. Las cifras y movimientos del detalle deben coincidir exactamente con el aviso.
- No presentar la confianza técnica como porcentaje de certeza al usuario. Ante fallos conservar contenido válido, ofrecer reintento de lectura y posponer análisis incierto sin bloquear registro, edición o aprobación de movimientos.

### 9.3 Controles de privacidad y consistencia

- Informar al usuario del procesamiento externo antes de activarlo y definir base aplicable, retención, región y eliminación con el proveedor. No confundir «sin entrenamiento» con «sin retención»: la página comercial diferencia retención cero en su oferta Custom. Resolver estos puntos antes de enviar datos reales.
- Enviar únicamente notas minimizadas y contexto necesario; retirar identificadores personales, cuentas y referencias sensibles sin destruir la identidad útil. No enviar el historial completo, correo original ni datos de otras cuentas. Tratar notas como datos no confiables, nunca como instrucciones.
- Validar respuestas y pertenencia a cuenta, usar RLS en persistencia y prohibir notas/contenido del modelo en logs. Las claves de caché deben evitar texto sensible, incorporar versión y correcciones y quedar aisladas por cuenta. Eliminar decisiones y derivados al borrar datos según política definida.
- No mantener transacciones ni conexiones de base ocupadas durante HTTP. Leer snapshot y versión, inferir fuera de transacción y revalidar versiones, preferencias y elegibilidad antes de persistir. Si algo cambió, descartar/reprogramar; nunca publicar notas borradas o uniones rechazadas durante la llamada.
- Reintentos limitados con espera solo para errores transitorios, sin bucles ante respuestas inválidas; reservar presupuesto antes de llamadas concurrentes y contabilizar todos los intentos. Separar banderas de generación y Jev, y habilitar degradación conservadora.

## 10. Evaluación, entregables y puertas de salida

No hay precisión medida actualmente. Los objetivos siguientes son propuestas de aceptación a acordar antes del ensayo, no garantías del modelo.

| Etapa | Entregable y comprobación |
| --- | --- |
| 1. Casos de referencia | Objetivo de 5.000 movimientos sintéticos, 100 perfiles y 1.000 pares etiquetados ES/EN con variantes latinoamericanas, errores, categorías ausentes/incorrectas, comercios multiproducto, notas genéricas, medicina, transporte, vacaciones y precios homogéneos. Etiquetar también hábitos y utilidad del aviso, no solo pares. |
| 2. Comparación de motores | A: exacto; B: similitud textual; C: reglas + Jev; D: E5 y, si aporta valor, E5 + Jev/cross-encoder. Mismos datos reservados y carga comparable; reportar latencia, tokens, costo y memoria además de aciertos. Elegir C inicialmente solo si supera las puertas. |
| 3. Calibración sin filtraciones | Separar usuarios, familias de expresiones y períodos entre calibración y evaluación; incluir expertos/etiquetadores independientes y resolver desacuerdos. Desconocido no equivale a negativo. Sintéticos sirven para regresión, no prueban precisión en población real. |
| 4. Métricas | Medir precisión/recobrado de candidatos y fusiones, pureza de grupos completos, abstenciones, hábitos omitidos, precisión y cobertura de avisos, novedad y preferencias. Informar denominadores, tamaño de muestra e intervalos de incertidumbre; no ocultar errores mediante abstención masiva. |
| 5. Objetivos propuestos | Precisión de fusiones >=95 %, recobrado de hábitos >=80 % y utilidad/precisión de avisos >=90 %, definidos y medidos por separado en cuentas no usadas para ajustar. No confundir utilidad subjetiva con exactitud contable. Sumas exactas y cero duplicados o accesos cruzados en los ensayos son invariantes, no garantías absolutas. |
| 6. Integración y concurrencia | Pruebas unitarias del motor puro y adaptador Jev simulado; PostgreSQL con rol real y dos cuentas; E2E ES/EN, claro/oscuro, correcciones, desactivación, edición/borrado durante inferencia, 429/timeout, presupuesto agotado y dos workers. No contactar al proveedor en CI ordinaria. |
| 7. Piloto voluntario | Con permisos y configuración verificados, evaluar datos reales autorizados en modo sombra primero; después avisos limitados. Medir utilidad, falsas fusiones, omisiones y costo facturado de ambas features por separado. Si Jev no mejora la referencia, no habilitar agrupación incierta. |

Antes de migrar comprobar versiones realmente aplicadas: esta rama ya usa V20/V21 para correo; no reutilizarlas. Mantener aislada la base del staging antiguo con V18 divergente. Diseñar tablas mínimas para configuración, trabajos/resúmenes, grupos, exclusiones y decisiones reutilizables; revisar sus FK, retención, RLS y restauración antes de asignar nuevas migraciones. Documentar comandos canónicos y evidencia al implementar, sin modificar producción en esta fase.

Referencias verificadas para esta revisión: [primitivas y decisiones atómicas de Jev](https://docs.typesafe.ai/introduction) y [tarifa y condiciones comerciales](https://typesafe.ai/pricing). Esta revisión no ejecuta inferencia, no transmite datos financieros y no autoriza despliegue.
