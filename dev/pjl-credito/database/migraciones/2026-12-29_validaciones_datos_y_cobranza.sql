-- =====================================================================
--  2026-12-29 · Validaciones de importes, versión de oferta y seguimiento de alertas
--  1) Crea BK_SIT_NEGATIVOS (bloque previo) para respaldar eventuales filas con importes
--     negativos en tb_situacion_financiera, normaliza a 0 y agrega ck_sit_no_negativo.
--  2) Agrega columna version (DEFAULT 1) en tb_condicion_credito.
--  3) Agrega columnas atendida_por y fecha_atencion en tb_alerta_cartera.
--  Idempotente. Después: 04_vistas.sql y 2026-12-29_validaciones_datos_y_cobranza_validacion.sql
--  Reversión: 2026-12-29_validaciones_datos_y_cobranza_rollback.sql
--  Conservación: conservar BK_SIT_NEGATIVOS como máximo 30 días tras validar en producción
--  y luego eliminarla con DROP TABLE bk_sit_negativos PURGE;
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM user_tables WHERE table_name = 'BK_SIT_NEGATIVOS';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'CREATE TABLE bk_sit_negativos AS
      SELECT id_solicitud, efectivo, bancos, mobiliario, vehiculos, bienes_inmuebles, cuentas_por_cobrar, otros_activos,
             cuentas_por_pagar, deudas_sfn_microcredito, deudas_sfn_consumo, deudas_sfn_comercial, deudas_sfn_vivienda,
             deudas_sector_comercial, otros_pasivos, sueldo, sueldo_conyuge, arriendos, pension_jubilacion, comisiones,
             remesas_intereses, ingreso_ventas, ingreso_ventas_conyuge, otros_ingresos, alimentacion, arriendo,
             servicios_basicos, gastos_financieros, transporte, educacion, salud, vestimenta, otros_egresos
        FROM tb_situacion_financiera
       WHERE 1 = 0';
  END IF;
END;
/
DECLARE
  n NUMBER;
BEGIN
  INSERT INTO bk_sit_negativos (
    id_solicitud, efectivo, bancos, mobiliario, vehiculos, bienes_inmuebles, cuentas_por_cobrar, otros_activos,
    cuentas_por_pagar, deudas_sfn_microcredito, deudas_sfn_consumo, deudas_sfn_comercial, deudas_sfn_vivienda,
    deudas_sector_comercial, otros_pasivos, sueldo, sueldo_conyuge, arriendos, pension_jubilacion, comisiones,
    remesas_intereses, ingreso_ventas, ingreso_ventas_conyuge, otros_ingresos, alimentacion, arriendo,
    servicios_basicos, gastos_financieros, transporte, educacion, salud, vestimenta, otros_egresos
  )
  SELECT sf.id_solicitud, sf.efectivo, sf.bancos, sf.mobiliario, sf.vehiculos, sf.bienes_inmuebles,
         sf.cuentas_por_cobrar, sf.otros_activos, sf.cuentas_por_pagar, sf.deudas_sfn_microcredito,
         sf.deudas_sfn_consumo, sf.deudas_sfn_comercial, sf.deudas_sfn_vivienda, sf.deudas_sector_comercial,
         sf.otros_pasivos, sf.sueldo, sf.sueldo_conyuge, sf.arriendos, sf.pension_jubilacion, sf.comisiones,
         sf.remesas_intereses, sf.ingreso_ventas, sf.ingreso_ventas_conyuge, sf.otros_ingresos, sf.alimentacion,
         sf.arriendo, sf.servicios_basicos, sf.gastos_financieros, sf.transporte, sf.educacion, sf.salud,
         sf.vestimenta, sf.otros_egresos
    FROM tb_situacion_financiera sf
   WHERE (sf.efectivo < 0 OR sf.bancos < 0 OR sf.mobiliario < 0 OR sf.vehiculos < 0 OR sf.bienes_inmuebles < 0
      OR sf.cuentas_por_cobrar < 0 OR sf.otros_activos < 0 OR sf.cuentas_por_pagar < 0
      OR sf.deudas_sfn_microcredito < 0 OR sf.deudas_sfn_consumo < 0 OR sf.deudas_sfn_comercial < 0
      OR sf.deudas_sfn_vivienda < 0 OR sf.deudas_sector_comercial < 0 OR sf.otros_pasivos < 0
      OR sf.sueldo < 0 OR sf.sueldo_conyuge < 0 OR sf.arriendos < 0 OR sf.pension_jubilacion < 0
      OR sf.comisiones < 0 OR sf.remesas_intereses < 0 OR sf.ingreso_ventas < 0 OR sf.ingreso_ventas_conyuge < 0
      OR sf.otros_ingresos < 0 OR sf.alimentacion < 0 OR sf.arriendo < 0 OR sf.servicios_basicos < 0
      OR sf.gastos_financieros < 0 OR sf.transporte < 0 OR sf.educacion < 0 OR sf.salud < 0
      OR sf.vestimenta < 0 OR sf.otros_egresos < 0)
     AND NOT EXISTS (SELECT 1 FROM bk_sit_negativos b WHERE b.id_solicitud = sf.id_solicitud);

  UPDATE tb_situacion_financiera
     SET efectivo                = GREATEST(efectivo, 0),
         bancos                  = GREATEST(bancos, 0),
         mobiliario              = GREATEST(mobiliario, 0),
         vehiculos               = GREATEST(vehiculos, 0),
         bienes_inmuebles        = GREATEST(bienes_inmuebles, 0),
         cuentas_por_cobrar      = GREATEST(cuentas_por_cobrar, 0),
         otros_activos           = GREATEST(otros_activos, 0),
         cuentas_por_pagar       = GREATEST(cuentas_por_pagar, 0),
         deudas_sfn_microcredito = GREATEST(deudas_sfn_microcredito, 0),
         deudas_sfn_consumo      = GREATEST(deudas_sfn_consumo, 0),
         deudas_sfn_comercial    = GREATEST(deudas_sfn_comercial, 0),
         deudas_sfn_vivienda     = GREATEST(deudas_sfn_vivienda, 0),
         deudas_sector_comercial = GREATEST(deudas_sector_comercial, 0),
         otros_pasivos           = GREATEST(otros_pasivos, 0),
         sueldo                  = GREATEST(sueldo, 0),
         sueldo_conyuge          = GREATEST(sueldo_conyuge, 0),
         arriendos               = GREATEST(arriendos, 0),
         pension_jubilacion      = GREATEST(pension_jubilacion, 0),
         comisiones              = GREATEST(comisiones, 0),
         remesas_intereses       = GREATEST(remesas_intereses, 0),
         ingreso_ventas          = GREATEST(ingreso_ventas, 0),
         ingreso_ventas_conyuge  = GREATEST(ingreso_ventas_conyuge, 0),
         otros_ingresos          = GREATEST(otros_ingresos, 0),
         alimentacion            = GREATEST(alimentacion, 0),
         arriendo                = GREATEST(arriendo, 0),
         servicios_basicos       = GREATEST(servicios_basicos, 0),
         gastos_financieros      = GREATEST(gastos_financieros, 0),
         transporte              = GREATEST(transporte, 0),
         educacion               = GREATEST(educacion, 0),
         salud                   = GREATEST(salud, 0),
         vestimenta              = GREATEST(vestimenta, 0),
         otros_egresos           = GREATEST(otros_egresos, 0)
   WHERE efectivo < 0 OR bancos < 0 OR mobiliario < 0 OR vehiculos < 0 OR bienes_inmuebles < 0
      OR cuentas_por_cobrar < 0 OR otros_activos < 0 OR cuentas_por_pagar < 0
      OR deudas_sfn_microcredito < 0 OR deudas_sfn_consumo < 0 OR deudas_sfn_comercial < 0
      OR deudas_sfn_vivienda < 0 OR deudas_sector_comercial < 0 OR otros_pasivos < 0
      OR sueldo < 0 OR sueldo_conyuge < 0 OR arriendos < 0 OR pension_jubilacion < 0
      OR comisiones < 0 OR remesas_intereses < 0 OR ingreso_ventas < 0 OR ingreso_ventas_conyuge < 0
      OR otros_ingresos < 0 OR alimentacion < 0 OR arriendo < 0 OR servicios_basicos < 0
      OR gastos_financieros < 0 OR transporte < 0 OR educacion < 0 OR salud < 0
      OR vestimenta < 0 OR otros_egresos < 0;
  COMMIT;

  SELECT COUNT(*) INTO n FROM user_constraints WHERE constraint_name = 'CK_SIT_NO_NEGATIVO';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_situacion_financiera ADD CONSTRAINT ck_sit_no_negativo CHECK (
      efectivo >= 0 AND bancos >= 0 AND mobiliario >= 0 AND vehiculos >= 0 AND bienes_inmuebles >= 0
      AND cuentas_por_cobrar >= 0 AND otros_activos >= 0 AND cuentas_por_pagar >= 0
      AND deudas_sfn_microcredito >= 0 AND deudas_sfn_consumo >= 0 AND deudas_sfn_comercial >= 0
      AND deudas_sfn_vivienda >= 0 AND deudas_sector_comercial >= 0 AND otros_pasivos >= 0
      AND sueldo >= 0 AND sueldo_conyuge >= 0 AND arriendos >= 0 AND pension_jubilacion >= 0
      AND comisiones >= 0 AND remesas_intereses >= 0 AND ingreso_ventas >= 0 AND ingreso_ventas_conyuge >= 0
      AND otros_ingresos >= 0 AND alimentacion >= 0 AND arriendo >= 0 AND servicios_basicos >= 0
      AND gastos_financieros >= 0 AND transporte >= 0 AND educacion >= 0 AND salud >= 0
      AND vestimenta >= 0 AND otros_egresos >= 0)';
  END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_CONDICION_CREDITO' AND column_name = 'VERSION';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_condicion_credito ADD (version NUMBER(6) DEFAULT 1 NOT NULL CONSTRAINT ck_cond_version CHECK (version >= 1))';
  END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'ATENDIDA_POR';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_alerta_cartera ADD (atendida_por NUMBER CONSTRAINT fk_alerta_usuario REFERENCES tb_usuario)';
  END IF;

  SELECT COUNT(*) INTO n FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'FECHA_ATENCION';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE tb_alerta_cartera ADD (fecha_atencion TIMESTAMP)';
  END IF;
END;
/
PROMPT Migración 2026-12-29 aplicada: validaciones de datos y cobranza. Ejecute la validación.
