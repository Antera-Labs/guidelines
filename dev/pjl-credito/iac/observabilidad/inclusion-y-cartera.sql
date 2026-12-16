-- Métricas del reto que los ASR no cubren: rechazos innecesarios y calidad de la cartera (SAD v2.2.0 propuesta, Tabla 11.3).
-- Solo lectura. No fijan metas: la línea base y los umbrales los aprueba Riesgos. Con datos sintéticos no miden nada real.
-- Impago = alguna cuota con más de 90 días de atraso (la misma definición de docs/compliance/24-entrenamiento-validacion-ml.md).

-- INC-01 · Aprobación final por tipo de socio e historial en el buró. El comité prevalece sobre la matriz; lo no resuelto no cuenta.
-- historial_buro sale de la fuente que guardó la evaluación; si no la guardó (evaluaciones anteriores al ADR 0008), de la consulta
-- de esa misma solicitud, nunca del valor 600. uk_cext garantiza una sola consulta al buró por solicitud, así que nada se duplica.
--   BURO                      el buró entregó un score
--   SIN_HISTORIAL             el buró respondió sin score (NULL; 0 se trata igual, ADR 0008)
--   SIN_CONSULTA              no hay consulta guardada: no se sabe si tenía historial
--   INFORMACION_INSUFICIENTE  la única consulta es posterior a la evaluación: no prueba con qué dato se decidió
-- Una consulta fallida no se guarda ni deja evaluar, por lo que no puede aparecer aquí: esas están en INC-01b.
WITH final_ AS (
  SELECT d.id_solicitud, d.veredicto_maestro,
         ROW_NUMBER() OVER (PARTITION BY d.id_solicitud ORDER BY CASE d.instancia WHEN 'COMITE' THEN 0 WHEN 'ANALISTA' THEN 1 ELSE 2 END, d.fecha DESC, d.id_decision DESC) AS n
    FROM tb_decision d
), clasificada AS (
  SELECT f.veredicto_maestro,
         CASE WHEN EXISTS (SELECT 1 FROM tb_actividad_economica a
                            WHERE a.id_solicitud = f.id_solicitud AND a.condicion IN ('NEGOCIO_PROPIO', 'COMERCIANTE', 'HONORARIOS'))
              THEN 'NEGOCIO_PROPIO' ELSE 'OTROS' END                                        AS tipo_socio,
         CASE WHEN JSON_VALUE(e.detalle, '$.riesgo.fuentePdBuro' RETURNING VARCHAR2(20)) IN ('BURO', 'SIN_HISTORIAL')
              THEN JSON_VALUE(e.detalle, '$.riesgo.fuentePdBuro' RETURNING VARCHAR2(20))
              WHEN x.id_consulta IS NULL                 THEN 'SIN_CONSULTA'
              WHEN x.fecha_consulta > e.fecha_evaluacion THEN 'INFORMACION_INSUFICIENTE'
              WHEN NVL(x.score_buro, 0) = 0              THEN 'SIN_HISTORIAL'
              ELSE 'BURO' END                                                               AS historial_buro
    FROM final_ f
    JOIN tb_evaluacion e            ON e.id_solicitud = f.id_solicitud
    LEFT JOIN tb_consulta_externa x ON x.id_solicitud = f.id_solicitud AND x.fuente = 'BURO_CREDITO'
   WHERE f.n = 1 AND f.veredicto_maestro <> 'SUJETO_VERIFICACION'
)
SELECT tipo_socio, historial_buro,
       COUNT(*)                                                                  AS resueltas,
       SUM(CASE WHEN veredicto_maestro = 'APROBADO' THEN 1 ELSE 0 END)           AS aprobadas,
       ROUND(AVG(CASE WHEN veredicto_maestro = 'APROBADO' THEN 1 ELSE 0 END), 4) AS tasa_aprobacion
  FROM clasificada
 GROUP BY tipo_socio, historial_buro
 ORDER BY tipo_socio, historial_buro;

-- INC-01b · Llamadas fallidas al buró y a la central de riesgos, por mes. Cuenta llamadas, no socios: la auditoría no guarda la
-- solicitud y el analista puede repetir la consulta. Es un error técnico, distinto de un socio sin historial.
SELECT TO_CHAR(fecha, 'YYYY-MM') AS mes, accion, COUNT(*) AS llamadas_fallidas
  FROM tb_auditoria
 WHERE entidad = 'INTEGRACION' AND accion IN ('INTEGRACION_FALLA', 'INTEGRACION_CIRCUITO_ABIERTO', 'INTEGRACION_RESPUESTA_INVALIDA')
   AND (detalle LIKE '%/buro ·%' OR detalle LIKE '%/central-riesgos ·%')
 GROUP BY TO_CHAR(fecha, 'YYYY-MM'), accion
 ORDER BY mes, accion;

-- INC-02 · Resultado de la matriz automática por mes, según el veredicto que guardó el motor. Cada evaluación cae en una sola columna:
-- evaluadas = aprobadas + verificacion + las cuatro de rechazo + no_clasificable. Si fallan varios filtros manda política, luego
-- capacidad y al final elegibilidad. rechazo_rango y rechazo_antiguedad son parte de rechazo_elegibilidad, no se suman aparte.
--   elegibilidad  fuera de monto o plazo, antigüedad mínima, identidad, socio inactivo o sin consentimiento (Nanocrédito)
--   politica      filtros obligatorios: edad, mora y listas
--   capacidad     cuota, carga o endeudamiento, o un flujo que no alcanza el monto mínimo
--   riesgo        puntaje bajo el corte o PD fuera del apetito. Son los que conviene auditar por muestreo: un rechazo automático
--                 cierra la solicitud, así que el comité no los revierte y esa proporción no se puede medir.
WITH matriz AS (
  SELECT TO_CHAR(d.fecha, 'YYYY-MM') AS mes, d.veredicto_maestro, d.cumple_politica, e.filtro_edad, e.filtro_mora_vigente, e.filtro_listas,
         e.filtro_capacidad_minima, e.filtro_sobreendeudamiento, JSON_VALUE(e.detalle, '$.veredicto' RETURNING VARCHAR2(120)) AS veredicto
    FROM tb_decision d JOIN tb_evaluacion e ON e.id_evaluacion = d.id_evaluacion
   WHERE d.instancia = 'MATRIZ_AUTOMATICA'
), clasificada AS (
  SELECT m.*,
         CASE WHEN veredicto_maestro = 'APROBADO'                                          THEN 'APROBADA'
              WHEN veredicto_maestro = 'SUJETO_VERIFICACION'                               THEN 'VERIFICACION'
              WHEN veredicto = 'FUERA DEL ALCANCE DEL NANOCRÉDITO'                         THEN 'ELEGIBILIDAD'
              WHEN veredicto = 'NEGADO POR POLÍTICA'                                       THEN 'POLITICA'
              WHEN veredicto = 'RECHAZO POR ELEGIBILIDAD' THEN
                CASE WHEN 'N' IN (filtro_edad, filtro_mora_vigente, filtro_listas)         THEN 'POLITICA'
                     WHEN 'N' IN (filtro_capacidad_minima, filtro_sobreendeudamiento)      THEN 'CAPACIDAD'
                     ELSE 'ELEGIBILIDAD' END
              WHEN veredicto IN ('RECHAZO POR CAPACIDAD', 'NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD') THEN 'CAPACIDAD'
              WHEN veredicto IN ('RECHAZO POR PUNTAJE', 'RECHAZADO: RIESGO EXCEDE APETITO SIN COMPENSACIÓN DE PRICING') THEN 'RIESGO'
              ELSE 'NO_CLASIFICABLE' END AS categoria
    FROM matriz m
)
SELECT mes,
       COUNT(*)                                                         AS evaluadas,
       SUM(CASE categoria WHEN 'APROBADA'        THEN 1 ELSE 0 END)     AS aprobadas,
       SUM(CASE categoria WHEN 'VERIFICACION'    THEN 1 ELSE 0 END)     AS verificacion,
       SUM(CASE categoria WHEN 'ELEGIBILIDAD'    THEN 1 ELSE 0 END)     AS rechazo_elegibilidad,
       SUM(CASE categoria WHEN 'POLITICA'        THEN 1 ELSE 0 END)     AS rechazo_politica,
       SUM(CASE categoria WHEN 'CAPACIDAD'       THEN 1 ELSE 0 END)     AS rechazo_capacidad,
       SUM(CASE categoria WHEN 'RIESGO'          THEN 1 ELSE 0 END)     AS rechazo_riesgo,
       SUM(CASE categoria WHEN 'NO_CLASIFICABLE' THEN 1 ELSE 0 END)     AS no_clasificable,
       SUM(CASE WHEN veredicto = 'FUERA DEL ALCANCE DEL NANOCRÉDITO' THEN 1 ELSE 0 END) AS rechazo_rango,
       SUM(CASE WHEN veredicto = 'RECHAZO POR ELEGIBILIDAD' AND cumple_politica = 'S' THEN 1 ELSE 0 END) AS rechazo_antiguedad
  FROM clasificada
 GROUP BY mes
 ORDER BY mes;

-- CAL-01 · Mora por cosecha (trimestre de desembolso): proporción de créditos que alguna vez pasaron de 30 y de 90 días.
WITH atraso AS (
  SELECT c.id_credito, c.id_solicitud, c.fecha_desembolso,
         NVL(MAX(CASE WHEN q.fecha_vencimiento < TRUNC(SYSDATE) THEN TRUNC(NVL(q.fecha_pago, SYSDATE)) - q.fecha_vencimiento END), 0) AS dias
    FROM tb_credito c JOIN tb_cuota q ON q.id_credito = c.id_credito
   GROUP BY c.id_credito, c.id_solicitud, c.fecha_desembolso
)
SELECT TO_CHAR(fecha_desembolso, 'YYYY') || '-T' || TO_CHAR(fecha_desembolso, 'Q')  AS cosecha,
       COUNT(*)                                                                    AS creditos,
       ROUND(AVG(CASE WHEN dias > 30 THEN 1 ELSE 0 END), 4)                        AS mora_30,
       ROUND(AVG(CASE WHEN dias > 90 THEN 1 ELSE 0 END), 4)                        AS mora_90
  FROM atraso
 GROUP BY TO_CHAR(fecha_desembolso, 'YYYY') || '-T' || TO_CHAR(fecha_desembolso, 'Q')
 ORDER BY cosecha;

-- CAL-02 · Calibración en operación: PD maestra estimada frente al impago observado, por modelo y categoría.
-- Las cosechas recientes aún no maduran: compare solo créditos con el mismo tiempo de observación.
WITH atraso AS (
  SELECT c.id_solicitud,
         NVL(MAX(CASE WHEN q.fecha_vencimiento < TRUNC(SYSDATE) THEN TRUNC(NVL(q.fecha_pago, SYSDATE)) - q.fecha_vencimiento END), 0) AS dias
    FROM tb_credito c JOIN tb_cuota q ON q.id_credito = c.id_credito
   GROUP BY c.id_solicitud
)
SELECT e.modelo, e.categoria, COUNT(*)                        AS creditos,
       ROUND(AVG(e.pd_maestra), 4)                            AS pd_estimada,
       ROUND(AVG(CASE WHEN a.dias > 90 THEN 1 ELSE 0 END), 4) AS impago_observado
  FROM atraso a JOIN tb_evaluacion e ON e.id_solicitud = a.id_solicitud
 WHERE e.modelo <> 'nano-digital-v2-sin-pd'   -- sin PD determinada no hay estimación que contrastar (ADR 0008)
 GROUP BY e.modelo, e.categoria
 ORDER BY e.modelo, e.categoria;
