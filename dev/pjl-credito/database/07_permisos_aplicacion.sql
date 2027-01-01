-- =====================================================================
--  Permisos mínimos de PJL_APP, el usuario con el que se conecta core-api: única lista, sacada de las sentencias de
--  core-api. Lo ejecutan la migración 2027-01-02 (como el dueño) y 07_usuario_aplicacion_base.sql (como el DBA, con
--  CURRENT_SCHEMA del dueño). Sin PJL_APP no hace nada. Repetible: concede lo que falta y retira lo que sobra.
--  S = SELECT (admite FOR UPDATE), R = READ (solo lectura, sin bloqueos), I = INSERT, U = UPDATE, D = DELETE, E = EXECUTE.
--  Las escrituras de cuotas, pagos, historial, provisiones y reportes pasan por PKG_CREDITO, con derechos del dueño.
-- =====================================================================
SET SERVEROUTPUT ON
DECLARE
  v_dueno  VARCHAR2(128) := SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA');
  n        NUMBER;
  v_lista  SYS.ODCIVARCHAR2LIST := SYS.ODCIVARCHAR2LIST(
    'TB_AUDITORIA:RI',
    'PKG_CREDITO:E',
    'TB_SOCIO:SIU', 'TB_USUARIO:SU', 'TB_RECUPERACION_CLAVE:SIU', 'TB_CONSENTIMIENTO_LOPDP:SIU', 'TB_CREDENCIAL_WEBAUTHN:SIU',
    'INT_RETO_WEBAUTHN:SIUD', 'TB_SOLICITUD_CREDITO:SIU', 'TB_ACTIVIDAD_ECONOMICA:SID', 'TB_CONYUGE:SID', 'TB_REFERENCIA:SID',
    'TB_BIEN:SID', 'TB_SITUACION_FINANCIERA:SID', 'TB_VALIDACION_KYC:SIUD', 'TB_DOCUMENTO:SIUD', 'TB_DATOS_INTERNOS:SID',
    'TB_CONSULTA_EXTERNA:SID', 'TB_FEATURE_VECTOR_LOCAL:SID', 'TB_EVALUACION:SIU', 'TB_DECISION:SI', 'TB_CONDICION_CREDITO:SIUD',
    'TB_CREDITO:SU', 'TB_PAGO:SU', 'TB_ALERTA_CARTERA:SU', 'TB_GESTION_COBRANZA:SIU', 'TB_SUBETAPA:SU',
    'INT_OPERACION_CORE:SIU', 'INT_AVISO:SIU', 'INT_MENSAJE_SALIDA:SIU', 'PAR_VALOR:SIU',
    'LOP_PEDIDO:SIU', 'LOP_SUPRESION:SI', 'LOP_ARCHIVO_BORRAR:SIUD', 'COB_RECAUDO:SIU', 'SOC_CAMBIO_CONTACTO:SIU',
    'TB_ETAPA:R', 'TB_PRODUCTO_CREDITO:R', 'TB_CUOTA:R', 'TB_HISTORIAL_SOLICITUD:R', 'TB_PROVISION:R', 'PAR_DEFINICION:R',
    'REP_DIARIO:R', 'LOP_TEXTO:R', 'VER_ESQUEMA:R',
    'V_BANDEJA_SOLICITUDES:R', 'V_EXPEDIENTE_SOLICITUD:R', 'V_LINEA_TIEMPO:R', 'V_KPI_ETAPAS:R', 'V_INDICADORES:R', 'V_CARTERA:R',
    'V_TABLA_AMORTIZACION:R', 'V_PROVISIONES_RESUMEN:R', 'V_TARIFARIO:R', 'LST_MORA_4M:R', 'LST_CARTERA_ACTIVA:R');
  FUNCTION nombre (p_letra VARCHAR2) RETURN VARCHAR2 IS
  BEGIN
    RETURN CASE p_letra WHEN 'S' THEN 'SELECT' WHEN 'R' THEN 'READ' WHEN 'I' THEN 'INSERT' WHEN 'U' THEN 'UPDATE'
                        WHEN 'D' THEN 'DELETE' WHEN 'E' THEN 'EXECUTE' END;
  END;
BEGIN
  SELECT COUNT(*) INTO n FROM all_users WHERE username = 'PJL_APP';
  IF n = 0 THEN
    DBMS_OUTPUT.PUT_LINE('PJL_APP no existe: sin permisos que conceder (07_usuario_aplicacion.sql, con el DBA).');
    RETURN;
  END IF;
  FOR x IN (SELECT REGEXP_SUBSTR(column_value, '^[^:]+') AS objeto, REGEXP_SUBSTR(column_value, '[^:]+$') AS letras FROM TABLE(v_lista)) LOOP
    SELECT COUNT(*) INTO n FROM all_objects WHERE owner = v_dueno AND object_name = x.objeto AND object_type IN ('TABLE','VIEW','PACKAGE');
    -- En una base a medio migrar el objeto puede no existir todavía: migrar.sql repite este guion al final
    IF n = 1 THEN
      FOR i IN 1 .. LENGTH(x.letras) LOOP
        EXECUTE IMMEDIATE 'GRANT ' || nombre(SUBSTR(x.letras, i, 1)) || ' ON ' || v_dueno || '.' || x.objeto || ' TO pjl_app';
      END LOOP;
    END IF;
  END LOOP;
  FOR p IN (SELECT a.table_name, a.privilege FROM all_tab_privs a
             WHERE a.grantee = 'PJL_APP' AND a.table_schema = v_dueno
               AND NOT EXISTS (SELECT 1 FROM TABLE(v_lista) l
                                WHERE REGEXP_SUBSTR(l.column_value, '^[^:]+') = a.table_name
                                  AND INSTR(REGEXP_SUBSTR(l.column_value, '[^:]+$'),
                                            DECODE(a.privilege, 'SELECT','S', 'READ','R', 'INSERT','I', 'UPDATE','U', 'DELETE','D', 'EXECUTE','E', '?')) > 0)) LOOP
    EXECUTE IMMEDIATE 'REVOKE ' || p.privilege || ' ON ' || v_dueno || '.' || p.table_name || ' FROM pjl_app';
  END LOOP;
END;
/
