-- =====================================================================
--  Validación de 2026-12-16_pd_no_determinada.sql: las cuatro vistas ocultan el relleno técnico y no alteran las demás
--  evaluaciones. Falla (ORA-20905) con la primera diferencia. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  texto VARCHAR2(32767);
  n NUMBER;
  sin_pd NUMBER;
BEGIN
  FOR v IN (SELECT object_name, status FROM user_objects WHERE object_type = 'VIEW' AND object_name IN
             ('V_BANDEJA_SOLICITUDES', 'V_EXPEDIENTE_SOLICITUD', 'V_EVALUACION_SCORING', 'V_DECISION_CREDITO')) LOOP
    SELECT text INTO texto FROM user_views WHERE view_name = v.object_name;
    IF v.status <> 'VALID' OR INSTR(texto, 'nano-digital-v2-sin-pd') = 0 THEN
      RAISE_APPLICATION_ERROR(-20905, v.object_name || ' no oculta las evaluaciones sin PD o no es válida.');
    END IF;
  END LOOP;
  SELECT COUNT(*) INTO sin_pd FROM tb_evaluacion WHERE modelo = 'nano-digital-v2-sin-pd';
  SELECT COUNT(*) INTO n
    FROM tb_evaluacion e
    JOIN v_evaluacion_scoring v ON v.id_evaluacion = e.id_evaluacion
    JOIN v_expediente_solicitud x ON x.id_solicitud = e.id_solicitud
   WHERE (e.modelo = 'nano-digital-v2-sin-pd' AND COALESCE(v.pd_interna, v.pd_buro, v.pd_maestra, v.score_num, v.punto_corte, x.score, x.probabilidad_default, x.pd_interna, x.pd_buro, x.punto_corte) IS NULL
          AND v.categoria IS NULL AND x.categoria_riesgo IS NULL)
      OR (e.modelo <> 'nano-digital-v2-sin-pd' AND v.pd_interna = e.pd_interna AND v.pd_buro = e.pd_buro AND v.pd_maestra = e.pd_maestra
          AND v.score_num = e.score_num AND v.categoria = e.categoria AND v.punto_corte = e.punto_corte AND x.score = e.score_num
          AND x.probabilidad_default = e.pd_maestra AND x.pd_interna = e.pd_interna AND x.pd_buro = e.pd_buro
          AND x.punto_corte = e.punto_corte AND x.categoria_riesgo = e.categoria);
  SELECT COUNT(*) - n INTO n FROM tb_evaluacion;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20905, n || ' evaluaciones no coinciden entre tb_evaluacion y las vistas.'); END IF;
  SELECT COUNT(*) INTO n FROM v_decision_credito v JOIN tb_evaluacion e ON e.id_evaluacion = v.id_evaluacion
   WHERE (e.modelo = 'nano-digital-v2-sin-pd' AND (v.score_num IS NOT NULL OR v.categoria IS NOT NULL OR v.pd_maestra IS NOT NULL))
      OR (e.modelo <> 'nano-digital-v2-sin-pd' AND (v.score_num IS NULL OR v.categoria IS NULL OR v.pd_maestra IS NULL));
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20905, n || ' decisiones con indicadores que no corresponden.'); END IF;
  DBMS_OUTPUT.PUT_LINE('Validación PD no determinada: OK (' || sin_pd || ' evaluaciones sin PD)');
END;
/
