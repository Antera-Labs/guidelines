-- =====================================================================
--  Reversión de 2026-12-16_pd_no_determinada.sql. No borra datos: con evaluaciones sin PD guardadas se detiene, porque las
--  vistas anteriores mostrarían su relleno técnico como si fuera una PD real.
--  Si termina bien, ejecute el 04_vistas.sql de la versión anterior:
--    git show <versión-anterior>:dev/pjl-credito/database/04_vistas.sql > /tmp/04.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM tb_evaluacion WHERE modelo = 'nano-digital-v2-sin-pd';
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20904, n || ' evaluaciones sin PD determinada: las vistas anteriores mostrarían su relleno como PD.'); END IF;
END;
/
PROMPT Sin evaluaciones sin PD: puede ejecutar el 04_vistas.sql de la versión anterior.
