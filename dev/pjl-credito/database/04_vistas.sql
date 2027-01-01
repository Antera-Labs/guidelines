-- =====================================================================
--  04_vistas.sql — 12 vistas analíticas V_* y 3 listas LST_* (SAD v2.1.0 §10.1, Tabla 9.2)
--  Las consumen core-api (Web Trx y App del Socio nunca leen Oracle directamente) y, en
--  solo lectura, el repositorio BI / Reporting (JDBC 1521/2484 sobre V_*).
--  Las evaluaciones con modelo «nano-digital-v2-sin-pd» no tienen PD determinada (ADR 0008): sus columnas obligatorias de
--  tb_evaluacion llevan un relleno técnico, y las vistas devuelven NULL en PD, score, categoría y punto de corte.
-- =====================================================================

-- Bandeja de solicitudes (todas las etapas) ---------------------------
CREATE OR REPLACE VIEW v_bandeja_solicitudes AS
SELECT s.id_solicitud,
       'SC-' || TO_CHAR(s.fecha_solicitud, 'YYYY') || '-' || LPAD(TO_CHAR(s.id_solicitud), 6, '0') AS numero,
       s.id_socio,
       so.numero_socio,
       so.identificacion       AS cedula,
       so.nombres || ' ' || so.apellido_paterno || NVL2(so.apellido_materno, ' ' || so.apellido_materno, '') AS socio,
       so.celular,
       p.id_producto,
       p.codigo                AS codigo_producto,
       p.nombre                AS producto,
       p.segmento,
       s.tipo_credito,
       s.monto_solicitado,
       s.plazo_meses,
       s.destino,
       s.canal,
       s.agencia,
       s.id_etapa,
       e.nombre                AS etapa,
       s.id_subetapa,
       se.nombre               AS subetapa,
       s.estado,
       s.dictamen,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.score_num END AS score,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.categoria END AS categoria_riesgo,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.pd_maestra END AS probabilidad_default,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.pd_interna END AS pd_interna,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.pd_buro END AS pd_buro,
       ev.tasa_raroc,
       s.tipo_operacion,
       ev.ratio_cuota_ingreso,
       cc.monto_aprobado,
       cc.cuota_mensual,
       cc.tasa_nominal,
       u.nombre_completo       AS asesor,
       s.fecha_solicitud,
       s.fecha_etapa,
       s.fecha_cierre,
       ROUND((CAST((SELECT pkg_credito.ahora FROM dual) AS DATE) - CAST(s.fecha_etapa AS DATE)) * 24, 1)  AS horas_en_etapa,
       ROUND(CAST(NVL(s.fecha_cierre, (SELECT pkg_credito.ahora FROM dual)) AS DATE) - CAST(s.fecha_solicitud AS DATE), 2) AS dias_totales,
       CASE WHEN s.id_consentimiento IS NOT NULL THEN 'S' ELSE 'N' END AS tiene_consentimiento
  FROM tb_solicitud_credito s
  JOIN tb_socio so            ON so.id_socio = s.id_socio
  JOIN tb_producto_credito p  ON p.id_producto = s.id_producto
  JOIN tb_etapa e             ON e.id_etapa = s.id_etapa
  JOIN tb_subetapa se         ON se.id_subetapa = s.id_subetapa
  LEFT JOIN tb_evaluacion ev  ON ev.id_solicitud = s.id_solicitud
  LEFT JOIN tb_condicion_credito cc ON cc.id_solicitud = s.id_solicitud
  LEFT JOIN tb_usuario u      ON u.id_usuario = s.id_asesor;

-- Expediente: una fila con todo lo necesario para la cabecera y las etapas 1-4
CREATE OR REPLACE VIEW v_expediente_solicitud AS
SELECT b.*,
       so.apellido_paterno, so.apellido_materno, so.nombres, so.fecha_nacimiento,
       TRUNC(MONTHS_BETWEEN((SELECT pkg_credito.hoy FROM dual), so.fecha_nacimiento) / 12) AS edad,
       so.sexo, so.estado_civil, so.nacionalidad, so.cargas_familiares, so.separacion_bienes,
       so.instruccion, so.profesion, so.tipo_vivienda, so.tiempo_residencia_meses,
       so.calle_principal, so.calle_transversal, so.numero_casa, so.referencia_ubicacion,
       so.provincia, so.canton, so.parroquia, so.barrio, so.telefono, so.correo,
       so.fecha_ingreso AS fecha_ingreso_socio,
       s.tipo_pago, s.calidad, s.es_pep, s.declara_licitud, s.observaciones,
       s.croquis_casa_lat, s.croquis_casa_lng, s.croquis_negocio_lat, s.croquis_negocio_lng,
       s.id_consentimiento,
       cl.fecha_otorgamiento AS consentimiento_fecha, cl.vigente_hasta AS consentimiento_vigencia, cl.canal AS consentimiento_canal,
       cl.verificado_biometria AS consentimiento_biometria, cl.metodo_verificacion AS consentimiento_metodo,
       -- Situación financiera
       sf.total_activos, sf.total_pasivos, sf.patrimonio, sf.total_ingresos, sf.total_egresos, sf.disponible,
       -- KYC
       k.cedula_verificada, k.datos_validados, k.codigo_dactilar_validado, k.metodo_biometrico_dispositivo,
       k.nombre_registro_civil, k.lista_uafe, k.lista_ofac, k.lista_onu,
       k.resultado AS kyc_resultado, k.fecha AS kyc_fecha,
       -- Resolución de Cumplimiento sobre una coincidencia en listas; el motivo es reservado y no sale de la tabla
       k.revision_listas,
       -- Datos internos (core)
       di.antiguedad_meses, di.saldo_ahorros, di.saldo_certificados, di.saldo_plazo_fijo, di.creditos_anteriores,
       di.creditos_cancelados, di.max_dias_mora_historico, di.comportamiento,
       -- Evaluación
       ev.calidad_datos_pct, ev.valores_imputados, ev.inconsistencias_depuradas,
       ev.filtro_edad, ev.filtro_capacidad_minima, ev.filtro_mora_vigente, ev.filtro_sobreendeudamiento, ev.filtro_listas, ev.supera_filtros,
       ev.ingreso_mensual, ev.gasto_mensual, ev.cuota_propuesta, ev.cuotas_sfn, ev.nivel_endeudamiento, ev.flujo_disponible,
       ev.modelo, CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.punto_corte END AS punto_corte, ev.factores_json AS factores, ev.detalle AS detalle_evaluacion, ev.fecha_evaluacion,
       -- Condiciones y formalización
       cc.plazo_meses AS plazo_aprobado, cc.version AS version_oferta, cc.tasa_efectiva, cc.tipo_garantia, cc.detalle_garantia, cc.encaje_ahorro_pct,
       cc.aceptada_socio, cc.fecha_aceptacion, cc.contrato_firmado, cc.pagare_firmado, cc.garantias_constituidas,
       cc.pendientes_garantia, cc.monto_esperado, cc.legalizado_por, cc.fecha_legalizacion, s.id_credito_origen,
       cr.id_credito,
       'OP-' || LPAD(TO_CHAR(cr.id_credito), 8, '0') AS numero_operacion
  FROM v_bandeja_solicitudes b
  JOIN tb_solicitud_credito s           ON s.id_solicitud = b.id_solicitud
  JOIN tb_socio so                      ON so.id_socio = s.id_socio
  LEFT JOIN tb_consentimiento_lopdp cl  ON cl.id_consentimiento = s.id_consentimiento
  LEFT JOIN tb_situacion_financiera sf  ON sf.id_solicitud = s.id_solicitud
  LEFT JOIN tb_validacion_kyc k         ON k.id_solicitud = s.id_solicitud
  LEFT JOIN tb_datos_internos di        ON di.id_solicitud = s.id_solicitud
  LEFT JOIN tb_evaluacion ev            ON ev.id_solicitud = s.id_solicitud
  LEFT JOIN tb_condicion_credito cc     ON cc.id_solicitud = s.id_solicitud
  LEFT JOIN tb_credito cr               ON cr.id_solicitud = s.id_solicitud;

-- Línea de tiempo del Value Stream -------------------------------------
CREATE OR REPLACE VIEW v_linea_tiempo AS
SELECT h.id_historial, h.id_solicitud, se.id_etapa, e.nombre AS etapa, h.id_subetapa, se.nombre AS subetapa,
       h.evento, h.detalle, h.visible_socio, h.actor, h.fecha
  FROM tb_historial_solicitud h
  JOIN tb_subetapa se ON se.id_subetapa = h.id_subetapa
  JOIN tb_etapa e     ON e.id_etapa = se.id_etapa;

-- Conteos por etapa (terrazas del panel) -------------------------------
CREATE OR REPLACE VIEW v_kpi_etapas AS
SELECT e.id_etapa,
       e.nombre,
       e.caso_uso,
       CASE WHEN e.id_etapa = 6
            THEN (SELECT COUNT(*) FROM tb_credito c WHERE c.estado <> 'CANCELADO')
            ELSE COUNT(s.id_solicitud) END AS en_curso,
       CASE WHEN e.id_etapa = 6
            THEN (SELECT NVL(SUM(c.saldo_capital), 0) FROM tb_credito c WHERE c.estado <> 'CANCELADO')
            ELSE NVL(SUM(s.monto_solicitado), 0) END AS monto,
       CASE WHEN e.id_etapa = 6
            THEN (SELECT COUNT(*) FROM tb_credito c WHERE c.dias_mora > 0 AND c.estado <> 'CANCELADO')
            ELSE SUM(CASE WHEN s.estado = 'EN_COMITE' THEN 1 ELSE 0 END) END AS atencion,
       ROUND(AVG((CAST((SELECT pkg_credito.ahora FROM dual) AS DATE) - CAST(s.fecha_etapa AS DATE)) * 24), 1) AS horas_promedio
  FROM tb_etapa e
  LEFT JOIN tb_solicitud_credito s
         ON s.id_etapa = e.id_etapa
        AND s.estado IN ('EN_PROCESO','EN_COMITE','APROBADA','ACREDITANDO')
 GROUP BY e.id_etapa, e.nombre, e.caso_uso;

-- Indicadores globales (una fila) -------------------------------------
CREATE OR REPLACE VIEW v_indicadores AS
SELECT
  (SELECT COUNT(*) FROM tb_solicitud_credito WHERE estado IN ('EN_PROCESO','EN_COMITE','APROBADA','ACREDITANDO')) AS solicitudes_activas,
  (SELECT COUNT(*) FROM tb_solicitud_credito WHERE fecha_solicitud >= ADD_MONTHS((SELECT pkg_credito.ahora FROM dual), -1)) AS solicitudes_30d,
  (SELECT COUNT(*) FROM tb_solicitud_credito WHERE estado = 'EN_COMITE') AS en_comite,
  (SELECT ROUND(100 * SUM(CASE WHEN dictamen = 'APROBADO' THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 1)
     FROM tb_solicitud_credito WHERE dictamen IS NOT NULL AND fecha_solicitud >= ADD_MONTHS((SELECT pkg_credito.ahora FROM dual), -6)) AS tasa_aprobacion_pct,
  (SELECT ROUND(AVG(CAST(s.fecha_cierre AS DATE) - CAST(s.fecha_solicitud AS DATE)), 2)
     FROM tb_solicitud_credito s WHERE s.estado = 'DESEMBOLSADA' AND s.fecha_cierre >= ADD_MONTHS((SELECT pkg_credito.ahora FROM dual), -6)) AS dias_colocacion_promedio,
  (SELECT ROUND(100 * SUM(CASE WHEN d.instancia = 'MATRIZ_AUTOMATICA' AND d.veredicto_maestro <> 'SUJETO_VERIFICACION' THEN 1 ELSE 0 END)
                / NULLIF(COUNT(DISTINCT d.id_solicitud), 0), 1)
     FROM tb_decision d) AS dictamen_automatico_pct,
  (SELECT NVL(SUM(saldo_capital), 0) FROM tb_credito WHERE estado <> 'CANCELADO') AS cartera_total,
  (SELECT COUNT(*) FROM tb_credito WHERE estado <> 'CANCELADO') AS creditos_activos,
  (SELECT ROUND(100 * NVL(SUM(CASE WHEN dias_mora > 30 THEN saldo_capital END), 0) / NULLIF(SUM(saldo_capital), 0), 2)
     FROM tb_credito WHERE estado <> 'CANCELADO') AS cartera_riesgo_pct,
  (SELECT NVL(SUM(perdida_esperada), 0) FROM tb_provision WHERE periodo = (SELECT MAX(periodo) FROM tb_provision)) AS provision_mes,
  (SELECT COUNT(*) FROM tb_alerta_cartera WHERE atendida = 'N') AS alertas_abiertas
FROM dual;

-- Cartera activa (CU-06) ------------------------------------------------
CREATE OR REPLACE VIEW v_cartera AS
SELECT c.id_credito,
       'OP-' || LPAD(TO_CHAR(c.id_credito), 8, '0') AS numero_operacion,
       c.id_solicitud,
       c.id_socio,
       so.identificacion       AS cedula,
       so.nombres || ' ' || so.apellido_paterno || NVL2(so.apellido_materno, ' ' || so.apellido_materno, '') AS socio,
       so.celular,
       so.agencia,
       p.nombre AS producto,
       p.segmento,
       c.monto, c.plazo_meses, c.tasa_nominal, c.cuota_mensual, c.cuenta_acreditacion,
       c.fecha_desembolso, c.fecha_vencimiento, c.saldo_capital, c.dias_mora, c.categoria_riesgo,
       c.score_comportamiento, c.estado,
       cc.tipo_garantia,
       (SELECT COUNT(*) FROM tb_cuota q WHERE q.id_credito = c.id_credito AND q.estado = 'PAGADA') AS cuotas_pagadas,
       (SELECT COUNT(*) FROM tb_cuota q WHERE q.id_credito = c.id_credito AND q.estado = 'VENCIDA') AS cuotas_vencidas,
       (SELECT NVL(SUM((q.capital - q.capital_pagado) + (q.interes - q.interes_pagado)
                       + pkg_credito.mora_pendiente(q.capital - q.capital_pagado, c.tasa_nominal, q.fecha_vencimiento,
                                                    q.mora_generada, q.mora_pagada, q.mora_hasta)), 0)
          FROM tb_cuota q WHERE q.id_credito = c.id_credito AND q.estado = 'VENCIDA') AS monto_vencido,
       (SELECT MIN(q.fecha_vencimiento) FROM tb_cuota q WHERE q.id_credito = c.id_credito AND q.estado <> 'PAGADA') AS proximo_vencimiento,
       (SELECT MIN(q.numero) FROM tb_cuota q WHERE q.id_credito = c.id_credito AND q.estado <> 'PAGADA') AS proxima_cuota,
       (SELECT MAX(g.fecha) FROM tb_gestion_cobranza g WHERE g.id_credito = c.id_credito AND g.estado = 'EJECUTADA') AS ultima_gestion,
       (SELECT COUNT(*) FROM tb_alerta_cartera a WHERE a.id_credito = c.id_credito AND a.atendida = 'N') AS alertas_abiertas,
       CASE WHEN c.estado = 'CANCELADO' THEN NULL
            WHEN c.estado = 'JUDICIAL' OR c.dias_mora > 90 THEN 'JUDICIAL'
            WHEN c.dias_mora > 0 THEN 'TEMPRANA'
            ELSE 'PREVENTIVA' END AS fase_cobranza
  FROM tb_credito c
  JOIN tb_socio so ON so.id_socio = c.id_socio
  JOIN tb_producto_credito p ON p.id_producto = c.id_producto
  LEFT JOIN tb_condicion_credito cc ON cc.id_solicitud = c.id_solicitud;

-- Tabla de amortización ------------------------------------------------
CREATE OR REPLACE VIEW v_tabla_amortizacion AS
SELECT t.id_cuota, t.id_credito, t.numero, t.fecha_vencimiento, t.capital, t.interes, t.valor_cuota, t.saldo_capital,
       t.capital_pagado, t.interes_pagado, t.mora_pagada, t.estado, t.fecha_pago, t.mora_pendiente,
       (t.capital - t.capital_pagado) + (t.interes - t.interes_pagado) + t.mora_pendiente AS pendiente,
       CASE WHEN t.estado = 'VENCIDA' THEN (SELECT pkg_credito.hoy FROM dual) - t.fecha_vencimiento ELSE 0 END AS dias_atraso
  FROM (SELECT q.*, CASE WHEN q.estado = 'PAGADA' THEN 0
                         ELSE pkg_credito.mora_pendiente(q.capital - q.capital_pagado, c.tasa_nominal, q.fecha_vencimiento,
                                                         q.mora_generada, q.mora_pagada, q.mora_hasta) END AS mora_pendiente
          FROM tb_cuota q JOIN tb_credito c ON c.id_credito = q.id_credito) t;

-- Provisiones del período por categoría --------------------------------
CREATE OR REPLACE VIEW v_provisiones_resumen AS
SELECT pr.periodo,
       pr.categoria,
       COUNT(*)                     AS creditos,
       SUM(pr.ead)                  AS ead,
       ROUND(AVG(pr.pd), 4)         AS pd_promedio,
       ROUND(AVG(pr.lgd), 4)        AS lgd_promedio,
       SUM(pr.perdida_esperada)     AS perdida_esperada
  FROM tb_provision pr
 GROUP BY pr.periodo, pr.categoria;

-- Tarifario vigente ----------------------------------------------------
CREATE OR REPLACE VIEW v_tarifario AS
SELECT id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo,
       plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro,
       porcentaje_aportacion, tasa_con_aportacion, tasa_referencial, requiere_ahorro, descripcion,
       -- Parámetros institucionales (NULL = pendiente de definición) y reglas del Nanocrédito v2 (Producto 25)
       tasa_desgravamen, antiguedad_minima_meses, parametros_json
  FROM tb_producto_credito
 WHERE activo = 'S';

-- =====================================================================
--  Listas SQL controladas (SAD §2 y §9): acceso desacoplado de la Web Trx y la
--  App del socio a Oracle, sin consultas directas al Core Bancario.
-- =====================================================================

-- LST_SOCIOS: ficha mínima del socio y estado de su autorización LOPDP (CU-01, CU-5.1)
-- AL-30: mantener la versión alineada con SocioRepositorio.VERSION_CONSENTIMIENTO.
CREATE OR REPLACE VIEW lst_socios AS
SELECT so.id_socio, so.numero_socio, so.identificacion AS cedula,
       so.nombres || ' ' || so.apellido_paterno || NVL2(so.apellido_materno, ' ' || so.apellido_materno, '') AS socio,
       so.agencia, so.celular, so.correo, so.estado, so.fecha_ingreso,
       CASE WHEN EXISTS (SELECT 1 FROM tb_consentimiento_lopdp cl
                          WHERE cl.id_socio = so.id_socio
                            AND cl.version_texto = '2026.2'
                            AND cl.revocado = 'N' AND cl.reemplazado = 'N'
                            AND cl.vigente_hasta >= (SELECT pkg_credito.hoy FROM dual))
            THEN 'S' ELSE 'N' END AS consentimiento_vigente,
       (SELECT COUNT(*) FROM tb_credito c WHERE c.id_socio = so.id_socio AND c.estado <> 'CANCELADO') AS creditos_activos
  FROM tb_socio so;

-- LST_CARTERA_ACTIVA: créditos vigentes para la descarga diaria y el filtrado por asesor,
-- riesgo y días de mora (CU-6.1)
CREATE OR REPLACE VIEW lst_cartera_activa AS
SELECT v.*, u.nombre_completo AS asesor
  FROM v_cartera v
  JOIN tb_solicitud_credito s ON s.id_solicitud = v.id_solicitud
  LEFT JOIN tb_usuario u ON u.id_usuario = s.id_asesor
 WHERE v.estado <> 'CANCELADO';

-- LST_MORA_4M: créditos con más de 90 días de mora (alrededor de 4 meses sin pagar), con el
-- domicilio del deudor para la notificación presencial (CU-6.2)
CREATE OR REPLACE VIEW lst_mora_4m AS
SELECT c.id_credito, c.numero_operacion, c.cedula, c.socio, c.celular, c.agencia, c.producto,
       c.saldo_capital, c.monto_vencido, c.cuotas_vencidas, c.dias_mora, CEIL(c.dias_mora / 30) AS meses_mora,
       c.categoria_riesgo, c.fase_cobranza, c.ultima_gestion, c.asesor,
       so.calle_principal, so.calle_transversal, so.numero_casa, so.referencia_ubicacion,
       so.barrio, so.parroquia, so.canton, so.provincia
  FROM lst_cartera_activa c
  JOIN tb_socio so ON so.id_socio = c.id_socio
 WHERE c.dias_mora > 90;

-- ---------------------------------------------------------------------
--  Vistas analíticas 10-12 (SAD §10.1: 12 vistas V_*). Las lee también BI / Reporting.
-- ---------------------------------------------------------------------

-- CU-03 · Score híbrido: PD interna, PD del buró, PD maestra 60/40, score, categoría y RAROC
CREATE OR REPLACE VIEW v_evaluacion_scoring AS
SELECT ev.id_evaluacion, ev.id_solicitud, s.id_producto, p.nombre AS producto, s.monto_solicitado, s.plazo_meses,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.pd_interna END AS pd_interna,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.pd_buro END AS pd_buro,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.pd_maestra END AS pd_maestra,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.score_num END AS score_num,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.categoria END AS categoria,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.punto_corte END AS punto_corte,
       ev.tasa_raroc, ev.modelo, ev.supera_filtros, ev.ratio_cuota_ingreso, ev.nivel_endeudamiento,
       ev.calidad_datos_pct, ev.valores_imputados, ev.factores_json, ev.fecha_evaluacion
  FROM tb_evaluacion ev
  JOIN tb_solicitud_credito s ON s.id_solicitud = ev.id_solicitud
  JOIN tb_producto_credito p  ON p.id_producto = s.id_producto;

-- CU-04 · Decisiones (matriz automática, analista y comité) con acta y responsable
CREATE OR REPLACE VIEW v_decision_credito AS
SELECT d.id_decision, d.id_evaluacion, d.id_solicitud, d.instancia, d.veredicto_maestro, d.monto_aprobado, d.plazo,
       d.cruce_score_monto, d.cumple_politica, d.motivo, d.acta_comite, d.votos_favor, d.votos_contra,
       d.usuario_dec, u.nombre_completo AS responsable, u.rol AS rol_responsable, d.fecha,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.score_num END AS score_num,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.categoria END AS categoria,
       CASE WHEN ev.modelo <> 'nano-digital-v2-sin-pd' THEN ev.pd_maestra END AS pd_maestra
  FROM tb_decision d
  JOIN tb_evaluacion ev  ON ev.id_evaluacion = d.id_evaluacion
  LEFT JOIN tb_usuario u ON u.id_usuario = d.id_usuario;

-- CU-06 · Alertas tempranas abiertas con la operación y la gestión vigente (reporte diario)
CREATE OR REPLACE VIEW v_alertas_cartera AS
SELECT a.id_alerta, a.id_credito, 'OP-' || LPAD(TO_CHAR(c.id_credito), 8, '0') AS numero_operacion,
       so.identificacion, so.nombres_completos AS socio, so.agencia,
       a.tipo, a.severidad, a.descripcion, a.atendida, a.fecha,
       c.dias_mora, c.saldo_capital, c.categoria_riesgo, c.estado AS estado_credito
  FROM tb_alerta_cartera a
  JOIN tb_credito c ON c.id_credito = a.id_credito
  JOIN tb_socio so  ON so.id_socio = c.id_socio;
