# Radar de gastos frecuentes: historial de implementación y pruebas

**Alcance:** Radar de Equio, desde el piloto inicial hasta D004. Incluye los datos sintéticos cargados en PostgreSQL local, las corridas reales de Jev desde la vista de pruebas y las comprobaciones automatizadas. El webhook de Postal y la captura de gastos por correo no forman parte de esta validación.

**Estado de la fuente:** rama `feature/spending-radar`. La base en Git está en `e318b7c` (documentación y CI), sobre `742ab5c` (piloto backend) y `0af4173` (preferencias y avisos en frontend). Parte de la evolución posterior, incluida la vista local, V24 y el contrato Jev v6, está en el árbol de trabajo y no debe atribuirse a esos commits ni darse por desplegada. Las corridas históricas no siempre anotaron el SHA exacto; las identificamos por ventana, salida y configuración conocida.

- [Especificación vigente](SPENDING_RADAR_SPEC.md): reglas de producto y contrato técnico.
- [Plan de implementación](SPENDING_RADAR_PLAN.md): alcance, despliegue y validación propuesta.
- [Reporte del piloto inicial](SPENDING_RADAR_IMPLEMENTATION_REPORT.md): arquitectura, cambios originales y comprobaciones de esa versión.
- [Protocolo reproducible](#cómo-repetir-una-prueba-local) e [inventario de SQL](#datos-y-archivos-de-inserción).

## 1. Qué se estaba probando

1. **Identidad del hábito.** Comprobar si distintas notas representan la misma compra recurrente; no unir por categoría, precio parecido, comercio o contexto general.
2. **Cálculo.** Aplicar el límite a cada compra, conservar el total del grupo por separado y no contabilizar dos veces ningún movimiento. La ventana principal son 30 días hasta ayer en la zona del usuario, con dos bloques de 30 días previos para continuidad.
3. **Aviso.** Un grupo bien construido no es automáticamente un buen aviso. Hoy se exige, entre otros filtros, al menos 4 compras incluidas, 3 días distintos y 7 días entre extremos. El mínimo de historial se comprueba por separado. El ranking actual prioriza los no marcados necesarios, la continuidad, los días distintos, el subtotal y el crecimiento positivo. No completa el top 3 si no hay tres candidatos. «No mostrar este patrón» lo excluye; «Es un gasto habitual necesario» reduce su prioridad, no es un veto. «Son gastos distintos» alimenta las exclusiones.
4. **Uso de Jev.** Medir qué pares se recuperan, cuáles se envían, cuáles superan umbrales y cuáles terminan juntos. Los tokens reportados y estimados son medidas distintas; ninguno debe confundirse con dólares ni con el número de clics en la vista local.

## Datos y archivos de inserción

| Conjunto | Cuenta usada o requerida | Tamaño de la carga sintética | Carga, preparación y limpieza |
|---|---|---:|---|
| D001 | `2` | 619 movimientos del lote, hasta 90 días. La cuenta podía tener gastos previos: 619 no es el total de su historial. | [01: cargar](../../backend/scripts/radar-local/01_cargar.sql), [03: categorizar opcionalmente](../../backend/scripts/radar-local/03_categorizar.sql), [02: retirar el lote](../../backend/scripts/radar-local/02_retirar.sql). |
| D002 inicial | `4` en la prueba; el script exige confirmar el ID, distinto de `2`. | 57 movimientos: 55 gastos y 2 ingresos. | [Cargar](../../backend/scripts/radar-local/Radar_D002_cargar.sql), [retirar el lote base](../../backend/scripts/radar-local/Radar_D002_retirar.sql). |
| D002 ampliado | `4`, con los 57 movimientos anteriores registrados. | +372 movimientos; total de los dos lotes: 429, con 420 gastos y 9 ingresos. | [Añadir ampliación](../../backend/scripts/radar-local/Radar_D002_ampliar.sql), [retirar solo ampliación](../../backend/scripts/radar-local/Radar_D002_retirar_ampliacion.sql). Para retirar ambos lotes, retirar primero la ampliación. |
| D003 | Cuenta desechable vacía; configurar ID y correo. El cargador excluye `2` y `4`. | 333 movimientos: 327 gastos, 6 ingresos. Ventana inicial: 165 gastos y 4 ingresos, antes de filtros. | [Cargar](../../backend/scripts/radar-local/Radar_D003_cargar.sql), [referencia con casos y subtotales](../../backend/scripts/radar-local/Radar_D003_validacion.md). No hay SQL específico de retiro. |
| D004 | `6`, cuenta desechable vacía; configurar el correo. | 511 movimientos: 504 gastos y 7 ingresos. Ventana inicial: 250 gastos y 4 ingresos, antes de filtros. | [Cargar](../../backend/scripts/radar-local/D004_cargar.sql), [referencia con casos y subtotales](../../backend/scripts/radar-local/D004_validacion.md). No hay SQL específico de retiro. |

Se incorporaron a `backend/scripts/radar-local/` las copias de D002 y D003 que antes solo estaban en `.local`. El contenido de los SQL es el mismo, salvo normalización de finales de línea. No se incluyeron credenciales, correos de cuenta ni exportaciones de una base. Los SQL son **fixtures manuales**, no migraciones Flyway. No ejecutar scripts de retiro para volver a lanzar una simulación: esta no reinserta datos. No usar D002, D003 o D004 sobre una cuenta con historial real ni ejecutar el lote 03 sobre D002–D004.

| Conjunto | Categorías que debe preparar el operador |
|---|---|
| D001 | Solo para el 03: Comida, Mercado, Servicios y Transporte (el SQL admite alias). El 01 carga notas sin categoría; el 03 aplica una asignación conocida, no infiere toda categoría ni debe convertir las notas ambiguas en categorías inventadas. Exige el lote original completo y no editado. |
| D002 inicial | Comida, Mercado, Transporte, Educación. |
| D002 ampliado | Las de D002 más Servicios, Salud, Hogar y Ocio. |
| D003/D004 | Comida, Mercado, Transporte, Educación, Servicios, Ocio y Salud. |

## 2. Evolución de las pruebas

### 2.1 Piloto: cargos pequeños, detalle y primeras notas cortas

- **Control contable en la interfaz:** 6 compras de café de S/ 10 y 2 de S/ 22, con límite de S/ 15. El subtotal fue S/ 60 y el total del grupo S/ 104. Las dos compras grandes siguieron en Historial como excluidas. La prueba no mide semántica.
- **Calibración inicial de variantes:** una corrida con movimientos del usuario dejó café, capuchino y latte separados. La tabla de decisiones mostraba `shadow_only=true` y ninguna unión aceptada entre las tres decisiones mostradas; la única `SAME_HABIT` de esa consulta tenía probabilidad 0,36 y confianza 0,15. El contador de peticiones de TypeSafe, por sí solo, no identificaba a qué par correspondía cada llamada ni si una fusión podía publicarse.
- **Fixture corto tras el ajuste de instrucciones:** «Cafés y café molido» mostró sin IA café S/ 60, latte S/ 22 y capuchino S/ 24 separados. Con Jev, los tres sumaron **S/ 106 en 10 compras**; dos compras de café molido por S/ 28 se mantuvieron aparte, sin evidencia suficiente para un aviso. Esta era una prueba ilustrativa de una compra preparada frente a un insumo; el caso figuraba en las instrucciones y no es una validación independiente.

### 2.2 D001: historial grande, categorías y discrepancias de cuota

**Objetivo:** probar «Mis movimientos» con notas variadas, abreviaturas, faltas y gastos genéricos, en vez de depender de casos fijos de la pantalla. Las primeras corridas mezclaban notas sin categoría y rubros poco informativos. Se creó el SQL 03 para añadir categorías conocidas a parte del lote y separar el efecto de categorizar del de cambiar el motor.

| Evidencia | Resultado |
|---|---|
| Exploraciones en la ventana 15 nov.–14 dic. de 2026 | Una versión estimó 4.786 frente a 13.032 tokens de **entrada**; otra, 4.191 frente a 11.769 de entrada. Son versiones del estimador anterior: no comparar esas cifras como totales entrada + salida. |
| Interrupciones de la reserva | Hubo corridas con 1.048 estimados y 2.941 de entrada, y después otra con **0 lotes** en 16 nov.–15 dic. con «cuota o permiso no disponible». En la cuenta 2 se registraron 63.969 tokens reportados frente a 44.030 reservados en diciembre. No era evidencia de un límite diario de Jev. |
| R001 / R002, ventana 16 nov.–15 dic. | Sin IA y con Jev para el mismo historial. Jev juntó variantes de agua, galletas y pan, pero café quedó fragmentado. El candidato siguió siendo **pasaje: 10 compras, S/ 25**. |
| Consumo R002 | 4 lotes, **11.809 estimados / 11.674 reportados** (10.107 entrada, 1.567 salida). De 676 pares visibles, 27 se evaluaron; 376 quedaron fuera por presupuesto y 273 por prioridad. 9 pasaron umbrales y 18 no. Esto mide cobertura de la cola visible, no precisión. |

**Aprendizaje:** un grupo separado puede deberse a falta de categoría, falta de recuperación, presupuesto, reserva mensual o dictamen de Jev. El diagnóstico necesita reportar esas etapas. Se pasó de estimar casi solo el texto a contabilizar también el costo fijo de cada pregunta y lote, y a comparar con los tokens de entrada/salida devueltos.

### 2.3 D002 inicial: casos etiquetados en Perú

**Objetivo:** medir aciertos y negativos antes de crecer el historial, con categorías y un límite fijo de S/ 15. Hubo una primera carga bloqueada por el SQL al faltar Radar activo con ese límite. Se corrigieron las preferencias antes de insertar.

| Caso | Sin IA | Con Jev, R004 |
|---|---|---|
| Emoliente y dos variantes | `emoliente` 4 por S/ 16; las otras notas aparte. | 8 por **S/ 35**; mismo candidato al aviso, mejor subtotal. |
| Tamal / tamalito | 5 por S/ 30; variante aparte. | 7 por **S/ 43**. |
| Combi a la chamba / pasje combi al trabajo | 5 por S/ 12,50; variante aparte. | 7 por **S/ 17,50**. |
| Controles | Chicha de feria: 6 en 2 días, sin aviso; Tambo genérico, sin aviso; cancha serrana S/ 60 incluido y S/ 75,01 total. | Se mantuvieron; emoliente instantáneo en bolsa quedó separado del preparado, y arroz por encima del límite no entró al subtotal. |

**Consumo:** 3 lotes; **7.588 estimados / 7.486 reportados** (6.528 + 958). 17 de 39 pares visibles se evaluaron: 5 aprobaciones y 12 que no pasaron; 22 quedaron por baja prioridad. Las cinco aprobaciones incluyen comparaciones redundantes entre variantes de emoliente y no equivalen a cinco hábitos.

### 2.4 D002 ampliado: selección, segunda pasada y más presupuesto

**Objetivo:** mantener el núcleo de D002 y añadir más ruido, variantes y negativos: corredor, café con notas largas, pan con palta, transporte, mercado, gastos genéricos y ocio. Parte de la redacción era deliberadamente extrema. Sirve para presión de carga, no para estimar precisión sobre usuarios reales.

Corridas con Jev registradas en **16 nov.–15 dic. de 2026**. Primera/segunda contabilizan preguntas, no fusiones. «Lotes» significa lotes lógicos, no intentos HTTP.

| Corrida | Primera / segunda | Lotes | Estimados / reportados | Resultado observado |
|---|---:|---:|---:|---|
| R006, 12.000 | 26 / sin segunda desglosada | 4 | 11.600 / 11.383 | Emoliente 8 por S/ 35; tamal se conservó; el par de combi quedó fuera por presupuesto. 265 pares fuera por límite y 329 por prioridad. |
| 15.000, segunda desactivada | 33 / 0 | 5 | 14.728 / 14.433 | 20 pasaron umbrales. «Combi a la chamba» se unió a «corredor azul», error de identidad en el fixture. Aviso candidato por S/ 30. |
| 15.000, segunda activada | 30 / 3 | 6 | 14.945 / 14.637 | 1 confirmación, 2 no superaron revisión. Emoliente S/ 35; quedaron pendientes alternativas por presupuesto. No es un A/B sobre exactamente los mismos pares. |
| 20.000, ampliación del presupuesto | 38 / 6 | 7 | 19.731 / 19.224 | Las 6 revisiones no pasaron y volvió a entrar la unión combi–corredor por la primera pasada. Subir tokens por sí solo no corrigió el error. |
| Revisión por impacto, corrida parcial | Sin desglose suficiente | 1 | 3.504 / 3.212 | El resto mostró «cuota o permiso no disponible». Global y usuario mantienen presupuestos separados. No usar como medida de mejora. |
| Revisión por impacto, otra corrida completa | No consta desglose comparable | 6 | 19.485 / 17.735 | Variantes de emoliente/corredor siguieron dando decisiones dispares. No inferir éxito por número de lotes. |
| Priorización con señales locales y confirmaciones | 32 / 13 | 6 | 19.909 / 17.239 | 5 confirmaciones y 8 que no superaron revisión. Avisos de S/ 25,50, S/ 25 y S/ 84. `emolinte` perdió una unión plausible tras caer de 97 % a 85 % en revisión. |

**Aprendizaje:** ni la confianza alta de la primera pasada ni un presupuesto más amplio justifican retirar los vetos. Se cambió de «segunda opinión solo para duda inicial» a revisar también una fusión que altera los avisos. Para el siguiente conjunto se redujeron frases largas, typos artificiales y variantes excesivas; se mantuvieron controles de dialecto y notas ambiguas.

### 2.5 D003: notas cortas y conflictos entre grupos

**Objetivo:** 1–3 palabras por nota, pocas variantes por hábito, convivencia de tildes/mayúsculas/abreviaciones, compras al límite y negativos difíciles. Los 11 casos positivos se etiquetaron de antemano, pero cuatro equivalencias dependen de conocer la intención generada y pueden ser ambiguas en uso real.

| Corrida | Ventana | Sin IA / con Jev, casos correctos | Jev: primera / segunda · uso |
|---|---|---|---|
| Antes de resolver conectores localmente | 16 nov.–15 dic. | 0 / 3 de 11: pan con palta, café molido y copias con Jev. | 43 / 2 · 7 lotes · 19.819 estimados, 17.246 reportados. |
| Después de resolver conectores y actualizar Jev | 17 nov.–16 dic. | 2 / 4 de 11: jugo y pan con palta localmente; Jev añade café molido y copias. | 43 / 2 · 7 lotes · 19.821 estimados, 18.600 reportados. |

- Hallazgo anterior: «jugo de naranja / jugo naranja» obtuvo 100 % y «jugo de naranja / café» 94 %, ambos con etiqueta positiva y puntuaciones suficientes. La diferencia de 6 puntos no alcanzó los 8 requeridos para elegir un grupo rival; **no se juntó el jugo con el café**, pero tampoco se recuperó la pareja correcta.
- Evolución: la nueva regla local agrupó **7 jugos por S/ 50,50** y **8 panes con palta por S/ 49,50**, sin incluir jugo en caja ni pan con pollo. Jev agrupó las compras de café molido por S/ 56 y las copias por S/ 15,50.
- Los nueve pares positivos que quedaban fueron enviados en la segunda corrida. `combi / pasaje combi` y `café / americano` no superaron la revisión. El top 3 fue **menú S/ 121, café S/ 55,50 y combi S/ 22,50** en ambas variantes de la corrida actual.
- La mejora observada viene del motor local. No atribuir los 4 aciertos a Jev, ni presentar como A/B estricto dos corridas con la ventana desplazada un día.

### 2.6 D004: Jev cambia avisos, pero hay falsos negativos

**Ventana:** 17 nov.–16 dic. de 2026. Se etiquetaron 8 grupos positivos, 4 parejas ambiguas y controles de separación, elegibilidad y cálculo.

| Grupo positivo | Sin IA | Con Jev |
|---|---|---|
| Sánguche de pollo, S/ 62 | Sí, local | Conservado |
| Agua con gas, S/ 29 | Sí, local | Conservado |
| Mototaxi, S/ 39 | No | `SAME_HABIT` al 64 %, no pasó |
| Estacionamiento/parqueo, S/ 45 | No | Jev lo marcó relacionado pero distinto al 70 % |
| Bicicleta pública, S/ 36 | No | 97 % → 96 % en revisión por impacto; unión final |
| Helado de lúcuma/helado, S/ 54 | No | 81 % → 95 % en revisión por incertidumbre; unión final |
| Impresión de separatas, S/ 20 | No | 82 % → 83 %; no confirmó |
| Chifles salados/chifles, S/ 42 | No | 90 % → 54 % en revisión por impacto; falso negativo |

- **Controles:** no se observó fusión de pollo con pavo, helado preparado con helado en caja, mototaxi con lavado, agua con gas con bidón, ni recarga de transporte con saldo de celular. Tambo siguió sin identificar un producto y seis mazamorras en dos días no dispararon un aviso. Anticuchos: S/ 30 incluidos y S/ 45,01 total. Los ambiguos quedaron separados: gasolina/combustible y recarga/saldo se evaluaron sin fusión; limonada/refresco y pan con huevo/desayuno quedaron fuera por el límite. Esto último no es un acierto de clasificación de Jev.
- **Selección:** 55 grupos visibles sin IA y 53 con Jev. Los tres avisos pasaron de sánguche S/ 62, agua S/ 29 y mototaxi S/ 24 a sánguche S/ 62, helado S/ 54 y bicicleta S/ 36. El cambio prueba impacto del agrupamiento en el ranking, no utilidad percibida ni ahorro.
- **Consumo:** 7 lotes, **19.951 estimados / 18.711 reportados** (16.088 entrada y 2.623 salida). Primera pasada: 39 pares, 6 lotes, 17.262 estimados; segunda: 6 pares, 1 lote, 2.689 estimados. Confirmó 2 y dejó separados los otros 4. Se omitieron 62 pares por límite y 149 por prioridad.
- **Diagnóstico de cola:** los seis positivos restantes sí llegaron a Jev. Aumentar tokens no corrige por sí solo los cuatro falsos negativos. Aun así, 12 de 39 preguntas iniciales tuvieron `cafe pasado` como referencia: un motivo para diversificar la exploración sin llenar cupos con otros pares irrelevantes.

### 2.7 Qué puede concluirse de la comparación

| Última corrida por conjunto | Correctos sin IA | Correctos con Jev | Cobertura con Jev | Fusiones erróneas observadas en los casos revisados |
|---|---:|---:|---:|---:|
| D003 | 2/11 | 4/11 | 36,4 % | 0 |
| D004 | 2/8 | 4/8 | 50,0 % | 0 |
| D003 + D004, descriptivo | 4/19 | 8/19 | 42,1 % | 0 |

Cobertura es **grupos esperados completos / grupos positivos etiquetados**. No se cuentan pares redundantes, separaciones ambiguas ni distintas versiones del mismo conjunto como observaciones independientes. Estas cifras no estiman precisión del producto: hay pocas fusiones, notas diseñadas por nosotros, dos ventanas que cambiaron entre versiones y ninguna encuesta de avisos. No hay resultado de precisión real para México, Colombia, Argentina, inglés ni notas mixtas. D001 y D002 permiten diagnóstico y regresión, pero no se suman al denominador de D003/D004. Buscamos medir por separado la exactitud de las fusiones, la cobertura de grupos y la utilidad del aviso.

## 3. Cambios de código y por qué se hicieron

| Cambio | Problema observado | Implementación y límites |
|---|---|---|
| Piloto persistente | Necesidad de detectar y notificar sin modificar movimientos. | V22 crea persistencia del Radar y reglas de acceso por cuenta; V23 conserva probabilidades y confianza para reutilización segura. Coordinador programa, invalida y guarda los resultados; UI de preferencias, bandeja y detalle. |
| Vista local | Esperar el planificador, editar fechas por SQL o usar cuentas nuevas para repetir una comparación demoraba el ensayo. | `RadarPreviewController`, `RadarPreviewService` y `RadarPreview.tsx`: «Mis movimientos» o fixtures cortos, sin IA o con Jev, solo en desarrollo, con cuenta permitida. La vista no publica avisos, no modifica movimientos ni lee/escribe caché semántica; con Jev sí reserva cuota. No equivale a activar el Radar de producción. |
| Estimación y contabilización | La estimación antigua se quedaba por debajo de lo reportado; la reserva mensual impedía posteriores corridas. | `RadarEvidenceSanitizer`, `RadarProperties`, `RadarEvaluationCoordinator` y `SpendingRadarRepository`: estimación con 220 por lote, 390 por pregunta y redondeo superior de caracteres filtrados / 2; reconciliación con uso informado, cuota de usuario y global. Evolución del presupuesto de prueba: 12.000 → 15.000 → 20.000. No es un tope de factura; reintentos y uso no informado limitan la comparación. |
| Búsqueda y priorización | Parejas correctas no se enviaban, o se gastaban lotes en candidatos irrelevantes. | `CandidateRetriever` y `RadarSemanticOrchestrator`: índice de palabras/trigramas y señales de similitud; candidatos textuales y de contexto; frecuencia de términos, mediana de precio, horario, compatibilidad de categoría y dispersión temporal para ordenar; cola global y lotes de hasta 8. Estas señales no son una autorización para unir ni se envían como importes/horarios a Jev. En D004 aún se observó concentración en un grupo frecuente. |
| Evidencia y segunda pasada | Confianza alta podía unir servicios distintos; una nota dudosa podía esconder una unión correcta. | `JevHabitClient`, `SemanticHabitClient` y `SemanticMergePolicy`: separar compra concreta, variante intercambiable, compra distinta y evidencia insuficiente; petición independiente. Umbral inicial 0,90 de probabilidad, 0,85 de confianza y 0,15 de margen; revisar positivos inciertos desde 0,80 con apoyo local, fusiones que alteran los avisos y rivales separados por menos de 0,08. Confirmación exige al menos 0,92 más los controles normales. Si falta evidencia o cuota, no unir por descarte. Los umbrales no se redujeron. |
| Resolución local de conectores | «jugo naranja» competía innecesariamente en Jev y una opción rival bloqueaba la unión correcta. | `RadarWordingResolver` y `SpendingTextNormalizer`: dos palabras literales en el mismo orden, frente a una única variante con `de`, `con`, `of` o `with`. Respeta categorías incompatibles, cantidades, puntuación, exclusiones y preferencias. Conserva miembros y una identidad estable con preferencia al historial. Los grupos locales ya resueltos no ocupan cupos de exploración puramente contextual. No es un lematizador ni una regla general de palabras contenidas. Análisis `v3`; preguntas `v6` y `v6-review`. |
| Hasta tres avisos | Un único ganador ocultaba otros hábitos válidos. | `RadarCandidateSelector`, `RadarEvaluationCoordinator` y [V24](../../backend/src/main/resources/db/migration/V24__radar_top_three.sql): hasta tres posiciones y un patrón por periodo, sin duplicar posición ni patrón, preservando las notificaciones previas. Las preferencias, novedades y evidencia se evalúan por grupo. La vista muestra ganadores simulados y el motivo de revisión. |

**No implementado en esta evolución:** embeddings, reranker híbrido, sinonimia regional general, morfología para fusionar singular/plural, inferencia automática de necesidad ni cambios de cadencia de producción. La segunda pasada no se reemplaza por un promedio de puntajes. La entrada por correo y sus credenciales siguen separadas.

## 4. Pruebas de código y de integración

| Evidencia histórica | Lo que acredita |
|---|---|
| Reporte del piloto: Maven 180 pruebas ejecutadas, 10 omitidas; empaquetado correcto. | Base funcional y regresiones generales en esa versión. Las pruebas PostgreSQL requieren `TEST_PG_JOBS=true`; un resultado con omitidas no las certifica. |
| Suite sintética: 5.000 movimientos, 100 perfiles y 1.000 pares. | Invariantes de importes y ausencia de duplicados en datos deterministas con Jev simulado; no acredita precisión del proveedor. |
| Validación adicional del piloto en PostgreSQL 18 desechable, Flyway hasta V23, 55 pruebas seleccionadas; E2E Chromium y checks frontend consignados en el reporte. | Esquema, RLS, persistencia y flujos de preferencias/aviso en el alcance del ensayo. No implica que CI completa, restauración ni staging hayan pasado. |
| Último ajuste local de agrupación: 27 pruebas focalizadas, TypeScript y 708 claves ES/EN. Contraste adicional sin red con 420 gastos de D002 ampliado y 327 de D003. | Regresión de conectores, identidad y exclusiones; selección, umbrales y abstención por conflicto con las puntuaciones registradas de D003 cuando no hay cuota para revisar. No se llamó a Jev en esa comprobación. |
| D001–D004 desde la UI local. | Comportamiento histórico del Jev real con datos sintéticos; D004 no certifica notificación programada, concurrencia ni migración V24 en staging. |

Para continuar la verificación, revisar `RadarWordingResolverTest`, `CandidateRetrieverAndPolicyTest`, `RadarSemanticOrchestratorTest`, `SpendingPatternAnalyzerTest`, `RadarCandidateSelectorTest`, `SpendingRadarPostgresTest` y `equio_frontend/e2e/spending-radar.spec.ts`. No usar `RADAR_LIVE_FIXTURE=true` en CI de rutina.

## Cómo repetir una prueba local

1. Confirmar la rama, la revisión y los cambios locales. Verificar que el datasource de desarrollo va a `equio` **local**. No usar Render/Neon ni una cuenta real. Usar PostgreSQL y backend de la misma versión de esquema.
2. Si se parte de una cuenta vacía, entrar en Equio, seleccionar PEN, activar frecuencia del Radar, fijar el límite en S/ 15, crear las categorías y dar consentimiento para Jev si se va a comparar. Preparar la referencia antes de ver el resultado.
3. Detener el backend. Abrir en pgAdmin el SQL indicado para el conjunto, completar ID y correo **solo cuando el archivo los requiera** y ejecutar el bloque entero. Verificar el conteo y la ventana en **Messages**. Para historial ya cargado, omitir la inserción. Las fechas son relativas al día de carga; un día distinto puede alterar la ventana de 30 días.
4. Arrancar backend y frontend con las variables de abajo. Para otros conjuntos sustituir el ID de ejemplo por el de la cuenta correspondiente. Mantener la API key `EQUIO_RADAR_JEV_API_KEY` en la configuración privada del backend, nunca en el script, en Vite ni en el informe.

```powershell
# Backend, desde la raiz del repo; conservar la configuracion privada de PostgreSQL local.
cd .\backend
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:APP_INSIGHTS_RADAR_API_ENABLED = 'true'
$env:APP_INSIGHTS_RADAR_LOCAL_PREVIEW = 'true'
$env:APP_INSIGHTS_RADAR_ALLOWED_USER_IDS = '6'
$env:APP_INSIGHTS_RADAR_GENERATION_ENABLED = 'false'
$env:APP_INSIGHTS_RADAR_JEV_ENABLED = 'true'
$env:APP_INSIGHTS_RADAR_JEV_SHADOW_ONLY = 'true'
$env:APP_INSIGHTS_RADAR_JEV_SECOND_PASS = 'true'
$env:APP_INSIGHTS_RADAR_MAX_TOKENS_PER_RUN = '20000'
$env:APP_INSIGHTS_RADAR_USER_MONTHLY_TOKENS = '300000'
$env:APP_INSIGHTS_RADAR_GLOBAL_MONTHLY_TOKENS = '2000000'
.\mvnw.cmd spring-boot:run
```

```powershell
# Frontend, en otra terminal desde la raiz del repo.
cd .\equio_frontend
$env:VITE_API_BASE_URL = 'http://localhost:8081/api/v1'
$env:VITE_SPENDING_RADAR_ENABLED = 'true'
$env:VITE_RADAR_LOCAL_PREVIEW = 'true'
npm run dev
```

5. Iniciar sesión con la cuenta de prueba. En **Preferencias → Resumen de gastos frecuentes → Pruebas locales del Radar → Mis movimientos**, ejecutar **Reevaluar sin IA** y después **Simular con Jev** en la misma ventana. La vista puede mostrar las uniones hipotéticas de Jev aun en sombra; esto no publica sus avisos. Para comparar con/sin segunda pasada, cambiar solo `APP_INSIGHTS_RADAR_JEV_SECOND_PASS`, reiniciar el backend y registrar que el reparto de presupuesto puede alterar qué pares llegan.
6. Guardar ambas salidas, ventana, modelo, versión del prompt, configuración, lotes, estimados, entrada y salida. Por par registrar el motivo de no envío o la decisión de cada pasada, membresía final y efecto en el aviso. Para cuota, diferenciar el presupuesto de una corrida, la reserva mensual de la cuenta, la global y el saldo/límites del proveedor. Los 300.000 y 2.000.000 son overrides **solo locales** de D004; por defecto son 75.000 y 1.000.000. No borrar contadores ni asumir que una denegación local es un límite diario de Jev.

## 5. Pendientes y próxima prueba

1. **Separar recuperación y decisión.** Medir qué pares positivos se recuperan, se envían y terminan juntos. Diversificar candidatos por referencia y recuperar plurales, abreviaturas y términos contenidos como señales antes de convertirlos en reglas de unión. **No** fusionar por coincidencia de palabras, categoría o precio.
2. **Medir discrepancias.** Contrastar la revisión que recuperó helado, la que confirmó bicicleta y la que perdió chifles. Mantener los umbrales y 20.000 tokens hasta contar con comparaciones controladas. Evaluar los negativos cercanos junto a cada nueva regla, y separar decisión de publicación cuando la unión cambia el top 3.
3. **Validar generalización.** Congelar nuevos conjuntos y sus etiquetas antes de correr el motor. Separar equivalencias claras, ambiguas y negativas; usar notas de otros países e inglés, con una parte reservada que no se use para ajustar instrucciones ni ranking. Repetir bajo la misma ventana, modelo y configuración para medir variación.
4. **Medir relevancia.** No etiquetar todo transporte o salud como innecesario. Medir si una persona considera útil cada aviso y si la retroalimentación mejora los siguientes. Los objetivos de 95 % de precisión y 80 % de cobertura siguen siendo metas, no resultados actuales.

**Evidencia de referencia:** D001 y D002 inicial/ampliado están desglosados en los libros locales [Registro D001/D002](../../.local/Registro_pruebas_Radar_D001_D002_resultados.xlsx) y [Registro D002 ampliado](../../.local/Registro_pruebas_Radar_D002_ampliado.xlsx), no versionados. Los ensayos posteriores proceden de las salidas pegadas de la vista local; el detalle canónico de los casos esperados se conserva junto a los cargadores de D003 y D004.
