-- =====================================================================
--  Primera cuenta de una base nueva (un ADMIN), sin clave utilizable. Como el dueño del esquema:
--    sqlplus SCORE_PJL@//host:1521/servicio @06_primer_admin.sql usuario "Nombre Apellido" correo@dominio
--  La persona crea su clave desde «¿Olvidaste tu clave?» de la Web Trx: el enlace llega a ese correo. Hasta entonces no
--  puede ingresar. Si ya hay un ADMIN activo no hace nada y termina con ORA-20950.
--  Con un proveedor de identidad activo el ingreso local está cerrado: enlace la cuenta allí.
-- =====================================================================
WHENEVER OSERROR EXIT FAILURE
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET DEFINE ON
SET VERIFY OFF
DECLARE
  n         NUMBER;
  v_usuario VARCHAR2(200) := LOWER(TRIM(q'~&1~'));
  v_nombre  VARCHAR2(400) := TRIM(q'~&2~');
  v_correo  VARCHAR2(400) := LOWER(TRIM(q'~&3~'));
  v_id      NUMBER;
BEGIN
  IF NOT NVL(REGEXP_LIKE(v_usuario, '^[a-z0-9._-]{3,40}$'), FALSE) OR v_nombre IS NULL OR LENGTH(v_nombre) > 120
     OR NOT NVL(REGEXP_LIKE(v_correo, '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$') AND LENGTH(v_correo) <= 120, FALSE) THEN
    RAISE_APPLICATION_ERROR(-20951, 'Datos no válidos: usuario (3 a 40: letras, números, punto, guion), nombre y correo.');
  END IF;
  LOCK TABLE tb_usuario IN EXCLUSIVE MODE;   -- dos ejecuciones a la vez no crean dos cuentas
  SELECT COUNT(*) INTO n FROM tb_usuario WHERE rol = 'ADMIN' AND activo = 'S';
  IF n > 0 THEN RAISE_APPLICATION_ERROR(-20950, 'Ya hay un administrador activo: no se crea otra cuenta.'); END IF;
  -- No es el resumen de ninguna clave: ninguna coincide hasta que la persona cree la suya
  INSERT INTO tb_usuario (usuario, nombre_completo, rol, correo, clave_hash)
  VALUES (v_usuario, v_nombre, 'ADMIN', v_correo, '{bcrypt}!sin-clave')
  RETURNING id_usuario INTO v_id;
  INSERT INTO tb_auditoria (usuario, accion, entidad, id_entidad, detalle)
  VALUES (SUBSTR(USER, 1, 40), 'ALTA_PRIMER_ADMIN', 'USUARIO', TO_CHAR(v_id), 'Cuenta ' || v_usuario || ' sin clave: la crea por recuperación');
  COMMIT;
END;
/
PROMPT Cuenta creada. Cree la clave desde «¿Olvidaste tu clave?» de la Web Trx.
