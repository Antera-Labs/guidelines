-- =====================================================================
--  Reversión de 2026-12-29_validaciones_datos_y_cobranza.sql. Idempotente.
--  Si existe BK_SIT_NEGATIVOS, restaura los importes originales antes de terminar.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_SIT_NO_NEGATIVO';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_situacion_financiera DROP CONSTRAINT ck_sit_no_negativo'; END IF;

  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'BK_SIT_NEGATIVOS';
  IF n = 1 THEN
    EXECUTE IMMEDIATE 'MERGE INTO tb_situacion_financiera sf
      USING bk_sit_negativos b
         ON (sf.id_solicitud = b.id_solicitud)
      WHEN MATCHED THEN UPDATE SET
        sf.efectivo = b.efectivo, sf.bancos = b.bancos, sf.mobiliario = b.mobiliario,
        sf.vehiculos = b.vehiculos, sf.bienes_inmuebles = b.bienes_inmuebles,
        sf.cuentas_por_cobrar = b.cuentas_por_cobrar, sf.otros_activos = b.otros_activos,
        sf.cuentas_por_pagar = b.cuentas_por_pagar, sf.deudas_sfn_microcredito = b.deudas_sfn_microcredito,
        sf.deudas_sfn_consumo = b.deudas_sfn_consumo, sf.deudas_sfn_comercial = b.deudas_sfn_comercial,
        sf.deudas_sfn_vivienda = b.deudas_sfn_vivienda, sf.deudas_sector_comercial = b.deudas_sector_comercial,
        sf.otros_pasivos = b.otros_pasivos, sf.sueldo = b.sueldo, sf.sueldo_conyuge = b.sueldo_conyuge,
        sf.arriendos = b.arriendos, sf.pension_jubilacion = b.pension_jubilacion,
        sf.comisiones = b.comisiones, sf.remesas_intereses = b.remesas_intereses,
        sf.ingreso_ventas = b.ingreso_ventas, sf.ingreso_ventas_conyuge = b.ingreso_ventas_conyuge,
        sf.otros_ingresos = b.otros_ingresos, sf.alimentacion = b.alimentacion,
        sf.arriendo = b.arriendo, sf.servicios_basicos = b.servicios_basicos,
        sf.gastos_financieros = b.gastos_financieros, sf.transporte = b.transporte,
        sf.educacion = b.educacion, sf.salud = b.salud, sf.vestimenta = b.vestimenta,
        sf.otros_egresos = b.otros_egresos';
    COMMIT;
  END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_CONDICION_CREDITO' AND column_name = 'VERSION';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_condicion_credito DROP COLUMN version'; END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'ATENDIDA_POR';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_alerta_cartera DROP COLUMN atendida_por'; END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'FECHA_ATENCION';
  IF n = 1 THEN EXECUTE IMMEDIATE 'ALTER TABLE tb_alerta_cartera DROP COLUMN fecha_atencion'; END IF;
END;
/
PROMPT Reversión 2026-12-29 aplicada.
