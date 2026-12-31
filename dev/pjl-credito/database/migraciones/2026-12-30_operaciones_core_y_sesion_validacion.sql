-- =====================================================================
--  Validación de 2026-12-30_operaciones_core_y_sesion.sql. Falla (ORA-20917) si falta un objeto o una regla. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE exige (p_esperado NUMBER, p_que VARCHAR2) IS
  BEGIN
    IF n <> p_esperado THEN RAISE_APPLICATION_ERROR(-20917, p_que || ': ' || n || ' de ' || p_esperado || '.'); END IF;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE (table_name = 'TB_USUARIO' AND column_name = 'VERSION_SESION' AND nullable = 'N')
      OR (table_name = 'TB_DOCUMENTO' AND column_name IN ('REVISADO_POR','FECHA_REVISION','OBSERVACION_REVISION'))
      OR (table_name = 'INT_OPERACION_CORE' AND column_name = 'TASA_DESGRAVAMEN');
  exige(5, 'Columnas nuevas');
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE constraint_name IN ('CK_DOC_REVISION','PK_INT_OPERACION','UK_INT_OPERACION_CLAVE','FK_INT_OPERACION_SOL','FK_INT_OPERACION_CRED',
                             'CK_INT_OPERACION_TIPO','CK_INT_OPERACION_MONTO','CK_INT_OPERACION_ESTADO','CK_INT_OPERACION_INTENTOS')
     AND status = 'ENABLED' AND validated = 'VALIDATED';
  exige(9, 'Restricciones nuevas');
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE constraint_name = 'CK_INT_OPERACION_REF' AND status = 'ENABLED' AND validated = 'VALIDATED' AND search_condition_vc LIKE '%ACREDITACION%';
  exige(1, 'Referencia según el tipo de operación');
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE constraint_name = 'CK_SOL_ESTADO' AND status = 'ENABLED' AND validated = 'VALIDATED' AND search_condition_vc LIKE '%ACREDITANDO%';
  exige(1, 'Estado ACREDITANDO');
  SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name IN ('IX_INT_OPERACION_ESTADO','IX_INT_OPERACION_SOL','IX_INT_OPERACION_CRED');
  exige(3, 'Índices de INT_OPERACION_CORE');
END;
/
PROMPT Validación operaciones con el core y sesión: OK
