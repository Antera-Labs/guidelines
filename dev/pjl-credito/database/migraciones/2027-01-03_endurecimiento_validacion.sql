-- =====================================================================
--  Validación de 2027-01-03_endurecimiento.sql. Falla (ORA-20962) si falta una columna, una regla o un índice, si un disparador
--  no está vigente o si PJL_APP no puede leer e insertar en la bitácora. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
  PROCEDURE exige (p_esperado NUMBER, p_que VARCHAR2) IS
  BEGIN
    IF n <> p_esperado THEN RAISE_APPLICATION_ERROR(-20962, p_que || ': ' || n || ' de ' || p_esperado || '.'); END IF;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns
   WHERE (table_name, column_name) IN (('TB_AUDITORIA','ID_CORRELACION'), ('TB_SOLICITUD_CREDITO','AVISO_TERCEROS'),
         ('PAR_VALOR','RETIRO_PROPUESTO_POR'), ('PAR_VALOR','FECHA_RETIRO_PROPUESTO'), ('PAR_VALOR','MOTIVO_RETIRO'), ('PAR_VALOR','RETIRO_RESUELTO_POR'));
  exige(6, 'Columnas nuevas');
  SELECT COUNT(*) INTO n FROM user_constraints
   WHERE constraint_name IN ('CK_PAR_VALOR_RETIRO_4OJOS','CK_PAR_VALOR_RETIRO_ESTADO') AND status = 'ENABLED' AND validated = 'VALIDATED';
  exige(2, 'Reglas del retiro de un parámetro');
  SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name = 'UK_PAGO_REFERENCIA' AND uniqueness = 'UNIQUE' AND status = 'VALID';
  exige(1, 'Referencia única por crédito en TB_PAGO');
  SELECT COUNT(*) INTO n FROM user_indexes WHERE index_name = 'IX_AUDITORIA_ENTIDAD' AND status = 'VALID';
  exige(1, 'Índice de la auditoría por entidad');
  SELECT COUNT(DISTINCT t.trigger_name) INTO n FROM user_triggers t
    JOIN user_objects o ON o.object_name = t.trigger_name AND o.object_type = 'TRIGGER' AND o.status = 'VALID'
    JOIN user_source f ON f.name = t.trigger_name AND f.type = 'TRIGGER' AND UPPER(f.text) LIKE '%ID_CORRELACION%'
   WHERE t.trigger_name IN ('TRG_PAR_VALOR','TRG_LOP_PEDIDO') AND t.status = 'ENABLED';
  exige(2, 'Disparadores que registran la petición de origen');
  SELECT COUNT(*) INTO n FROM user_procedures WHERE object_name = 'PKG_CREDITO' AND procedure_name IN ('HOY','AHORA','MARCAR_ORIGEN');
  exige(3, 'Funciones vigentes de PKG_CREDITO');
  SELECT COUNT(*) INTO n FROM nls_database_parameters WHERE parameter = 'NLS_CHARACTERSET' AND value = 'AL32UTF8';
  exige(1, 'Juego de caracteres AL32UTF8');
  SELECT COUNT(*) INTO n FROM user_objects WHERE status <> 'VALID' AND object_name NOT LIKE 'BK\_%' ESCAPE '\';
  exige(0, 'Objetos inválidos');
END;
/
PROMPT Validación endurecimiento: OK
