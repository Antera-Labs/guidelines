-- =====================================================================
--  Validación de 2026-12-31_cartera_avisos_y_decision.sql. Falla (ORA-20921) si falta un objeto o una regla. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE exige (p_esperado NUMBER, p_que VARCHAR2) IS
  BEGIN
    IF n <> p_esperado THEN RAISE_APPLICATION_ERROR(-20921, p_que || ': ' || n || ' de ' || p_esperado || '.'); END IF;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE (table_name = 'TB_USUARIO' AND (column_name = 'INGRESO_ANTERIOR' OR (column_name = 'CLAVE_CAMBIADA' AND nullable = 'N')))
      OR (table_name = 'TB_VALIDACION_KYC' AND column_name IN ('REVISION_LISTAS','REVISADO_POR','MOTIVO_REVISION','FECHA_REVISION'))
      OR (table_name = 'TB_CONSULTA_EXTERNA' AND column_name = 'INFORMADO' AND nullable = 'N')
      OR (table_name = 'TB_CUOTA' AND (column_name = 'MORA_HASTA' OR (column_name = 'MORA_GENERADA' AND nullable = 'N')));
  exige(9, 'Columnas nuevas');
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE constraint_name IN ('CK_KYC_REVISION_LISTAS','CK_KYC_REVISION','CK_CEXT_INFORMADO','CK_CUOTA_MORA','PK_INT_AVISO','UK_INT_AVISO',
                             'FK_INT_AVISO_SOCIO','CK_INT_AVISO_TIPO','CK_INT_AVISO_RESULTADO','CK_INT_AVISO_MONTO','CK_INT_AVISO_CORREO','CK_INT_AVISO_INTENTOS')
     AND status = 'ENABLED' AND validated = 'VALIDATED';
  exige(12, 'Restricciones nuevas');
  SELECT COUNT(*) INTO n FROM user_indexes
   WHERE index_name IN ('UK_CREDITO_ORIGEN','UK_SOL_ORIGEN_EN_CURSO') AND uniqueness = 'UNIQUE' AND status = 'VALID';
  exige(2, 'Índices únicos de la operación de origen');
  SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name IN ('IX_INT_AVISO_CORREO','IX_INT_AVISO_SOCIO');
  exige(2, 'Índices de INT_AVISO');
  SELECT COUNT(*) INTO n FROM par_definicion WHERE codigo IN ('VIGENCIA_CONSULTAS_DIAS','INGRESO_MAXIMO_MENSUAL');
  exige(2, 'Definiciones de parámetros');
END;
/
PROMPT Validación cartera, avisos y decisión: OK
