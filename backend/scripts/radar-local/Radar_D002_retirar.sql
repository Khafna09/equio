-- Execute the entire file on LOCAL equio, with the backend stopped.
-- Only deletes unchanged movements from the registered D002 load. Keeps categories.
DO $d002$
DECLARE
    account_id bigint := NULL; -- Same disposable account ID as the load script.
    removed_count integer;
BEGIN
    IF current_database() <> 'equio' OR
       (inet_server_addr() IS NOT NULL AND inet_server_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)) THEN
        RAISE EXCEPTION 'Se requiere equio en localhost';
    END IF;
    IF account_id IS NULL OR account_id <= 0 OR account_id = 2 THEN
        RAISE EXCEPTION 'Indica el ID de la cuenta desechable para D002 (no ID 2)';
    END IF;
    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2002);
    IF to_regclass('public.equio_radar_fixture_d002') IS NULL THEN
        RAISE NOTICE 'D002 no está cargado';
        RETURN;
    END IF;
    IF EXISTS (SELECT 1 FROM public.equio_radar_fixture_d002 WHERE fixture_user_id <> account_id) THEN
        RAISE EXCEPTION 'El ID no corresponde a esta carga de D002';
    END IF;
    DELETE FROM public.movements m USING public.equio_radar_fixture_d002 f
    WHERE m.user_id = account_id AND m.id = f.movement_id AND m.created_at = f.inserted_at
      AND m.source = 'MANUAL' AND m.version = 0 AND m.updated_at = f.inserted_at;
    GET DIAGNOSTICS removed_count = ROW_COUNT;
    IF EXISTS (SELECT 1 FROM public.movements m JOIN public.equio_radar_fixture_d002 f ON m.id = f.movement_id
               WHERE m.user_id = account_id) THEN
        RAISE EXCEPTION 'Hay filas de D002 modificadas. Se canceló toda la limpieza.';
    END IF;
    DROP TABLE public.equio_radar_fixture_d002;
    RAISE NOTICE 'D002: retirados % movimientos de la cuenta %', removed_count, account_id;
END;
$d002$;

