# D003: registro cotidiano, Perú

Referencia fijada antes de correr Jev. Cuenta nueva en PostgreSQL local; moneda PEN, límite S/ 15,00 por compra. El script carga 333 movimientos: 327 gastos y 6 ingresos. La primera ventana contiene 165 gastos y 4 ingresos; los 164 movimientos restantes se distribuyen en los 60 días previos. El Radar puede leer esos días para evaluar continuidad; los subtotales de abajo son solo de la ventana reciente.

Las notas no vacías tienen 1 a 3 palabras. Se repite la misma anotación en distintas compras, alternando como máximo tres formas por hábito. Los ingresos y las notas vacías prueban elegibilidad, no semántica. La columna interna `habit` del SQL describe la intención del dato; no se escribe en los movimientos.

| Caso | Notas esperadas en el mismo grupo | Sin IA: referencia por nota | Con Jev: objetivo en la ventana |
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

Los subtotales «sin IA» separan las etiquetas salvo tildes y mayúsculas; si otra regla local ya las une, es un acierto del motor local. Los subtotales «con Jev» son el objetivo de agrupación, no una promesa ni una lista de avisos. Para café/americano, menú/almuerzo, recarga genérica y pasaje metro, la equivalencia se conoce por cómo se construyó el conjunto, no se deduce siempre de las notas en la vida real. Anotar «ambiguo» si Jev se abstiene con motivo razonable, sin convertirlo en regla universal.

**Controles obligatorios**
- Pan con pollo S/ 26,00 (4), recarga metro S/ 30,00 (3), cancha S/ 20,00 (4) y jugo caja S/ 21,00 (3) conservan su identidad.
- Chicha morada: S/ 30,00 (6) en solo dos días consecutivos, sin aviso por falta de dispersión.
- Tambo / TAMBO / tambo: S/ 72,00 (9), comercio sin detalle. No inventar un producto ni avisar solo por frecuencia.
- Tamal: S/ 60,00 (4) dentro del límite. El gasto de S/ 15,01 queda fuera del subtotal, pero el grupo completo suma S/ 75,01.
- Yape, pago qr y notas vacías: sin inferir el producto. Los ingresos llamados cafe y combi no aumentan los gastos del grupo.

**Registro de la ejecución**
1. Anotar ventana, rama/commit, modelo y si la segunda pasada estaba activa.
2. Ejecutar Mis movimientos sin IA y luego una vez con Jev. No cambiar datos, preferencias, cuota ni umbrales entre ambas.
3. Para cada caso anotar: completo, parcial, separado, unión incorrecta o ambiguo. Distinguir «no enviado», «no confirmado» y «agrupado sin aviso». Revisar los 12 grupos y los controles antes de mirar el top tres.
4. Guardar los tres avisos, lotes y tokens estimados/reportados por pasada. Un grupo correcto fuera del top tres no cuenta como error semántico.

