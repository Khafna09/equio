-- D002 ampliado: pgAdmin, base equio LOCAL, backend detenido.
-- Cuenta 4. Conserva D002 original. No ejecutar en otra base.
DO $d002_peru$
DECLARE
    account_id constant bigint := 4;
    cutoff date;
    run_limit numeric;
    required_categories text[] := ARRAY['Comida','Mercado','Transporte','Educación','Servicios','Salud','Hogar','Ocio'];
    missing_or_duplicate text;
    recent_expenses integer;
    inserted_count integer;
BEGIN
    IF current_database() <> 'equio' OR
       (inet_server_addr() IS NOT NULL AND inet_server_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)) THEN
        RAISE EXCEPTION 'Se requiere equio en localhost';
    END IF;
    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2002);
    IF to_regclass('public.equio_radar_fixture_d002_peru') IS NOT NULL THEN
        RAISE NOTICE 'La ampliación ya está cargada. No se insertaron duplicados.';
        RETURN;
    END IF;
    IF to_regclass('public.equio_radar_fixture_d002') IS NULL THEN
        RAISE EXCEPTION 'No se encontró el registro de carga original de D002';
    END IF;
    IF (SELECT count(*) FROM public.equio_radar_fixture_d002 f
        JOIN public.movements m ON m.id = f.movement_id AND m.user_id = account_id
        WHERE f.fixture_user_id = account_id) <> 57 THEN
        RAISE EXCEPTION 'No se encontraron los 57 movimientos originales de D002 en la cuenta 4';
    END IF;
    SELECT (CURRENT_TIMESTAMP AT TIME ZONE r.timezone)::date, r.max_amount
    INTO cutoff, run_limit
    FROM public.radar_preferences r JOIN public.profiles p USING (user_id)
    WHERE r.user_id = account_id AND p.currency = 'PEN'
      AND r.max_amount_currency = 'PEN' AND r.frequency <> 'DISABLED';
    IF cutoff IS NULL OR run_limit IS DISTINCT FROM 15::numeric THEN
        RAISE EXCEPTION 'En la cuenta 4 se requiere Radar activo y límite S/ 15,00';
    END IF;
    SELECT string_agg(required.name, ', ') INTO missing_or_duplicate
    FROM unnest(required_categories) AS required(name)
    WHERE (SELECT count(*) FROM public.categories c
           WHERE c.user_id = account_id AND lower(trim(c.name)) = lower(required.name)) <> 1;
    IF missing_or_duplicate IS NOT NULL THEN
        RAISE EXCEPTION 'Categorías ausentes o duplicadas: %', missing_or_duplicate;
    END IF;
    SELECT count(*) INTO recent_expenses
    FROM public.movements m WHERE m.user_id = account_id AND m.type = 'EXPENSE'
        AND m.date >= cutoff - 90 AND m.date < cutoff;
    IF recent_expenses + 365 > 2000 THEN
        RAISE EXCEPTION 'Demasiados gastos previos en 90 días: %', recent_expenses;
    END IF;

    CREATE TABLE public.equio_radar_fixture_d002_peru (
        movement_id bigint PRIMARY KEY, inserted_at timestamp NOT NULL
    );
    WITH routines(category, at_time, notes, prices, ages) AS (
        VALUES
          ('Transporte','07:06',ARRAY['corredor azul','pasaje corredor','corredor pa la ofi','pasje corredor','bus azul oficina'],ARRAY[2.5,2.5,2.8],ARRAY[2,4,7,9,12,14,16,19,21,23,26,28,31,34,36,39,41,44,46,49,51,54,56,59,61,64,66,69,71,74,76,79,81,84,86,89]),
          ('Transporte','18:35',ARRAY['metropolitano vuelta','metro bus de regreso','recarga del metropolitano','metropolitano pa casa'],ARRAY[3.2,3.5,10,3.2,3.5],ARRAY[3,6,9,13,17,21,24,27,31,35,39,43,46,51,54,59,64,67,70,75,79,83,87,90]),
          ('Comida','07:44',ARRAY['pan con palta','pancito c palta','pan c/ palta desayuno','pan palta en la esquina'],ARRAY[3.5,4,4.5,5],ARRAY[2,5,8,13,17,19,23,27,31,35,39,44,47,51,55,59,62,66,70,74,78,82,86,89]),
          ('Comida','09:28',ARRAY['café pasado','Cafe pasado','caf pasado pa despertar','americano chico','café americano de la esquina'],ARRAY[5,6,7,6,5.5],ARRAY[1,4,8,11,15,18,22,25,29,33,37,40,45,48,52,56,60,63,68,72,76,81,85,88]),
          ('Comida','13:08',ARRAY['menú de la tía','menu d la tia','menu con sopa','almuerzo ejecutivo chamba','menú pa llevar de la tía'],ARRAY[12,13,15,16,14],ARRAY[1,3,6,8,10,14,17,20,22,24,27,30,32,35,38,40,43,45,48,51,53,57,60,62,65,69,72,74,77,80,82,85,88,90]),
          ('Comida','16:13',ARRAY['marcianito de fresa','marciano fresa','heladito en bolsita fresa','marcianito fresa pa la peque'],ARRAY[1.5,2,2.5,2],ARRAY[2,6,11,15,20,25,29,34,39,43,49,53,58,64,68,73,78,83,88]),
          ('Comida','16:47',ARRAY['alfajor chico','alfajorcito de maicena','alfa jor maicena','alfajor de la bodega'],ARRAY[3,4,4.5,3.5],ARRAY[3,7,12,18,23,28,32,37,42,48,54,58,63,69,73,79,84,89]),
          ('Comida','11:37',ARRAY['juguito de naranja','jugo naranja recién hecho','naranja exprimida','jugo de nroja'],ARRAY[6,7,8,7],ARRAY[1,6,10,15,20,25,30,34,39,44,48,54,59,64,68,74,79,84,89]),
          ('Mercado','18:14',ARRAY['huevos media docena','1/2 docena de huevos','huevitos pa la semana'],ARRAY[6,6.5,7,6],ARRAY[4,10,17,24,31,38,45,52,59,66,73,80,87]),
          ('Mercado','18:29',ARRAY['pan de molde bolsa','pan molde bolsa familiar','pan de molde p/ lonchera'],ARRAY[8,9,10.5],ARRAY[3,10,17,24,31,38,45,52,59,66,73,80,87]),
          ('Mercado','17:59',ARRAY['café molido bolsa 250 g','cafe molido cuarto kilo','café en grano bolsa 250g'],ARRAY[12,14,18,15],ARRAY[5,12,19,26,33,40,47,54,61,68,75,82,89]),
          ('Mercado','19:19',ARRAY['néctar naranja caja 1 l','jugo de naranja de caja 1L','nectar naranja litro'],ARRAY[6,7,8],ARRAY[5,12,20,27,33,41,48,53,61,68,73,81,88]),
          ('Educación','13:26',ARRAY['impresión de separata','imprimi separata del insti','print separata','separata impresa'],ARRAY[2.5,3,4,3.5],ARRAY[3,9,14,21,28,35,42,48,55,61,67,73,80,87]),
          ('Servicios','18:10',ARRAY['recarga de datos','recarga celu 5 lucas','paquetito de megas','recarguita internet celu'],ARRAY[5,5,6,5],ARRAY[5,12,19,26,33,40,47,54,61,68,75,82,89]),
          ('Salud','17:55',ARRAY['suero oral farmacia','sales de rehidratación','suero rehidratante'],ARRAY[6,7,8],ARRAY[2,9,22,35,53,68,84]),
          ('Ocio','20:12',ARRAY['pichanga cancha','aporte para pichanga','cuota fulbito los jueves','cancha de fulbito'],ARRAY[8,10,10,12],ARRAY[2,9,16,23,30,37,44,51,58,65,72,79,86]),
          ('Mercado','18:42',ARRAY['tambo','TAMBO','tambo'],ARRAY[7,9,12],ARRAY[4,11,18,25,32,39,46,53,60,67,74,81,88]),
          (NULL,'20:28',ARRAY['yape','pago qr','efectivo','no me acuerdo','compra'],ARRAY[2.5,4,7,12,15],ARRAY[3,6,10,14,19,23,28,33,38,44,49,55,60,65,70,76,81,86,90])
    ), incidental(kind, category, note, price, at_time, age) AS (
        VALUES
          ('EXPENSE','Servicios','luz depa',67.8,'19:04',4),
          ('EXPENSE','Servicios','recibo luz',73.4,'18:49',34),
          ('EXPENSE','Servicios','luz de la casa',68.1,'20:11',64),
          ('EXPENSE','Servicios','internet casa',85,'21:34',7),
          ('EXPENSE','Servicios','pago wifi',85,'21:24',37),
          ('EXPENSE','Servicios','internet del depa',85,'20:55',67),
          ('EXPENSE','Hogar','alquiler del depa',950,'20:01',1),
          ('EXPENSE','Hogar','alquiler',950,'21:10',31),
          ('EXPENSE','Hogar','renta mes',950,'20:05',61),
          ('EXPENSE','Hogar','balón de gas',51,'19:09',11),
          ('EXPENSE','Hogar','detergente y lejía',23.8,'11:44',19),
          ('EXPENSE','Hogar','cinta y focos',15.01,'18:19',27),
          ('EXPENSE','Mercado','fruta y verduras mercado',37,'11:22',5),
          ('EXPENSE','Mercado','papa arroz cebolla',27.8,'10:37',12),
          ('EXPENSE','Mercado','verduras pa la semana',32.2,'12:21',19),
          ('EXPENSE','Mercado','fideos y aceite',28.4,'11:12',25),
          ('EXPENSE','Salud','consulta dental',80,'18:25',6),
          ('EXPENSE','Salud','paracetamol blister',6,'18:31',6),
          ('EXPENSE','Salud','bloqueador 50 ml',43,'17:56',19),
          ('EXPENSE','Salud','curitas',3.5,'11:35',25),
          ('EXPENSE','Comida','chaufita con la gente',28,'20:54',8),
          ('EXPENSE','Comida','ceviche x cumple de mi vieja',45,'14:32',16),
          ('EXPENSE','Comida','sanguchito de pollo',8,'12:34',21),
          ('EXPENSE','Comida','chifle pa la tarde',3,'16:38',28),
          ('EXPENSE','Ocio','fichas feria del barrio',4,'13:01',9),
          ('EXPENSE','Ocio','fichas feria del barrio',4,'13:48',9),
          ('EXPENSE','Ocio','fichas feria del barrio',4,'15:29',9),
          ('EXPENSE','Ocio','fichas feria del barrio',4,'13:18',10),
          ('EXPENSE','Ocio','fichas feria del barrio',4,'14:56',10),
          ('EXPENSE','Ocio','fichas feria del barrio',4,'16:31',10),
          ('EXPENSE','Transporte','taxi a casa por lluvia',22,'22:05',12),
          ('EXPENSE','Transporte','movilidad para llevar cajas',25,'13:15',26),
          ('EXPENSE','Comida','delivery cena con mi hermana',23,'21:40',26),
          ('EXPENSE','Educación','cuota taller de inglés',120,'10:20',7),
          ('EXPENSE','Educación','lapicero y fólder',3.5,'13:22',14),
          ('EXPENSE','Ocio','cine con los patas',28,'21:45',25),
          ('INCOME',NULL,'sueldo',2400,'09:19',2),
          ('INCOME',NULL,'planilla',2400,'09:04',32),
          ('INCOME',NULL,'sueldo mes anterior',2400,'09:11',62),
          ('INCOME',NULL,'me devolvieron su parte del chifa',14,'18:44',7),
          ('INCOME',NULL,'reembolso movilidad',22,'11:07',11),
          ('INCOME',NULL,'pichanga cancha',10,'22:15',9),
          ('INCOME',NULL,'yape del trabajo extra',120,'19:45',24)
    ), sample AS (
        SELECT 'EXPENSE' AS kind, r.category,
               r.notes[1 + ((d.pos - 1) % cardinality(r.notes))::int] AS note,
               r.prices[1 + ((d.pos - 1 + (d.pos - 1) / cardinality(r.notes)) % cardinality(r.prices))::int] AS price,
               r.at_time::time + make_interval(mins => ((d.age * 13) % 29 - 14)) AS at_time,
               d.age
        FROM routines r CROSS JOIN LATERAL unnest(r.ages) WITH ORDINALITY AS d(age,pos)
        UNION ALL
        SELECT kind, category, note, price, at_time::time, age FROM incidental
    ), loaded AS (
        INSERT INTO public.movements(user_id,date,type,amount,category_id,description,created_at,updated_at)
        SELECT account_id, (cutoff - s.age) + s.at_time, s.kind, s.price, c.id, s.note, localtimestamp, localtimestamp
        FROM sample s
        LEFT JOIN public.categories c ON c.user_id = account_id AND lower(trim(c.name)) = lower(s.category)
        RETURNING id, created_at
    )
    INSERT INTO public.equio_radar_fixture_d002_peru SELECT id, created_at FROM loaded;
    GET DIAGNOSTICS inserted_count = ROW_COUNT;
    IF inserted_count <> 372 THEN
        RAISE EXCEPTION 'Carga incompleta: %, se esperaban 372 movimientos', inserted_count;
    END IF;
    RAISE NOTICE 'Ampliación D002 (cuenta 4): % nuevos movimientos. Ventana de prueba: % / %.',
        inserted_count, cutoff - 30, cutoff - 1;
END;
$d002_peru$;

