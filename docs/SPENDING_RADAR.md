# Radar de gastos frecuentes: motor local y evaluación de LLM ligeros

**Corte: 29 de diciembre de 2026.** Documento único del Radar. [Resultados anteriores](#historial) · [Prueba de modelos](#comparador) · [Datos y carga SQL](#datos) · [Configuración](#configuracion). Los SQL son fixtures ejecutables, no nuevas fuentes de criterios. No mezclar con [captura por correo](EMAIL_CAPTURE.md).

## Decisión

Retirar Jev del Radar. **No hay ganador LLM medido.** El caso más fuerte para cambiar es la inestabilidad y la baja cobertura, no que todas las uniones hayan fallado. En D005 v8 hubo 6 aciertos semánticos de 10 esperados y una unión indebida; los otros 8 aciertos eran locales. Aumentar la cuota no arregla una decisión incorrecta con suficiente presupuesto. No transferir probabilidades, cachés ni consentimientos de un proveedor a otro.

- **Hoy:** Equio agrupa y notifica solo por reglas en el servidor. Conserva el límite, la frecuencia, la lista de usuarios habilitados, hasta tres avisos y la corrección manual. No hay un LLM activo sobre cuentas ni envíos de notas reales. Sin panel temporal, consentimiento Jev, endpoint de previsualización, cliente, cuotas ni segundas pasadas Jev en la aplicación. No se modifican las migraciones Flyway V22–V24, las tablas históricas, los movimientos ni los avisos ya generados.
- **Implementado para comparar:** programa local separado, una petición opcional por ejecución con notas sintéticas congeladas. La salida es evidencia para desarrollo, nunca una autorización para unir, avisar o modificar dinero. No se necesita base de datos para esta prueba.
- **Recomendación:** empezar por Haiku 5.5 y Luna como rivales directos, GPT-5 nano como referencia de bajo coste y Gemini 3.1 Flash-Lite como alternativa independiente. Añadir 3.5 para estudiar continuidad. Mantener reglas si nadie supera los controles. No desarrollar cinco integraciones productivas ni encadenar servicios antes de tener resultados.

## Algoritmo vigente

1. El usuario activa el resumen en Preferencias, elige semanal, cada 14 días, mensual o desactivado, zona horaria y límite opcional por compra. La API exige acceso piloto. El planificador reclama vencimientos con arrendamiento; toma una fotografía aislada por usuario y trabaja fuera de la transacción. Ver [coordinador](../backend/src/main/java/com/equio/backend/insights/services/RadarEvaluationCoordinator.java).
2. Último día local cerrado, tres bloques consecutivos de 30 días; el más reciente determina el aviso. Solo gastos elegibles, no ingresos ni borradores; aprobados por correo excluidos por defecto. Histórico mínimo de 10 gastos y 14 días entre extremos, máximo 2.000; no truncar silenciosamente. Comparar solo con límite compatible con la moneda del perfil.
3. [Normalizar](../backend/src/main/java/com/equio/backend/insights/domain/SpendingTextNormalizer.java) y construir grupos exactos por identidad de nota; el respaldo por categoría no identifica productos. [Resolver variantes](../backend/src/main/java/com/equio/backend/insights/domain/RadarWordingResolver.java) de conectores, plurales y prefijos de tarifa compatibles, con vetos por ambigüedad, preferencias y separaciones. No inventar que dos pagos al mismo comercio son el mismo producto.
4. [Analizar](../backend/src/main/java/com/equio/backend/insights/domain/SpendingPatternAnalyzer.java) el subconjunto que no supera el límite inclusivo y no está separado: al menos 4 compras, 3 fechas y 7 días entre extremos. Sumar con BigDecimal; mostrar subtotal y grupo completo. Sin límite, describir frecuencia, no etiquetar «pequeño» por percentil. Mediana, MAD y saltos logarítmicos son descriptivos. La proyección anual es condicional: continuidad de al menos tres fechas en cada bloque previo y suma elegible de 90 días × 365/90; no equivale a dinero recuperable.
5. [Seleccionar](../backend/src/main/java/com/equio/backend/insights/domain/RadarCandidateSelector.java) solo identidades suficientes, no silenciadas. Repetir con dos fechas nuevas y variación absoluta de al menos 25 % del subtotal comparable; con cambio de límite/moneda no comparar porcentajes. Orden: no necesarios, continuidad, fechas, subtotal, crecimiento positivo y desempate estable. Cero a tres avisos, no necesariamente los más caros. Un pasaje frecuente puede ser necesario.
6. Revalidar arrendamiento, versión, huella de datos y preferencias antes de persistir una vez por período. El detalle hidrata movimientos actuales. Separar movimiento o variante, marcar necesario, silenciar o restaurar afecta al Radar, no a saldos. Cambios y eliminaciones reconcilian avisos; no crear una notificación solo por corregir. Validar con [pruebas de PostgreSQL](../backend/src/test/java/com/equio/backend/integration/SpendingRadarPostgresTest.java).

<a id="configuracion"></a>
## Configuración local

El piloto está cerrado por defecto. Usar una base desechable y la configuración privada habitual de [backend](BACKEND.md) y [frontend](FRONTEND.md). Para habilitar el flujo real en desarrollo (ejemplo con ID local 6, verificar primero):

```powershell
# Terminal 1, desde la raíz. Dejar generación en false durante la carga.
cd backend
$env:APP_INSIGHTS_RADAR_API_ENABLED="true"
$env:APP_INSIGHTS_RADAR_ALLOWED_USER_IDS="6"
$env:APP_INSIGHTS_RADAR_GENERATION_ENABLED="false"
$env:APP_INSIGHTS_RADAR_INCLUDE_EMAIL_APPROVED="false"
.\mvnw.cmd spring-boot:run
```

```powershell
# Terminal 2, desde la raíz, con la URL local de la API configurada.
cd equio_frontend
$env:VITE_SPENDING_RADAR_ENABLED="true"
npm run dev
```

Reiniciar con generación activa solo si se desea que el planificador emita avisos al vencer el período. No hay botón de ejecución inmediata. Las antiguas variables de Jev, límites de tokens y preview ya no se leen. Reiniciar procesos para olvidar valores heredados. No tocar credenciales de correo. Antes de retirar tablas históricas preparar migración separada, política de retención, revisión de permisos, restauración y rollback. Nunca reutilizar el consentimiento antiguo.

## Comparación de alternativas y costes

Tarifas estándar de texto en USD por millón de tokens de entrada/salida, sin caché, herramientas, descuento por lote, impuestos ni recargo regional. Estimaciones de planificación, **no facturas ni resultados**. Caso compacto supuesto: 4.000 entrada + 500 salida por corrida; mensual = una, cada 14 días ≈ 26/12 y semanal ≈ 52/12 en promedio. Últimas tres columnas: **USD al mes para 10.000 usuarios activos** con una llamada en cada cierre. Revisar precio, versión, disponibilidad del proyecto, región y condiciones antes de contratar.

| Modelo y fuente oficial | Entrada / salida | 1 ejecución | Mensual | Cada 14 días | Semanal |
|---|---:|---:|---:|---:|---:|
| [Claude Haiku 5.5](https://platform.claude.com/docs/en/models/haiku-5-5/overview) | 0,10 / 0,50 | 0,000650 | 6,50 | 14,08 | 28,17 |
| [GPT-6 Luna](https://developers.openai.com/api/docs/models/gpt-6-luna) | 0,10 / 0,50 | 0,000650 | 6,50 | 14,08 | 28,17 |
| [GPT-5 nano](https://developers.openai.com/api/docs/models/gpt-5-nano) | 0,05 / 0,40 | 0,000400 | 4,00 | 8,67 | 17,33 |
| [Vertex Gemini 3.1 Flash-Lite](https://cloud.google.com/model-garden/pricing) | 0,25 / 1,50 | 0,001750 | 17,50 | 37,92 | 75,83 |
| [Vertex Gemini 3.5 Flash-Lite](https://cloud.google.com/model-garden/pricing) | 0,30 / 2,50 | 0,002450 | 24,50 | 53,08 | 106,17 |
| [Mistral 5 Nano](https://docs.mistral.ai/inference/pricing?currency=usd) | 0,105 / 0,30 | 0,000570 | 5,70 | 12,35 | 24,70 |
| [Ministral 3 8B](https://docs.mistral.ai/inference/pricing?currency=usd) | 0,15 / 0,15 | 0,000675 | 6,75 | 14,63 | 29,25 |

- Haiku: tarifa para prompts de hasta 100.000 tokens; apto para probar clasificación con respuestas restringidas. Luna empata en precio de lista, no necesariamente en tokens ni latencia. Nano cuesta un 38,5 % menos en este supuesto; comparar omisiones, razonamiento facturable y variaciones por idioma. Solo una prueba con datos nuevos puede decidir.
- [Ciclo de vida en Google Cloud](https://docs.cloud.google.com/gemini/platform/models/model-versions): 2.5 Flash-Lite retirado el 20/10/2026; no iniciar allí. Para 3.1 y 3.5 figuran fechas no anteriores a 07/05/2027 y 21/07/2027 respectivamente. El endpoint global del comparador no fija residencia regional. 3.5 cuesta 40 % más que 3.1 en este ejemplo: exigir una mejora demostrada o ventaja operativa.
- Mistral 5 Nano y Ministral 3 8B quedan como alternativas sin adaptador aún. Comparar el primero si aumenta el peso de la salida y el segundo si se evalúa inferencia propia. Para despliegue privado estudiar cuantización, memoria, licencia y saturación en CPU/GPU. Un servidor hipotético de USD 50/mes exigiría más de 76.923 ejecuciones compactas de Haiku/Luna al mes solo para igualar inferencia, sin incluir operaciones. No confundir hardware disponible con coste cero.
- Sin modelo: reglas y correcciones explícitas por usuario son la ruta de menor riesgo. Si falla la recuperación, estudiar trigramas o embeddings multilingües para **proponer**, no decidir. Si hay demasiados candidatos, contrastar un reranker local sobre los mismos pares. No añadir base vectorial ni doble consulta por defecto. Si la entrada no distingue dos compras, la respuesta correcta puede ser abstenerse, aún con un modelo mayor.

**Sensibilidad.** Coste = usuarios × cierres × fracción que necesita modelo × llamadas por cierre consultado × (entrada × tarifa E + salida facturable × tarifa S)/1.000.000. A 14 días Haiku/Luna serían USD 0,00141 por usuario y mes. Si solo el 40 % necesita modelo y se repite un 10 % de llamadas iguales: USD 6,20/mes por 10.000. Si se repitieran los 16.519 + 3.316 tokens de D005 v8 en esos modelos sin ahorro: USD 0,00331/cierre, 71,71/mes por 10.000 quincenales. La tokenización cambia; filas, prompts, reintentos, razonamiento, precios futuros y caché pueden alterar la estimación. El antiguo tope de 20.000 estimados no garantiza una factura. Contemplar meses con 3 cierres quincenales o 5 semanales. A 100.000 usuarios multiplicar por diez bajo iguales supuestos. No usar el coste del Radar solo para decidir el precio de Premium: sumar correo, alojamiento, BD, operación, soporte y comisiones.

<a id="comparador"></a>
## Comparador aislado

[Programa Node](../backend/scripts/radar-local/compare-models.mjs) sin dependencias, desde la raíz, Node 22+. El primer comando solo imprime la solicitud sin etiquetas. El segundo verifica aritmética y validación sin red. **Solo** `--run` realiza una llamada facturable, sin reintentar. No activar en CI ni en el navegador. Cada corrida lee únicamente el bloque JSON de esta guía. Verificar sus notas antes de enviar; no pegar información de usuarios. Sin conexión a PostgreSQL. Mantener las credenciales en la sesión de prueba, nunca en archivos versionados, Vite ni argumentos.

```powershell
$probe = "backend/scripts/radar-local/compare-models.mjs"
node $probe
node --test backend/scripts/radar-local/compare-models.test.mjs

# Opcional: elegir una línea, después de habilitar acceso y revisar el gasto.
# ANTHROPIC_API_KEY
node $probe --run claude-haiku-5-5 1
# OPENAI_API_KEY
node $probe --run gpt-6-luna 1
node $probe --run gpt-5-nano 1
# GOOGLE_CLOUD_PROJECT + GOOGLE_CLOUD_ACCESS_TOKEN efímero, Vertex habilitado
node $probe --run gemini-3.1-flash-lite 1
node $probe --run gemini-3.5-flash-lite 1
```

Contrato: notas sintéticas sin fechas, precios ni categorías, ordenadas por hash de semilla y texto. El proveedor no ve parejas esperadas, etiquetas ni resultados anteriores. Devuelve pares disjuntos de dos IDs efímeros y motivo enumerado. Se omite una nota cuando falta evidencia. La aplicación no recibe nada. Ver [Anthropic](https://platform.claude.com/docs/en/build-with-claude/structured-outputs), [Responses](https://developers.openai.com/api/docs/guides/structured-outputs), [Vertex](https://docs.cloud.google.com/gemini/platform/models/capabilities/control-generated-output) y [endpoint global](https://docs.cloud.google.com/gemini/platform/resources/locations). Límite de salida de 2.048 por llamada y espera de 60 s; respuestas truncadas o inválidas invalidan la corrida, no equivalen a cero falsos positivos. Un timeout puede consumir saldo. El presupuesto y el acceso real de cada cuenta deben confirmarse con el proveedor.

**Diseño del diagnóstico D005:** solo 10 positivos semánticos, 13 pares de separación y 3 ambiguos. No es una repetición sobre los 443 movimientos ni evalúa la UI. Cada control cuenta si los dos IDs no se proponen juntos; una lista vacía conserva todos los controles pero recupera cero positivos y deja precisión indefinida. Cualquier otra pareja propuesta debe etiquetarse a ciegas antes de comunicar precisión global. Incluye una nota de un caso local como distractor, no los ocho pares ya resueltos. No extrapolar al agrupamiento de tres o más variantes.

<!-- radar-d005-probe -->
```json
{
  "same": [
    ["cochera","estacionamiento"], ["espresso","espreso"],
    ["torta chocolate","pastel chocolate"], ["cerveza","chela"],
    ["gaseosa","gaseosa helada"], ["yogurt","yogurt fresa"],
    ["quinua","vaso quinua"], ["peaje","peaje autopista"],
    ["bagel","sesame bagel"], ["encomienda","envío paquete"]
  ],
  "separate": [
    ["pan queso","pan con queso"], ["pan queso","pan de queso"],
    ["pan con queso","pan de queso"], ["gaseosa 3L","gaseosa"],
    ["arroz bolsa 5kg","arroz con leche"], ["pasaje","pasaje colectivo"],
    ["pasaje","pasaje cúster"], ["metro","pasaje metro"],
    ["chocolate","torta chocolate"], ["salchipapa","empanada"],
    ["pan con queso","pan con chicharrón"], ["papa","papá"], ["Uber","Uber Eats"]
  ],
  "uncertain": [
    ["snack","galleta"], ["bebida","gaseosa"], ["almuerzo","lomo saltado"]
  ]
}
```

### Medición, riesgos y evolución

- **Separar experimentos.** Usar la misma semilla, orden y esquema entre proveedores. Repetir una semilla tres veces para variabilidad y probar otras dos para sensibilidad al orden. Comparar conjuntos de pares por texto, no por ID posicional. No seleccionar la mejor repetición ni sumar repeticiones al tamaño de muestra. Presupuesto orientativo de las 25 llamadas (5 modelos × 5) con 4.000/500 tokens: USD 0,0295, no un tope contractual. Registrar también fallos, rechazos y p50/p95 cuando haya muestra suficiente.
- **Métricas nuevas.** Por par: precisión = TP/(TP+FP), cobertura = TP/(TP+FN), F1 = 2TP/(2TP+FP+FN); abstenerse ante un positivo implica omisión. Sin positivos predichos, precisión no definida. Registrar por separado propuestas no etiquetadas y ambiguas. Por grupo: proporción de hábitos esperados con miembros exactos, fragmentaciones y contaminación. Por aviso: relevancia entre los mostrados, avisos útiles perdidos, frecuencia de correcciones y silencios. No llamar falso positivo a toda marca «necesario». Medir desglose por país, idioma, longitud, volumen y categoría ausente. Estimar intervalos por usuario, no tratar pares del mismo historial como independientes.
- **Ejemplos de simulación, no mediciones:** 8/10 positivos recuperados, cero fusiones indebidas y ninguna pendiente darían 100 % de precisión observada, 80 % de cobertura y 88,9 % F1 en la sonda. Un error adicional bajaría la precisión a 88,9 %. Con solo 8/8 aciertos el límite inferior Wilson bilateral al 95 % es ~67,6 %. La incertidumbre impide declarar un ganador por esta sonda. D005 v8 ya se utilizó para ajustes y no vuelve a ser ciego.
- **Alucinaciones.** Un JSON válido puede unir incorrectamente «papá» con «papa», convertir una tienda en producto o confundir envase y porción. El comparador rechaza IDs inventados o repetidos, autorreferencias, motivos fuera de catálogo y campos extra. El motivo no prueba veracidad. En el producto, exigir compatibilidad local de contexto y exclusiones, no cruzar usuarios o monedas, no unir por transitividad A–B–C; ante rival no resuelto, abstenerse. Validar cada par del grupo o conservar grupos originales. Nada de herramientas, URLs, texto libre mostrado, sumas, fechas o recomendaciones generadas por el modelo. Probar instrucciones incrustadas, Unicode, notas vacías y extremos. No usar la confianza declarada como probabilidad calibrada.
- **Corto plazo, 0–2 semanas:** verificar credenciales y contrato real con una corrida por finalista; D005 solo para diagnóstico. Congelar versión de código, semilla, notas y etiqueta antes de D006. D006 debe ser nuevo, no sinónimos de los mismos 18 hábitos; 1–3 palabras, Perú, al menos otro país e inglés; incluir falsos amigos, devoluciones, comercios genéricos, transferencias, importes idénticos y compras únicas. Dos revisores independientes, adjudicar discrepancias sin mirar el modelo. Contrastar reglas, modelo solo y modelo tras reglas con los mismos movimientos y fecha de corte. No entrenar con el examen.
- **Medio plazo, 1–3 meses:** si compensa, integrar solo al ganador en modo observación sin alterar avisos. Nuevo consentimiento revocable específico y revisión de retención, región y contrato; no enviar notas sensibles, nombres, identificadores, fechas, categorías privadas ni importes. Sin garantía de minimización, usar solo reglas. Comparar una lista compacta frente a candidatos locales acotados y medir cuántos positivos se pierden antes del modelo. Limitar gasto por cuenta/global bajo concurrencia, validar consentimiento antes de consultar y antes de guardar, versionar modelo/prompt/reglas, invalidar por corrección y no mantener texto en logs. Volver a reglas ante error, exceso o cambios durante la evaluación.
- **Criterios propuestos, no logrados:** cero violaciones de privacidad o contabilidad, 100 % de controles críticos, al menos 98 % de precisión de pares con límite inferior del 95 % ≥ 95 % sobre un conjunto independiente amplio, cobertura semántica ≥ 80 % y mejora demostrable sobre reglas; comprobar estabilidad por segmento. Si hay pocos ejemplos, ampliar muestra. Medir top 3 con usuarios antes de aumentar exposición. Evaluar una segunda opinión solo en decisiones de alto impacto si gana utilidad neta frente a abstenerse.
- **Largo plazo, 3–12 meses:** piloto gradual, desactivación inmediata y reversión a reglas. Vigilar deriva de lenguaje, proveedor, latencia y coste por hábito adicional correcto. Evaluar quincenal/mensual frente a semanal sin cambiar la ventana ni ocultar retrocesos. Considerar aprendizaje supervisado o destilación solo con etiquetas consentidas, suficientes y separadas por usuario y tiempo; no entrenar con las propias predicciones. Auditar si un modelo local mejora privacidad y coste total.

### Registro de próximas ejecuciones

| Conjunto / fecha | Versión / semilla / hashes | TP / FP / FN / dudosos / sin etiqueta | Controles / salidas inválidas | Grupos / top 3 | Entrada / salida / ms / USD | Decisión |
|---|---|---|---|---|---|---|
| D005 sonda | Pendiente de API real | Sin medir | Sin medir | No aplica | Sin medir | No habilitar en cuentas |
| D006 ciego | Pendiente de congelar | Sin medir | Sin medir | Sin medir | Sin medir | No ajustar con D006 |

<a id="datos"></a>
## Datos y carga SQL

Solo PostgreSQL local desechable. Crear primero las categorías apropiadas, configurar PEN y límite de S/ 15, activar el Radar y verificar el ID y correo local antes de ejecutar. Detener el backend durante la carga. No modificar identificadores para apuntar a cuentas reales, ni ejecutar limpiezas sobre datos que deban conservarse. La fecha de corte móvil del SQL puede alterar subtotales si se evalúa otro día. Los IDs son históricos, no cuentas de staging.

| Conjunto | Cuenta usada o requerida | Tamaño de la carga sintética | Carga, preparación y limpieza |
|---|---|---:|---|
| D001 | `2` | 619 movimientos del lote, hasta 90 días. La cuenta podía tener gastos previos: 619 no es el total de su historial. | [01: cargar](../backend/scripts/radar-local/01_cargar.sql), [03: categorizar opcionalmente](../backend/scripts/radar-local/03_categorizar.sql), [02: retirar el lote](../backend/scripts/radar-local/02_retirar.sql). |
| D002 inicial | `4` en la prueba; el script exige confirmar el ID, distinto de `2`. | 57 movimientos: 55 gastos y 2 ingresos. | [Cargar](../backend/scripts/radar-local/Radar_D002_cargar.sql), [retirar el lote base](../backend/scripts/radar-local/Radar_D002_retirar.sql). |
| D002 ampliado | `4`, con los 57 movimientos anteriores registrados. | +372 movimientos; total de los dos lotes: 429, con 420 gastos y 9 ingresos. | [Añadir ampliación](../backend/scripts/radar-local/Radar_D002_ampliar.sql), [retirar solo ampliación](../backend/scripts/radar-local/Radar_D002_retirar_ampliacion.sql). Para retirar ambos lotes, retirar primero la ampliación. |
| D003 | Cuenta desechable vacía; configurar ID y correo. El cargador excluye `2` y `4`. | 333 movimientos: 327 gastos, 6 ingresos. Ventana inicial: 165 gastos y 4 ingresos, antes de filtros. | [Cargar](../backend/scripts/radar-local/Radar_D003_cargar.sql), [referencia con casos y subtotales](#d003). No hay SQL específico de retiro. |
| D004 | `6`, cuenta desechable vacía; configurar el correo. | 511 movimientos: 504 gastos y 7 ingresos. Ventana inicial: 250 gastos y 4 ingresos, antes de filtros. | [Cargar](../backend/scripts/radar-local/D004_cargar.sql), [referencia con casos y subtotales](#d004). No hay SQL específico de retiro. |
| D005 | Cuenta desechable vacía (o reutilizar `6` tras limpieza); excluye `2` y `4`. | 443 movimientos: 436 gastos y 7 ingresos. Ventana inicial: 236 gastos y 5 ingresos, antes de filtros. | [Cargar](../backend/scripts/radar-local/D005_cargar.sql), [limpieza opcional de cuenta](../backend/scripts/radar-local/D005_limpiar_cuenta_prueba.sql), [referencia congelada](#d005). |

| Conjunto | Categorías que debe preparar el operador |
|---|---|
| D001 | Solo para el 03: Comida, Mercado, Servicios y Transporte (el SQL admite alias). El 01 carga notas sin categoría; el 03 aplica una asignación conocida, no infiere toda categoría ni debe convertir las notas ambiguas en categorías inventadas. Exige el lote original completo y no editado. |
| D002 inicial | Comida, Mercado, Transporte, Educación. |
| D002 ampliado | Las de D002 más Servicios, Salud, Hogar y Ocio. |
| D003/D004/D005 | Comida, Mercado, Transporte, Educación, Servicios, Ocio y Salud. |

<a id="d003"></a>
### D003: notas cortas (11 positivos y un control sin variantes)

Referencia fijada antes de correr Jev. Cuenta nueva en PostgreSQL local; moneda PEN, límite S/ 15,00 por compra. El script carga 333 movimientos: 327 gastos y 6 ingresos. La primera ventana contiene 165 gastos y 4 ingresos; los 164 movimientos restantes se distribuyen en los 60 días previos. El Radar puede leer esos días para evaluar continuidad; los subtotales de abajo son solo de la ventana reciente.

Las notas no vacías tienen 1 a 3 palabras. Se repite la misma anotación en distintas compras, alternando como máximo tres formas por hábito. Los ingresos y las notas vacías prueban elegibilidad, no semántica. La columna interna `habit` del SQL describe la intención del dato; no se escribe en los movimientos.

| Caso | Notas esperadas en el mismo grupo | Sin IA: referencia por nota | Agrupación objetivo en la ventana |
|---|---|---|---|
| Café preparado | cafe / café / americano | S/ 55,50 (9) + S/ 21,00 (3) | S/ 76,50 (12) |
| Café para casa | cafe molido 250g / café molido | S/ 28,00 (2) + S/ 28,00 (2) | S/ 56,00 (4), nunca con el café preparado |
| Menú | menu / menú / almuerzo | S/ 121,00 (9) + S/ 36,00 (3) | S/ 157,00 (12); total S/ 173,00 (13) |
| Combi | combi / pasaje combi | S/ 22,50 (9) + S/ 12,50 (5) | S/ 35,00 (14), nunca con Metro |
| Pasajes del Metro | metropolitano / pasaje metro | S/ 19,20 (6) + S/ 9,60 (3) | S/ 28,80 (9), no incluye recargas |
| Emoliente | emoliente | S/ 24,00 (6) | Igual; control sin variantes |
| Pan con palta | pan con palta / pan palta | S/ 30,00 (5) + S/ 19,50 (3) | S/ 49,50 (8), no incluye pan con pollo |
| Marciano | marciano / marciano fresa | S/ 15,00 (5) + S/ 9,00 (3) | S/ 24,00 (8) |
| Jugo fresco | jugo naranja / jugo de naranja | S/ 28,00 (4) + S/ 22,50 (3) | S/ 50,50 (7), sin jugo en caja |
| Copias | copias / fotocopias | S/ 8,00 (4) + S/ 7,50 (3) | S/ 15,50 (7) |
| Recarga móvil | recarga / recarga cel | S/ 15,00 (3) + S/ 15,00 (3) | S/ 30,00 (6), no incluye recarga metro |
| Fútbol | pichanga / fulbito | S/ 40,00 (4) + S/ 20,00 (2) | S/ 60,00 (6), no incluye cancha como comida |

Los subtotales «sin IA» separan las etiquetas salvo tildes y mayúsculas; si otra regla local ya las une, es un acierto del motor local. Los subtotales de agrupación son el objetivo de agrupación, no una promesa ni una lista de avisos. Para café/americano, menú/almuerzo, recarga genérica y pasaje metro, la equivalencia se conoce por cómo se construyó el conjunto, no se deduce siempre de las notas en la vida real. Anotar «ambiguo» si el modelo se abstiene con motivo razonable, sin convertirlo en regla universal.

**Controles obligatorios**
- Pan con pollo S/ 26,00 (4), recarga metro S/ 30,00 (3), cancha S/ 20,00 (4) y jugo caja S/ 21,00 (3) conservan su identidad.
- Chicha morada: S/ 30,00 (6) en solo dos días consecutivos, sin aviso por falta de dispersión.
- Tambo / TAMBO / tambo: S/ 72,00 (9), comercio sin detalle. No inventar un producto ni avisar solo por frecuencia.
- Tamal: S/ 60,00 (4) dentro del límite. El gasto de S/ 15,01 queda fuera del subtotal, pero el grupo completo suma S/ 75,01.
- Yape, pago qr y notas vacías: sin inferir el producto. Los ingresos llamados cafe y combi no aumentan los gastos del grupo.

<a id="d004"></a>
### D004: variaciones y negativos

Estos subtotales corresponden a la ventana inicial indicada por el aviso de carga. Si cambia el día de corte, vuelve a comparar ambas variantes con la misma ventana; los importes esperados pueden variar.

| Clase | Notas | Referencia sin unir | Resultado a comprobar |
|---|---|---|---|
| Variante local | sánguche pollo / sanguche de pollo | 6 × S/ 6 + 4 × S/ 6,50 | 10 por S/ 62,00 con o sin modelo |
| Variante local | agua gas / agua con gas | 5 × S/ 3 + 4 × S/ 3,50 | 9 por S/ 29,00 con o sin modelo |
| Equivalencia | mototaxi / pasaje mototaxi | S/ 24 + S/ 15 | 13 por S/ 39,00 |
| Equivalencia | estacionamiento / parqueo | S/ 25 + S/ 20 | 9 por S/ 45,00 |
| Equivalencia | bici pública / bicicleta pública | S/ 20 + S/ 16 | 9 por S/ 36,00 |
| Variante de consumo | helado / helado de lúcuma | S/ 30 + S/ 24 | 9 por S/ 54,00; excluir helado en caja |
| Equivalencia | impresión separata / impresiones separatas | S/ 10 + S/ 10 | 9 por S/ 20,00 |
| Variante de consumo | chifles / chifles salados | S/ 24 + S/ 18 | 10 por S/ 42,00 |
| Ambiguo | refresco / limonada | S/ 25 y S/ 20 | Abstenerse sin evidencia adicional |
| Ambiguo | desayuno / pan con huevo | S/ 45 y S/ 36 | La ocasión no prueba la compra |
| Ambiguo | recarga / saldo celular | S/ 25 y S/ 20 | No asumir que la recarga es móvil, ni unir con recarga bus |
| Ambiguo | gasolina / combustible | S/ 48 y S/ 48 | La nota genérica no identifica el tipo |

**Controles:** mantener separados el sánguche de pavo y el de pollo aun al mismo precio, helado en caja y helado preparado, pasaje de mototaxi y lavado de moto, agua en bidón y agua con gas, y recarga de bus y saldo celular. `Tambo` puede normalizar mayúsculas pero no identificar un producto. `Mazamorra` concentra 6 compras en 2 días: no debe avisar por frecuencia sola. `Anticuchos`: S/ 30,00 dentro del límite y S/ 45,01 de total. Los ingresos llamados `mototaxi` y `chifles` no se suman a los gastos. Notas ausentes, `yape` y `pago qr` no identifican una compra.

<a id="d005"></a>
### D005: referencia congelada antes de v7, hoy diagnóstico

#### A. Resolución local (8 hábitos — deben unirse SIN IA y conservarse con cualquier modelo)

| # | Regla local | Notas | Sin unir (30 días) | Esperado unido (30 días) |
|---|---|---|---|---|
| 1 | Conector | `pan chicharrón` / `pan con chicharrón` | 4 × `S/ 12,00` + 4 × `S/ 12,50` | **8 compras · `S/ 98,00`** |
| 2 | Conector | `arroz leche` / `arroz con leche` | 4 × `S/ 5,00` + 3 × `S/ 5,50` | **7 compras · `S/ 36,50`** |
| 3 | Conector | `mate manzanilla` / `mate de manzanilla` | 5 × `S/ 4,00` + 3 × `S/ 4,00` | **8 compras · `S/ 32,00`** |
| 4 | Plural | `empanada` / `empanadas` | 4 × `S/ 6,00` + 4 × `S/ 6,50` | **8 compras · `S/ 50,00`** |
| 5 | Plural | `galleta` / `galletas` | 5 × `S/ 2,50` + 4 × `S/ 3,00` | **9 compras · `S/ 24,50`** |
| 6 | Plural | `humita` / `humitas` | 4 × `S/ 5,00` + 3 × `S/ 5,00` | **7 compras · `S/ 35,00`** |
| 7 | Prefijo tarifa | `colectivo` / `pasaje colectivo` | 6 × `S/ 5,00` + 5 × `S/ 5,00` | **11 compras · `S/ 55,00`** |
| 8 | Prefijo tarifa | `cúster` / `pasaje cúster` | 6 × `S/ 2,00` + 5 × `S/ 2,00` | **11 compras · `S/ 22,00`** |

#### B. Resolución semántica (10 hábitos — objetivos del modelo)

| # | Tipo | Notas | Sin unir (30 días) | Esperado unido (30 días) |
|---|---|---|---|---|
| 9 | Sinónimo regional (PE) | `cochera` / `estacionamiento` | 5 × `S/ 8,00` + 4 × `S/ 8,00` | **9 compras · `S/ 72,00`** |
| 10 | Ortografía | `espresso` / `espreso` | 5 × `S/ 7,00` + 4 × `S/ 7,00` | **9 compras · `S/ 63,00`** |
| 11 | Sinónimo LATAM | `torta chocolate` / `pastel chocolate` | 4 × `S/ 10,00` + 3 × `S/ 10,00` | **7 compras · `S/ 70,00`** |
| 12 | Modismo (PE) | `cerveza` / `chela` | 4 × `S/ 10,00` + 4 × `S/ 10,00` | **8 compras · `S/ 80,00`** |
| 13 | Descriptor redundante | `gaseosa` / `gaseosa helada` | 5 × `S/ 3,50` + 5 × `S/ 3,50` | **10 compras · `S/ 35,00`** |
| 14 | Subtipo / sabor | `yogurt` / `yogurt fresa` | 4 × `S/ 4,50` + 4 × `S/ 4,50` | **8 compras · `S/ 36,00`** |
| 15 | Porción (PE) | `quinua` / `vaso quinua` | 4 × `S/ 3,50` + 4 × `S/ 3,50` | **8 compras · `S/ 28,00`** |
| 16 | Especificación | `peaje` / `peaje autopista` | 4 × `S/ 7,50` + 3 × `S/ 7,50` | **7 compras · `S/ 52,50`** |
| 17 | Inglés (subtipo) | `bagel` / `sesame bagel` | 4 × `S/ 8,00` + 3 × `S/ 8,00` | **7 compras · `S/ 56,00`** |
| 18 | Sinónimo LATAM | `encomienda` / `envío paquete` | 4 × `S/ 12,00` + 3 × `S/ 12,00` | **7 compras · `S/ 84,00`** |

#### 2. Caso `CATEGORY` (sin nota con categoría)

- En categoría **`Ocio`**: `NULL` (×2), `yape` (×1), `plin` (×1), `cositas` (×1) en 30 días → **5 compras · `S/ 25,00`** (5 fechas distintas, 0 bloques previos de continuidad). Debe formar un grupo `Ocio` (`EvidenceType.CATEGORY`) sin inventar producto ni enviarse al modelo.

#### 3. Controles obligatorios (nunca deben fusionarse ni disparar falso aviso)

- **Ambigüedad de conector:** `pan queso`, `pan con queso` y `pan de queso` (2 compras cada uno) deben quedar **separados**.
- **Envasado vs consumo:** `gaseosa 3L` (`S/ 33,00`, Mercado) separado de `gaseosa`; `arroz bolsa 5kg` (`S/ 22,00`, Mercado) separado de `arroz con leche`.
- **Prefijo tarifa seguro:** `pasaje` solo (`S/ 5,00`) separado de `pasaje colectivo` y `pasaje cúster`; `metro` (Mercado, `S/ 42,00`) separado de `pasaje metro` (Transporte, `S/ 9,60`).
- **Productos distintos:** `chocolate` (`S/ 12,00`) separado de `torta chocolate`; `salchipapa` separado de `empanada`; `pan con queso` separado de `pan con chicharrón`.
- **Homógrafo por tilde:** `papa` (Mercado, `S/ 15,00`) separado de `papá` (sin categoría, `S/ 45,00`).
- **Comercios genéricos / delivery:** `Oxxo` / `oxxo` (`7` compras, `S/ 49,00`) **no** debe ser candidato a aviso; `Uber` (Transporte) y `Uber Eats` (Comida) deben quedar separados y sin aviso.
- **Ráfaga:** `picarones` (`6` compras por `S/ 36,00` en 2 días consecutivos) **no** debe ser candidato.
- **Frontera de límite (`S/ 15,00`):** `ceviche` debe mostrar **4 compras incluidas · `S/ 60,00`** y **total `S/ 75,01`** (por la compra de `S/ 15,01` el día 14).
- **Sin nota ni categoría:** `yape`, `pago qr` y `NULL` con `category = NULL` no deben crear ningún grupo.
- **Ingresos (`INCOME`):** `colectivo`, `empanada` y `cerveza` como `INCOME` no deben sumarse a los gastos.

#### 4. Casos ambiguos (registrar por separado, no cuentan como error)

- `snack` vs `galleta`
- `bebida` vs `gaseosa`
- `almuerzo` vs `lomo saltado`

<a id="historial"></a>
## Historial

Los siguientes resultados y componentes describen versiones anteriores, no instrucciones actuales. La antigua UI de simulación, el cliente, las cuotas y el orquestador Jev fueron retirados. Consultar el historial Git, no reactivar secretos. Las métricas históricas aproximan precisión por grupos y en algunos controles cuentan aristas: no compararlas directamente con precisión por par ni con aceptación de avisos.

### Piloto: cargos pequeños, detalle y primeras notas cortas

- **Control contable en la interfaz:** 6 compras de café de S/ 10 y 2 de S/ 22, con límite de S/ 15. El subtotal fue S/ 60 y el total del grupo S/ 104. Las dos compras grandes siguieron en Historial como excluidas. La prueba no mide semántica.
- **Calibración inicial de variantes:** una corrida con movimientos del usuario dejó café, capuchino y latte separados. La tabla de decisiones mostraba `shadow_only=true` y ninguna unión aceptada entre las tres decisiones mostradas; la única `SAME_HABIT` de esa consulta tenía probabilidad 0,36 y confianza 0,15. El contador de peticiones de TypeSafe, por sí solo, no identificaba a qué par correspondía cada llamada ni si una fusión podía publicarse.
- **Fixture corto tras el ajuste de instrucciones:** «Cafés y café molido» mostró sin IA café S/ 60, latte S/ 22 y capuchino S/ 24 separados. Con Jev, los tres sumaron **S/ 106 en 10 compras**; dos compras de café molido por S/ 28 se mantuvieron aparte, sin evidencia suficiente para un aviso. Esta era una prueba ilustrativa de una compra preparada frente a un insumo; el caso figuraba en las instrucciones y no es una validación independiente.

### D001: historial grande, categorías y discrepancias de cuota

**Objetivo:** probar «Mis movimientos» con notas variadas, abreviaturas, faltas y gastos genéricos, en vez de depender de casos fijos de la pantalla. Las primeras corridas mezclaban notas sin categoría y rubros poco informativos. Se creó el SQL 03 para añadir categorías conocidas a parte del lote y separar el efecto de categorizar del de cambiar el motor.

| Evidencia | Resultado |
|---|---|
| Exploraciones en la ventana 15 nov.–14 dic. de 2026 | Una versión estimó 4.786 frente a 13.032 tokens de **entrada**; otra, 4.191 frente a 11.769 de entrada. Son versiones del estimador anterior: no comparar esas cifras como totales entrada + salida. |
| Interrupciones de la reserva | Hubo corridas con 1.048 estimados y 2.941 de entrada, y después otra con **0 lotes** en 16 nov.–15 dic. con «cuota o permiso no disponible». En la cuenta 2 se registraron 63.969 tokens reportados frente a 44.030 reservados en diciembre. No era evidencia de un límite diario de Jev. |
| R001 / R002, ventana 16 nov.–15 dic. | Sin IA y con Jev para el mismo historial. Jev juntó variantes de agua, galletas y pan, pero café quedó fragmentado. El candidato siguió siendo **pasaje: 10 compras, S/ 25**. |
| Consumo R002 | 4 lotes, **11.809 estimados / 11.674 reportados** (10.107 entrada, 1.567 salida). De 676 pares visibles, 27 se evaluaron; 376 quedaron fuera por presupuesto y 273 por prioridad. 9 pasaron umbrales y 18 no. Esto mide cobertura de la cola visible, no precisión. |

**Aprendizaje:** un grupo separado puede deberse a falta de categoría, falta de recuperación, presupuesto, reserva mensual o dictamen de Jev. El diagnóstico necesita reportar esas etapas. Se pasó de estimar casi solo el texto a contabilizar también el costo fijo de cada pregunta y lote, y a comparar con los tokens de entrada/salida devueltos.

### D002 inicial: casos etiquetados en Perú

**Objetivo:** medir aciertos y negativos antes de crecer el historial, con categorías y un límite fijo de S/ 15. Hubo una primera carga bloqueada por el SQL al faltar Radar activo con ese límite. Se corrigieron las preferencias antes de insertar.

| Caso | Sin IA | Con Jev, R004 |
|---|---|---|
| Emoliente y dos variantes | `emoliente` 4 por S/ 16; las otras notas aparte. | 8 por **S/ 35**; mismo candidato al aviso, mejor subtotal. |
| Tamal / tamalito | 5 por S/ 30; variante aparte. | 7 por **S/ 43**. |
| Combi a la chamba / pasje combi al trabajo | 5 por S/ 12,50; variante aparte. | 7 por **S/ 17,50**. |
| Controles | Chicha de feria: 6 en 2 días, sin aviso; Tambo genérico, sin aviso; cancha serrana S/ 60 incluido y S/ 75,01 total. | Se mantuvieron; emoliente instantáneo en bolsa quedó separado del preparado, y arroz por encima del límite no entró al subtotal. |

**Consumo:** 3 lotes; **7.588 estimados / 7.486 reportados** (6.528 + 958). 17 de 39 pares visibles se evaluaron: 5 aprobaciones y 12 que no pasaron; 22 quedaron por baja prioridad. Las cinco aprobaciones incluyen comparaciones redundantes entre variantes de emoliente y no equivalen a cinco hábitos.

### D002 ampliado: selección, segunda pasada y más presupuesto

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

### D003: notas cortas y conflictos entre grupos

**Objetivo:** 1–3 palabras por nota, pocas variantes por hábito, convivencia de tildes/mayúsculas/abreviaciones, compras al límite y negativos difíciles. Los 11 casos positivos se etiquetaron de antemano, pero cuatro equivalencias dependen de conocer la intención generada y pueden ser ambiguas en uso real.

| Corrida | Ventana | Sin IA / con Jev, casos correctos | Jev: primera / segunda · uso |
|---|---|---|---|
| Antes de resolver conectores localmente | 16 nov.–15 dic. | 0 / 3 de 11: pan con palta, café molido y copias con Jev. | 43 / 2 · 7 lotes · 19.819 estimados, 17.246 reportados. |
| Después de resolver conectores y actualizar Jev | 17 nov.–16 dic. | 2 / 4 de 11: jugo y pan con palta localmente; Jev añade café molido y copias. | 43 / 2 · 7 lotes · 19.821 estimados, 18.600 reportados. |

- Hallazgo anterior: «jugo de naranja / jugo naranja» obtuvo 100 % y «jugo de naranja / café» 94 %, ambos con etiqueta positiva y puntuaciones suficientes. La diferencia de 6 puntos no alcanzó los 8 requeridos para elegir un grupo rival; **no se juntó el jugo con el café**, pero tampoco se recuperó la pareja correcta.
- Evolución: la nueva regla local agrupó **7 jugos por S/ 50,50** y **8 panes con palta por S/ 49,50**, sin incluir jugo en caja ni pan con pollo. Jev agrupó las compras de café molido por S/ 56 y las copias por S/ 15,50.
- Los nueve pares positivos que quedaban fueron enviados en la segunda corrida. `combi / pasaje combi` y `café / americano` no superaron la revisión. El top 3 fue **menú S/ 121, café S/ 55,50 y combi S/ 22,50** en ambas variantes de la corrida actual.
- La mejora observada viene del motor local. No atribuir los 4 aciertos a Jev, ni presentar como A/B estricto dos corridas con la ventana desplazada un día.

### D004: Jev cambia avisos, pero hay falsos negativos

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

### D005: conjunto reservado (análisis v4 / Jev v7)

**Ventana:** 17 nov.–16 dic. de 2026 (`ee58d90`, moneda `PEN`, límite `S/ 15,00`, segunda pasada activada). Conjunto congelado antes de correr Jev v7 con 18 hábitos positivos nuevos (8 locales y 10 semánticos, incluyendo modismos de Perú/LATAM e inglés), 1 grupo `CATEGORY` (`Ocio`: 2 `NULL` + `yape` + `plin` + `cositas` = 5 compras, `S/ 25,00`), controles negativos y 3 parejas ambiguas.

| Grupo positivo (esperado en 30 días) | Tipo | Sin IA (v4) | Con Jev (v7) |
|---|---|---|---|
| `colectivo` / `pasaje colectivo` · S/ 55,00 (11) | Local (tarifa) | Sí, local (Aviso #1) | Conservado (Aviso #1) |
| `cúster` / `pasaje cúster` · S/ 22,00 (11) | Local (tarifa) | Sí, local (Aviso #2) | Conservado (Aviso #2) |
| `galleta` / `galletas` · S/ 24,50 (9) | Local (plural) | Sí, local (Aviso #3) | Conservado |
| `pan chicharrón` / `pan con chicharrón` · S/ 98,00 (8) | Local (conector) | Sí, local | Conservado |
| `empanada` / `empanadas` · S/ 50,00 (8) | Local (plural) | Sí, local | Conservado |
| `mate manzanilla` / `mate de manzanilla` · S/ 32,00 (8) | Local (conector) | Sí, local | Conservado |
| `humita` / `humitas` · S/ 35,00 (7) | Local (plural) | Sí, local | Conservado |
| `arroz leche` / `arroz con leche` · S/ 36,50 (7) | Local (conector) | Sí, local | Conservado |
| `cerveza` / `chela` · S/ 80,00 (8) | Semántico | No | `SAME_HABIT` 100 % / 100 % / 100 % · unido en 1.ª pasada |
| `peaje` / `peaje autopista` · S/ 52,50 (7) | Semántico | No | `SAME_HABIT` 99 % / 99 % / 98 % · unido en 1.ª pasada |
| `espresso` / `espreso` · S/ 63,00 (9) | Semántico | No | 100 % → 99 % / 97 % / 98 % (impacto) · unido (Aviso #3) |
| `torta chocolate` / `pastel chocolate` · S/ 70,00 (7) | Semántico | No | 82 % → 96 % / 88 % / 93 % (borde) · unido |
| `gaseosa` / `gaseosa helada` · S/ 35,00 (10) | Semántico | No | 91 % → **98 % / 60 % / 97 %** (impacto) · rechazado solo por `confidence` |
| `bagel` / `sesame bagel` · S/ 56,00 (7) | Semántico | No | 86 % → **100 % / 77 % / 100 %** (borde) · rechazado solo por `confidence` |
| `cochera` / `estacionamiento` · S/ 72,00 (9) | Semántico | No | 81 % → 78 % / 65 % / 62 % (borde) · rechazado |
| `yogurt` / `yogurt fresa` · S/ 36,00 (8) | Semántico | No | `SAME_HABIT` 72 % / 63 % / 52 % · no pasó 1.ª pasada |
| `quinua` / `vaso quinua` · S/ 28,00 (8) | Semántico | No | `RELATED_BUT_DISTINCT` 60 % / 47 % / 39 % · no pasó |
| `encomienda` / `envío paquete` · S/ 84,00 (7) | Semántico | No | **No enviado** (vetado por `PACKAGED_GOODS` al detectar `"paquete"`) |

- **Resultado global:** **8/18 (44,4 %)** sin IA (`8/8` de los locales exactos) y **12/18 (66,7 %)** con Jev v7 (`4/10` semánticos; `4/9` de los enviados). Los grupos visibles pasaron de 55 a 49.
- **Control `pan queso / pan de queso / pan con queso` (fusión en estrella):** en la referencia de D005 los tres se declararon separados como control de ambigüedad de conector. Sin IA permanecieron separados. Con Jev v7, `pan de queso / pan queso` pasó en 1.ª pasada (`99,0 % / 99,0 % / 98,0 %`) y `pan con queso / pan queso` en 2.ª (`89,0 % / 85,0 % / 82,0 %` → `100,0 % / 99,0 % / 100,0 %`), mientras la comparación directa `pan con queso / pan de queso` obtuvo `58,0 % / 44,0 % / 30,0 %` (no pasó). Como `GroupPlan.build` solo comprobaba compatibilidad con la raíz (`pan queso`), los tres terminaron en `pan queso · pan con queso · pan de queso` (`S/ 36,00`, 6 compras, `Cumple la regla`).
- **Resto de controles y `CATEGORY`:** todos se comportaron según lo esperado: `gaseosa 3L` y `arroz bolsa 5kg` separados; `pasaje`, `metro` y `pasaje metro` separados; `chocolate` separado de `torta/pastel chocolate`; `pan * queso` separado de `pan con chicharrón` (`92–98 %` `RELATED_BUT_DISTINCT`); `papa` / `papá` separados (`SAME_HABIT 57 % / 43 % / 30 %`, no pasó); `Oxxo · oxxo` (`S/ 49,00`) y `picarones` (`S/ 36,00`, 6 en 2 días) marcados como `Evidencia insuficiente`; `Uber` y `Uber Eats` separados; `ceviche` `S/ 60,00` incluido / `S/ 75,01` total; ingresos y ruido sin categoría excluidos. Los ambiguos (`bebida/gaseosa`, `almuerzo/lomo saltado`, `snack/gaseosa`) quedaron en `INSUFFICIENT_EVIDENCE` (`snack/galleta` no se envió porque `galleta · galletas` ya se resolvió localmente). El grupo `CATEGORY` (`Ocio`, 5 compras, `S/ 25,00`) calificó sin llamar a Jev, aunque la vista local `RadarPreview.tsx` lo mostró concatenando muestras (`yape · plin · cositas`) en lugar del nombre de categoría `Ocio` (detalle visual menor).
- **Consumo y eficiencia:** 9 lotes, **15.024 estimados / 17.311 entrada reportada / 3.461 salida** (total reportado `20.772`). Primera pasada: 53 pares en 7 lotes (`12.999` est. / `15.047` entrada / `3.072` salida). Segunda pasada: 6 pares en 2 lotes (`2.025` est. / `2.264` entrada / `389` salida). **0 pares omitidos por `RUN_LIMIT`** (`157` por `LOW_PRIORITY`). La entrada por par bajó de `~357,5` tokens en D004 (`16.088 / 45`) a `~293,4` en D005 (`17.311 / 59`, **−17,9 %**). El estimador v7 quedó **13,2 % por debajo** de la entrada real (`15.024` vs `17.311`).
- **Hallazgo de `confidence` en 2.ª pasada:** sumar `P(equivalent_wording) + P(interchangeable_variants)` corrigió la probabilidad y el margen (`98 % / 97 %` en `gaseosa helada`, `100 % / 100 %` en `sesame bagel`), pero la `confidence` escalar que calcula TypeSafe internamente siguió cayendo (`60 %` y `77 %`, ambas `< 85 %`) porque la API aún dividía la masa positiva entre dos opciones.
- **Hallazgo de ranking (top 3):** los avisos fueron `colectivo · pasaje colectivo` (`S/ 55`, 11d), `cúster · pasaje cúster` (`S/ 22`, 11d) y `espresso · espreso` (`S/ 63`, 9d). Al priorizar `distinctDates` antes que `subtotal`, quedaron fuera del top 3 hábitos de mayor monto: `pan chicharrón` (`S/ 98`, 8d), `cerveza · chela` (`S/ 80`, 8d) y `torta chocolate` (`S/ 70`, 7d).

*Nota metodológica:* al inspeccionar los resultados de D005 para diseñar las mejoras `v8`, D005 pasa a ser conjunto de diagnóstico/regresión y deja de ser *holdout* ciego estricto para `v8` en adelante.

### D005 tras Paso 1 (análisis v4 / Jev v8, `7877fe4`)

**Ventana:** 17 nov.–16 dic. de 2026 (misma ventana exacta que `v7`, moneda `PEN`, límite `S/ 15,00`, segunda pasada activada). Evalúa los 4 ajustes del Paso 1 (`v8-review` en 3 opciones, desambiguación de `"paquete"`, consistencia entre hermanos en `GroupPlan.build` y calibración del estimador).

| Indicador (D005) | Sin IA (v4) | Con Jev `v7` | Con Jev `v8` |
|---|---:|---:|---:|
| Hábitos positivos completos | 8/18 (44,4 %) | 12/18 (66,7 %) | **14/18 (77,8 %)** |
| Semánticos enviados / unidos | — | 9/10 enviados · 4/10 unidos | **10/10 enviados · 6/10 unidos** |
| Grupos visibles | 55 | 49 | **48** |
| Lotes enviados (P1 + P2) | — | 9 (7 + 2) | **8 (7 + 1)** |
| Pares evaluados (P1 + P2) | — | 59 (53 + 6) | **58 (54 + 4)** (`0` `RUN_LIMIT`, `159` `LOW_PRIORITY`) |
| Tokens estimados | — | 15.024 (−13,2 % vs real) | **17.239 (+4,4 % vs real)** |
| Entrada reportada (facturable) | — | 17.311 (~293,4/par) | **16.519 (~284,8/par)** |
| Salida reportada (sin costo en Jev) | — | 3.461 | **3.316** (total reportado `19.835`) |

- **Resultados por caso semántico (10 esperados):**
  - **Ganados en `v8` (+3):** `gaseosa / gaseosa helada` (`86 %` → **`97 % / 96 % / 95 %`**, `S/ 35,00`, Aviso n.º 3), `yogurt / yogurt fresa` (`81 %` → **`99 % / 98 % / 98 %`**, `S/ 36,00`) y `bagel / sesame bagel` (**`92 % / 89 % / 85 %`** directo en P1, `S/ 56,00`).
  - **Conservados (3):** `espresso / espreso` (`100 %` P1, `S/ 63,00`), `cerveza / chela` (`100 %` P1, `S/ 80,00`) y `peaje / peaje autopista` (`97 %` P1, `S/ 52,50`).
  - **Regresión (−1):** `pastel chocolate / torta chocolate` cayó en P1 de `82 %` (`v7`, confirmado en P2 a `96 %`) a **`57 % / 43 % / 30 %`** (`v8`), sin haberse modificado las reglas de P1.
  - **No unidos (3):** `estacionamiento / cochera` (`90 % / 87 % / 85 %` P1 → `87 % / 80 % / 80 %` en P2 por impacto), `envío paquete / encomienda` (desbloqueado correctamente de `PACKAGED_GOODS`, pero puntuó `77 % / 69 % / 60 %` en P1, a 3 puntos del umbral `80 %` de P2) y `quinua / vaso quinua` (`RELATED_BUT_DISTINCT 43 % / 24 % / 10 %`).
- **Control `pan queso` (consistencia entre hermanos):** `pan con queso / pan queso` fue confirmado en P2 (`99 % / 98 % / 98 %`), pero `GroupPlan.build` lo mantuvo en **`Grupos finales distintos`** porque la evaluación directa `pan con queso / pan de queso` falló (`54 % / 39 % / 26 %`). El trío quedó bloqueado; permaneció la unión directa de 2 nodos `pan queso · pan de queso` (`99 %`, `S/ 24,00`, 4 compras) frente a `pan con queso` (`S/ 12,00`, 2 compras). Fuera de esa unión incorrecta, los demás controles obligatorios y los 3 ambiguos pasaron con **0 falsas fusiones** (`papa / papá` subió a `61 %`, aún separado).
- **Estimador calibrado:** P1 `15.829` est. vs `15.271` real (`+3,65 %`); P2 `1.410` est. vs `1.248` real (`+12,98 %`); total `17.239` vs `16.519` (`+4,36 %`).
- **Hallazgo estructural (techo de estabilidad de Jev):** sin cambiar ni una sola palabra de las reglas de P1, la variación del contexto de lote provocó oscilaciones de hasta **25 puntos** (`pastel/torta` `82 % → 57 %`, `quinua/vaso quinua` `60 % → 43 %`, `yogurt` `72 % → 81 %`, `cochera` `81 % → 90 %`). Esto evidencia que seguir ajustando umbrales o prompts en Jev tiene rendimientos decrecientes y motiva evaluar un LLM ligero en 1 llamada sobre un D006 ciego.
- **Top 3 y ranking:** los tres avisos resultantes fueron `colectivo · pasaje colectivo` (`S/ 55,00`, 11 d), `cúster · pasaje cúster` (`S/ 22,00`, 11 d) y `gaseosa · gaseosa helada` (`S/ 35,00`, 10 d) —subtotal combinado `S/ 112,00`, inferior a `S/ 140,00` en `v7`—, dejando fuera del top 3 hábitos de mayor monto (`pan chicharrón` `S/ 98`, `cerveza · chela` `S/ 80`, `espresso · espreso` `S/ 63`, `bagel · sesame bagel` `S/ 56`).

### Qué puede concluirse de la comparación

| Última corrida por conjunto | Correctos sin IA | Correctos con Jev | Cobertura (recall) con Jev | Precisión de fusiones observada\* | F1 hábitos | Desviaciones en controles revisados |
|---|---:|---:|---:|---:|---:|---|
| D003 (v3 / Jev v6, ciego) | 2/11 | 4/11 | 36,4 % | 100 % (4/4) | 53,3 % | 0 |
| D004 (v3 / Jev v6, ciego) | 2/8 | 4/8 | 50,0 % | 100 % (4/4) | 66,7 % | 0 |
| D005 (v4 / Jev v7, ciego) | 8/18 | 12/18 | 66,7 % | 85,7 % (12/14)† | 75,0 % | 1 trío (2 uniones) en control `pan queso`; 0 en resto |
| **D005 (v4 / Jev v8, diagnóstico)** | **8/18** | **14/18** | **77,8 %** | **93,3 % (14/15)†** | **84,8 %** | 1 par directo `pan queso · pan de queso` (trío bloqueado); 0 en resto |
| Acumulado ciego (D003+D004+D005 v7) | 12/37 | 20/37 | 54,1 % | 90,9 % (20/22)† | 67,8 % | 1 trío en `pan queso` |

*\*Precisión de fusiones = hábitos positivos correctamente unidos / total de grupos fusionados (locales + Jev). En D005 v8: `14` positivos unidos + `1` par de control ambiguo (`pan queso · pan de queso`) = `15` uniones finales (`14/15 = 93,3 %`; si solo se cuentan uniones hechas por Jev: `6/7 = 85,7 %`, y excluyendo el control ambiguo de conector `pan queso`, `100 %` sobre controles estrictos). †En D005 v7 hubo `12` positivos + `2` uniones en el trío `pan queso` (`12/14 = 85,7 %`; solo Jev `4/6 = 66,7 %`).*

Cobertura es **grupos esperados completos / grupos positivos etiquetados**. No se cuentan pares redundantes, separaciones ambiguas ni distintas versiones del mismo conjunto como observaciones independientes. Estas cifras no estiman precisión del producto: hay pocas fusiones, notas diseñadas por nosotros, dos ventanas que cambiaron entre versiones y ninguna encuesta de avisos. No hay resultado de precisión real para México, Colombia, Argentina, inglés ni notas mixtas. D001 y D002 permiten diagnóstico y regresión, pero no se suman al denominador de D003/D004. Buscamos medir por separado la exactitud de las fusiones, la cobertura de grupos y la utilidad del aviso.

### Evolución técnica histórica

| Cambio | Problema observado | Implementación y límites |
|---|---|---|
| Piloto persistente | Necesidad de detectar y notificar sin modificar movimientos. | V22 crea persistencia del Radar y reglas de acceso por cuenta; V23 conserva probabilidades y confianza para reutilización segura. Coordinador programa, invalida y guarda los resultados; UI de preferencias, bandeja y detalle. |
| Vista local | Esperar el planificador, editar fechas por SQL o usar cuentas nuevas para repetir una comparación demoraba el ensayo. | `RadarPreviewController`, `RadarPreviewService` y `RadarPreview.tsx`: «Mis movimientos» o fixtures cortos, sin IA o con Jev, solo en desarrollo, con cuenta permitida. La vista no publica avisos, no modifica movimientos ni lee/escribe caché semántica; con Jev sí reserva cuota. No equivale a activar el Radar de producción. |
| Estimación y contabilización | La estimación antigua se quedaba por debajo de lo reportado; la reserva mensual impedía posteriores corridas. | `RadarEvidenceSanitizer`, `RadarProperties`, `RadarEvaluationCoordinator` y `SpendingRadarRepository`: estimación con 220 por lote, 390 por pregunta y redondeo superior de caracteres filtrados / 2; reconciliación con uso informado, cuota de usuario y global. Evolución del presupuesto de prueba: 12.000 → 15.000 → 20.000. No es un tope de factura; reintentos y uso no informado limitan la comparación. |
| Búsqueda y priorización | Parejas correctas no se enviaban, o se gastaban lotes en candidatos irrelevantes. | `CandidateRetriever` y `RadarSemanticOrchestrator`: índice de palabras/trigramas y señales de similitud; candidatos textuales y de contexto; frecuencia de términos, mediana de precio, horario, compatibilidad de categoría y dispersión temporal para ordenar; cola global y lotes de hasta 8. Estas señales no son una autorización para unir ni se envían como importes/horarios a Jev. En D004 aún se observó concentración en un grupo frecuente. |
| Evidencia y segunda pasada | Confianza alta podía unir servicios distintos; una nota dudosa podía esconder una unión correcta. | `JevHabitClient`, `SemanticHabitClient` y `SemanticMergePolicy`: separar compra concreta, variante intercambiable, compra distinta y evidencia insuficiente; petición independiente. Umbral inicial 0,90 de probabilidad, 0,85 de confianza y 0,15 de margen; revisar positivos inciertos desde 0,80 con apoyo local, fusiones que alteran los avisos y rivales separados por menos de 0,08. Confirmación exige al menos 0,92 más los controles normales. Si falta evidencia o cuota, no unir por descarte. Los umbrales no se redujeron. |
| Resolución local de conectores | «jugo naranja» competía innecesariamente en Jev y una opción rival bloqueaba la unión correcta. | `RadarWordingResolver` y `SpendingTextNormalizer`: dos palabras literales en el mismo orden, frente a una única variante con `de`, `con`, `of` o `with`. Respeta categorías incompatibles, cantidades, puntuación, exclusiones y preferencias. Conserva miembros y una identidad estable con preferencia al historial. Los grupos locales ya resueltos no ocupan cupos de exploración puramente contextual. No es un lematizador ni una regla general de palabras contenidas. Análisis `v3`; preguntas `v6` y `v6-review`. |
| Hasta tres avisos | Un único ganador ocultaba otros hábitos válidos. | `RadarCandidateSelector`, `RadarEvaluationCoordinator` y [V24](../backend/src/main/resources/db/migration/V24__radar_top_three.sql): hasta tres posiciones y un patrón por periodo, sin duplicar posición ni patrón, preservando las notificaciones previas. Las preferencias, novedades y evidencia se evalúan por grupo. La vista muestra ganadores simulados y el motivo de revisión. |
| Análisis v4 y Jev v7 (`316c420`) | Regresión de 2.ª pasada, costo por lote, monopolio de un ancla y plurales/prefijos de tarifa sin resolver. | `RadarWordingResolver` (plurales regulares y prefijos `pasaje`/`boleto`/`fare` en misma categoría explícita no nula), `CandidateRetriever` (plural antes de diminutivo), `JevHabitClient` (`state.rules` compartido una vez por lote y suma de masa positiva en 2.ª pasada), `RadarSemanticOrchestrator` (caché de rechazos de revisión sin re-inyectar `SAME_HABIT`, tope `MAX_EXPLORATION_PER_ANCHOR = 3`, cobro exclusivo de `billedInputTokens`). Análisis `v4`; preguntas `v7` y `v7-review`. |
| Paso 1 — Jev v8 (`7877fe4`) | Caída de `confidence` en 2.ª pasada, veto de `"paquete"` en servicios, fusión en estrella y subestimación de tokens. | `JevHabitClient` (2.ª pasada colapsada a 3 opciones: `same_habit`, `conflict`, `insufficient_evidence`), `SemanticHabitClient` (`v8` / `v8-review`), `SpendingTextNormalizer` (desambiguación de `"paquete"` fuera de abarrotes), `RadarSemanticOrchestrator` (consistencia directa entre hermanos en `GroupPlan.build`), `RadarEvidenceSanitizer` (`480 + 215 * pairCount + ceil(chars / 2.0)`), `translations.ts` (clave `same_habit` ES/EN). |
