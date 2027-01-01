-- =====================================================================
--  Migración: motor de scoring KISS GLM v15.0, pricing RAROC y nanocrédito digital v2
--  Para bases creadas antes de este cambio (las nuevas ya lo traen en 01_esquema.sql,
--  02_catalogos.sql y 04_vistas.sql). Ejecutar después de 2026-12-10_alineacion_sad_v7.sql,
--  conectado como el dueño del esquema, y luego volver a ejecutar 04_vistas.sql completo.
--
--  1. tb_evaluacion.detalle: capacidad con piso INEC, 5 C's, PD interna (XGBoost o GLM),
--     PD del buró, PD maestra, pricing RAROC, veredicto maestro y explicación (RAG).
--  2. Producto 25: Nanocrédito Digital ($50 a $520, 1 a 6 meses).
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF

DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_EVALUACION' AND column_name = 'DETALLE';
  IF n = 0 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_evaluacion ADD (detalle CLOB CONSTRAINT ck_eval_detalle CHECK (detalle IS JSON))'; END IF;
END;
/

INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  SELECT 25, '625', 'MICROCREDITO', 'Nanocrédito digital', 'Nanocrédito Digital', NULL, 50, 520, 6, 25.12, NULL, NULL, NULL, NULL, NULL, 'N', 'Crédito 100 % digital desde la app, con cupo escalonado según tu puntaje.' FROM dual
   WHERE NOT EXISTS (SELECT 1 FROM tb_producto_credito WHERE id_producto = 25);

COMMIT;
