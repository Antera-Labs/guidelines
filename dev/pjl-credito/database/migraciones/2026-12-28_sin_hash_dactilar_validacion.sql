-- =====================================================================
--  Validación de 2026-12-28_sin_hash_dactilar.sql. Falla (ORA-20910) si la columna sigue, si falta el S/N o si quedaron objetos
--  inválidos. Solo lee.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'CODIGO_DACTILAR_HASH';
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20910, 'tb_validacion_kyc conserva codigo_dactilar_hash.'); END IF;
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name = 'CODIGO_DACTILAR_VALIDADO';
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20910, 'Falta tb_validacion_kyc.codigo_dactilar_validado.'); END IF;
  SELECT COUNT(*) INTO n FROM user_objects WHERE status <> 'VALID';
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20910, n || ' objetos inválidos: recompílelos.'); END IF;
END;
/
PROMPT Validación sin hash del código dactilar: OK
