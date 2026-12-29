-- =====================================================================
--  2026-12-29 · Validaciones de importes, versión de oferta y seguimiento de alertas
--  Idempotente. Después: 2026-12-29_validaciones_datos_y_cobranza_validacion.sql
--  Reversión: 2026-12-29_validaciones_datos_y_cobranza_rollback.sql
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
UPDATE tb_situacion_financiera
   SET efectivo = GREATEST(efectivo, 0), bancos = GREATEST(bancos, 0), mobiliario = GREATEST(mobiliario, 0),
       vehiculos = GREATEST(vehiculos, 0), bienes_inmuebles = GREATEST(bienes_inmuebles, 0),
       cuentas_por_cobrar = GREATEST(cuentas_por_cobrar, 0), otros_activos = GREATEST(otros_activos, 0),
       cuentas_por_pagar = GREATEST(cuentas_por_pagar, 0), deudas_sfn_microcredito = GREATEST(deudas_sfn_microcredito, 0),
       deudas_sfn_consumo = GREATEST(deudas_sfn_consumo, 0), deudas_sfn_comercial = GREATEST(deudas_sfn_comercial, 0),
       deudas_sfn_vivienda = GREATEST(deudas_sfn_vivienda, 0), deudas_sector_comercial = GREATEST(deudas_sector_comercial, 0),
       otros_pasivos = GREATEST(otros_pasivos, 0), sueldo = GREATEST(sueldo, 0), sueldo_conyuge = GREATEST(sueldo_conyuge, 0),
       arriendos = GREATEST(arriendos, 0), pension_jubilacion = GREATEST(pension_jubilacion, 0),
       comisiones = GREATEST(comisiones, 0), remesas_intereses = GREATEST(remesas_intereses, 0),
       ingreso_ventas = GREATEST(ingreso_ventas, 0), ingreso_ventas_conyuge = GREATEST(ingreso_ventas_conyuge, 0),
       otros_ingresos = GREATEST(otros_ingresos, 0), alimentacion = GREATEST(alimentacion, 0),
       arriendo = GREATEST(arriendo, 0), servicios_basicos = GREATEST(servicios_basicos, 0),
       gastos_financieros = GREATEST(gastos_financieros, 0), transporte = GREATEST(transporte, 0),
       educacion = GREATEST(educacion, 0), salud = GREATEST(salud, 0), vestimenta = GREATEST(vestimenta, 0),
       otros_egresos = GREATEST(otros_egresos, 0)
 WHERE LEAST(efectivo, bancos, mobiliario, vehiculos, bienes_inmuebles, cuentas_por_cobrar, otros_activos,
             cuentas_por_pagar, deudas_sfn_microcredito, deudas_sfn_consumo, deudas_sfn_comercial,
             deudas_sfn_vivienda, deudas_sector_comercial, otros_pasivos, sueldo, sueldo_conyuge, arriendos,
             pension_jubilacion, comisiones, remesas_intereses, ingreso_ventas, ingreso_ventas_conyuge,
             otros_ingresos, alimentacion, arriendo, servicios_basicos, gastos_financieros, transporte,
             educacion, salud, vestimenta, otros_egresos) < 0;
COMMIT;
BEGIN
  FOR r IN (
    SELECT 'ALTER TABLE tb_situacion_financiera ADD CONSTRAINT ck_sit_no_negativo CHECK (efectivo >= 0 AND bancos >= 0 AND mobiliario >= 0 AND vehiculos >= 0 AND bienes_inmuebles >= 0 AND cuentas_por_cobrar >= 0 AND otros_activos >= 0 AND cuentas_por_pagar >= 0 AND deudas_sfn_microcredito >= 0 AND deudas_sfn_consumo >= 0 AND deudas_sfn_comercial >= 0 AND deudas_sfn_vivienda >= 0 AND deudas_sector_comercial >= 0 AND otros_pasivos >= 0 AND sueldo >= 0 AND sueldo_conyuge >= 0 AND arriendos >= 0 AND pension_jubilacion >= 0 AND comisiones >= 0 AND remesas_intereses >= 0 AND ingreso_ventas >= 0 AND ingreso_ventas_conyuge >= 0 AND otros_ingresos >= 0 AND alimentacion >= 0 AND arriendo >= 0 AND servicios_basicos >= 0 AND gastos_financieros >= 0 AND transporte >= 0 AND educacion >= 0 AND salud >= 0 AND vestimenta >= 0 AND otros_egresos >= 0)' AS ddl
      FROM dual WHERE NOT EXISTS (SELECT 1 FROM user_constraints WHERE constraint_name = 'CK_SIT_NO_NEGATIVO')
    UNION ALL
    SELECT 'ALTER TABLE tb_condicion_credito ADD (version NUMBER(6) DEFAULT 1 NOT NULL CONSTRAINT ck_cond_version CHECK (version >= 1))'
      FROM dual WHERE NOT EXISTS (SELECT 1 FROM user_tab_columns WHERE table_name = 'TB_CONDICION_CREDITO' AND column_name = 'VERSION')
    UNION ALL
    SELECT 'ALTER TABLE tb_alerta_cartera ADD (atendida_por NUMBER CONSTRAINT fk_alerta_usuario REFERENCES tb_usuario)'
      FROM dual WHERE NOT EXISTS (SELECT 1 FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'ATENDIDA_POR')
    UNION ALL
    SELECT 'ALTER TABLE tb_alerta_cartera ADD (fecha_atencion TIMESTAMP)'
      FROM dual WHERE NOT EXISTS (SELECT 1 FROM user_tab_columns WHERE table_name = 'TB_ALERTA_CARTERA' AND column_name = 'FECHA_ATENCION')
  ) LOOP
    EXECUTE IMMEDIATE r.ddl;
  END LOOP;
END;
/
PROMPT Migración 2026-12-29 aplicada: validaciones de datos y cobranza. Ejecute la validación.
