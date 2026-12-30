-- =====================================================================
--  Reversión de 2026-12-29_validaciones_datos_y_cobranza.sql. Idempotente.
--  Si existe BK_SIT_NEGATIVOS, restaura únicamente las columnas que eran negativas
--  y siguen en 0, preservando ediciones posteriores en el resto de columnas.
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
        sf.efectivo                = CASE WHEN b.efectivo < 0 AND sf.efectivo = 0 THEN b.efectivo ELSE sf.efectivo END,
        sf.bancos                  = CASE WHEN b.bancos < 0 AND sf.bancos = 0 THEN b.bancos ELSE sf.bancos END,
        sf.mobiliario              = CASE WHEN b.mobiliario < 0 AND sf.mobiliario = 0 THEN b.mobiliario ELSE sf.mobiliario END,
        sf.vehiculos               = CASE WHEN b.vehiculos < 0 AND sf.vehiculos = 0 THEN b.vehiculos ELSE sf.vehiculos END,
        sf.bienes_inmuebles        = CASE WHEN b.bienes_inmuebles < 0 AND sf.bienes_inmuebles = 0 THEN b.bienes_inmuebles ELSE sf.bienes_inmuebles END,
        sf.cuentas_por_cobrar      = CASE WHEN b.cuentas_por_cobrar < 0 AND sf.cuentas_por_cobrar = 0 THEN b.cuentas_por_cobrar ELSE sf.cuentas_por_cobrar END,
        sf.otros_activos           = CASE WHEN b.otros_activos < 0 AND sf.otros_activos = 0 THEN b.otros_activos ELSE sf.otros_activos END,
        sf.cuentas_por_pagar       = CASE WHEN b.cuentas_por_pagar < 0 AND sf.cuentas_por_pagar = 0 THEN b.cuentas_por_pagar ELSE sf.cuentas_por_pagar END,
        sf.deudas_sfn_microcredito = CASE WHEN b.deudas_sfn_microcredito < 0 AND sf.deudas_sfn_microcredito = 0 THEN b.deudas_sfn_microcredito ELSE sf.deudas_sfn_microcredito END,
        sf.deudas_sfn_consumo      = CASE WHEN b.deudas_sfn_consumo < 0 AND sf.deudas_sfn_consumo = 0 THEN b.deudas_sfn_consumo ELSE sf.deudas_sfn_consumo END,
        sf.deudas_sfn_comercial    = CASE WHEN b.deudas_sfn_comercial < 0 AND sf.deudas_sfn_comercial = 0 THEN b.deudas_sfn_comercial ELSE sf.deudas_sfn_comercial END,
        sf.deudas_sfn_vivienda     = CASE WHEN b.deudas_sfn_vivienda < 0 AND sf.deudas_sfn_vivienda = 0 THEN b.deudas_sfn_vivienda ELSE sf.deudas_sfn_vivienda END,
        sf.deudas_sector_comercial = CASE WHEN b.deudas_sector_comercial < 0 AND sf.deudas_sector_comercial = 0 THEN b.deudas_sector_comercial ELSE sf.deudas_sector_comercial END,
        sf.otros_pasivos           = CASE WHEN b.otros_pasivos < 0 AND sf.otros_pasivos = 0 THEN b.otros_pasivos ELSE sf.otros_pasivos END,
        sf.sueldo                  = CASE WHEN b.sueldo < 0 AND sf.sueldo = 0 THEN b.sueldo ELSE sf.sueldo END,
        sf.sueldo_conyuge          = CASE WHEN b.sueldo_conyuge < 0 AND sf.sueldo_conyuge = 0 THEN b.sueldo_conyuge ELSE sf.sueldo_conyuge END,
        sf.arriendos               = CASE WHEN b.arriendos < 0 AND sf.arriendos = 0 THEN b.arriendos ELSE sf.arriendos END,
        sf.pension_jubilacion      = CASE WHEN b.pension_jubilacion < 0 AND sf.pension_jubilacion = 0 THEN b.pension_jubilacion ELSE sf.pension_jubilacion END,
        sf.comisiones              = CASE WHEN b.comisiones < 0 AND sf.comisiones = 0 THEN b.comisiones ELSE sf.comisiones END,
        sf.remesas_intereses       = CASE WHEN b.remesas_intereses < 0 AND sf.remesas_intereses = 0 THEN b.remesas_intereses ELSE sf.remesas_intereses END,
        sf.ingreso_ventas          = CASE WHEN b.ingreso_ventas < 0 AND sf.ingreso_ventas = 0 THEN b.ingreso_ventas ELSE sf.ingreso_ventas END,
        sf.ingreso_ventas_conyuge  = CASE WHEN b.ingreso_ventas_conyuge < 0 AND sf.ingreso_ventas_conyuge = 0 THEN b.ingreso_ventas_conyuge ELSE sf.ingreso_ventas_conyuge END,
        sf.otros_ingresos          = CASE WHEN b.otros_ingresos < 0 AND sf.otros_ingresos = 0 THEN b.otros_ingresos ELSE sf.otros_ingresos END,
        sf.alimentacion            = CASE WHEN b.alimentacion < 0 AND sf.alimentacion = 0 THEN b.alimentacion ELSE sf.alimentacion END,
        sf.arriendo                = CASE WHEN b.arriendo < 0 AND sf.arriendo = 0 THEN b.arriendo ELSE sf.arriendo END,
        sf.servicios_basicos       = CASE WHEN b.servicios_basicos < 0 AND sf.servicios_basicos = 0 THEN b.servicios_basicos ELSE sf.servicios_basicos END,
        sf.gastos_financieros      = CASE WHEN b.gastos_financieros < 0 AND sf.gastos_financieros = 0 THEN b.gastos_financieros ELSE sf.gastos_financieros END,
        sf.transporte              = CASE WHEN b.transporte < 0 AND sf.transporte = 0 THEN b.transporte ELSE sf.transporte END,
        sf.educacion               = CASE WHEN b.educacion < 0 AND sf.educacion = 0 THEN b.educacion ELSE sf.educacion END,
        sf.salud                   = CASE WHEN b.salud < 0 AND sf.salud = 0 THEN b.salud ELSE sf.salud END,
        sf.vestimenta              = CASE WHEN b.vestimenta < 0 AND sf.vestimenta = 0 THEN b.vestimenta ELSE sf.vestimenta END,
        sf.otros_egresos           = CASE WHEN b.otros_egresos < 0 AND sf.otros_egresos = 0 THEN b.otros_egresos ELSE sf.otros_egresos END';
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
