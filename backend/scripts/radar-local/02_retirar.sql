-- Solo para pgAdmin en la base local equio. Ejecutar el archivo completo.
DO $radar$
DECLARE
    cutoff date;
    n integer;
BEGIN
    IF current_database() <> 'equio' OR
       (inet_server_addr() IS NOT NULL AND inet_server_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)) THEN
        RAISE EXCEPTION 'Se requiere equio en localhost';
    END IF;
    PERFORM set_config('app.current_user_id', '2', true);
    PERFORM pg_advisory_xact_lock(761230, 2);
    IF to_regclass('public.equio_radar_fixture_2_v1') IS NULL THEN
        RAISE NOTICE 'No hay lote cargado';
        RETURN;
    END IF;
    DELETE FROM public.movements m USING public.equio_radar_fixture_2_v1 f
    WHERE m.id = f.movement_id AND m.user_id = 2 AND m.created_at = f.inserted_at
      AND m.source = 'MANUAL' AND m.version = 0 AND m.updated_at = f.inserted_at;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF EXISTS (SELECT FROM public.movements m JOIN public.equio_radar_fixture_2_v1 f ON m.id = f.movement_id
               WHERE m.user_id = 2) THEN
        RAISE EXCEPTION 'Hay movimientos del lote editados. Se cancela toda la limpieza; revísalos primero.';
    END IF;
    DROP TABLE public.equio_radar_fixture_2_v1;
    RAISE NOTICE 'Retirados % movimientos de prueba de la cuenta 2', n;
END;
$radar$;
