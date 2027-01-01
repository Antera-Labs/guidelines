-- =====================================================================
--  02_catalogos.sql — Value Stream (etapas/subetapas) y tarifario
-- =====================================================================

-- Etapas (Value Stream, ArchiMate 3.2) -------------------------------
INSERT INTO tb_etapa VALUES (1, 'Solicitud y captación',              'Recepción de la solicitud, KYC y recolección documental.', 'CU-01');
INSERT INTO tb_etapa VALUES (2, 'Recolección y consolidación de datos', 'Datos internos del core, buró y central de riesgos, integración y limpieza.', 'CU-02');
INSERT INTO tb_etapa VALUES (3, 'Evaluación y cálculo del score',     'Filtros de política, capacidad de pago, modelo y segmentación de riesgo.', 'CU-03');
INSERT INTO tb_etapa VALUES (4, 'Decisión crediticia',                'Matriz de decisión, comité y definición de condiciones.', 'CU-04');
INSERT INTO tb_etapa VALUES (5, 'Formalización y desembolso',         'Validación del expediente, instrumentación y firma, desembolso y legalización.', 'CU-05');
INSERT INTO tb_etapa VALUES (6, 'Seguimiento y cobranza',             'Monitoreo de cartera, cobranza y provisiones.', 'CU-06');

-- Subetapas y capacidades ---------------------------------------------
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('1.1', 1, 'Recepción de solicitud',            'Registro de datos del cliente; definición de monto y plazo; registro del destino del crédito', 'N', 1);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('1.2', 1, 'Validación de identidad (KYC)',     'Verificación de cédula, datos civiles y código dactilar (filtro knock-out) contra Registro Civil; consulta en listas restrictivas (PLA/FT)', 'N', 2);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('1.3', 1, 'Recolección documental',            'Ingresos y roles de pago; declaraciones tributarias; respaldos y garantías', 'N', 3);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('2.1', 2, 'Validación de datos internos',      'Historial con la entidad; saldos y ahorros; comportamiento de pago interno', 'S', 4);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('2.2', 2, 'Validación de datos externos',      'Consulta a buró de crédito; consulta a central de riesgos (SB/SEPS)', 'S', 5);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('2.3', 2, 'Integración y limpieza',            'Depuración de inconsistencias; imputación de faltantes; normalización de variables', 'S', 6);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('3.1', 3, 'Filtros de política (knock-out)',   'Edad y capacidad mínima; mora vigente; umbral de sobreendeudamiento', 'S', 7);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('3.2', 3, 'Análisis de capacidad de pago',     'Ratio cuota/ingreso; nivel de endeudamiento; flujo de caja disponible', 'S', 8);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('3.3', 3, 'Aplicación del modelo',             'PD con XGBoost o GLM v15; PD maestra con el buró; puntaje crediticio', 'S', 9);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('3.4', 3, 'Segmentación de riesgo',            'Puntos de corte; categoría de riesgo A, B, C, D, E', 'S', 10);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('4.1', 4, 'Matriz de decisión',                'Score vs. monto; contraste con política de riesgo; dictamen automático', 'S', 11);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('4.2', 4, 'Revisión manual / comité',          'Casos en zona gris; fallo para montos altos', 'N', 12);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('4.3', 4, 'Definición de condiciones',         'Tasa según riesgo; plazo y cupo aprobado; garantías requeridas', 'N', 13);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('5.1', 5, 'Validar expediente',                'Verificación de aprobación (fábrica / comité); revisión de la ficha del socio; control de situación económica y declaraciones (PEPS)', 'N', 14);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('5.2', 5, 'Instrumentar y firmar operación',   'Registro de la operación; contrato, pagaré, garantías y tabla de amortización; firma del socio', 'N', 15);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('5.3', 5, 'Desembolsar y legalizar crédito',   'Acreditación en cuenta; verificación del crédito desembolsado; legalización y carga de pagarés', 'N', 16);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('6.1', 6, 'Monitoreo de cartera',              'Score de comportamiento; alertas tempranas de deterioro', 'S', 17);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('6.2', 6, 'Gestión de cobranza',               'Cobranza preventiva, temprana y judicial', 'N', 18);
INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('6.3', 6, 'Provisiones',                       'Parámetros PD, LGD y EAD; pérdida esperada', 'S', 19);

-- Tarifario (transcrito de la hoja "Tasas de interés de productos de crédito").
-- DATOS DE PRUEBA: validar cifras y plazos con el área de negocios antes de producción.
-- Columnas: id, código, segmento, subsegmento, nombre, rango de ventas, mín, máx, plazo máx,
--           TN sin ahorro, TN + ahorro, % ahorro, TN ahorro, % C. aportación, TN con aportación,
--           requiere ahorro, descripción
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (1,  '640', 'MICROCREDITO', 'Microcrédito minorista', 'Micro Minorista', 'Ventas anuales iguales o inferiores a $20.000,00', 100, 80000, 60, 24.09, NULL, NULL, NULL, 7.00, 21.50, 'N', 'Capital de trabajo y activos para pequeños negocios.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (2,  '650', 'MICROCREDITO', 'Microcrédito minorista', 'Tu Plata al Toque', 'Ventas anuales iguales o inferiores a $20.000,00', 100, 550, 6, 24.70, 24.70, 10.00, 0.00, NULL, NULL, 'N', 'Crédito inmediato de montos pequeños.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (3,  '646', 'MICROCREDITO', 'Microcrédito minorista', 'Micro Minorista Emergente', 'Ventas anuales iguales o inferiores a $20.000,00', 100, 1000, 12, 24.70, NULL, NULL, NULL, 7.00, 23.50, 'N', 'Para emprendimientos que recién inician.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (4,  '645', 'MICROCREDITO', 'Microcrédito minorista', 'Micro Minorista Crediahorro', 'Ventas anuales iguales o inferiores a $20.000,00', 100, 80000, 60, NULL, 24.09, 0.00, 8.19, 7.00, 20.50, 'S', 'Crédito respaldado con ahorro programado.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (5,  '641', 'MICROCREDITO', 'Microcrédito minorista', 'Microcrédito LC1 Minorista', 'Ventas anuales iguales o inferiores a $20.000,00', 100, 60000, 48, 17.00, NULL, NULL, NULL, 7.00, 14.50, 'N', 'Línea de crédito con fondeo especial.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (6,  '640', 'MICROCREDITO', 'Microcrédito minorista', 'Micro-Capital de Trabajo', 'Ventas anuales iguales o inferiores a $20.000,00', 100, 10000, 24, 16.00, NULL, NULL, NULL, NULL, NULL, 'N', 'Reposición de inventario y capital de trabajo.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (7,  '640', 'MICROCREDITO', 'Acumulación simple', 'Micro AC. Simple', 'Ventas anuales de $20.000,01 hasta $120.000,00', 100, 80000, 60, 21.80, NULL, NULL, NULL, 7.00, 20.50, 'N', 'Para negocios en crecimiento.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (8,  '646', 'MICROCREDITO', 'Acumulación simple', 'Micro AC. Simple Emergente', 'Ventas anuales de $20.000,01 hasta $120.000,00', 100, 3000, 12, 21.90, NULL, NULL, NULL, 7.00, 19.50, 'N', 'Liquidez rápida para imprevistos del negocio.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (9,  '645', 'MICROCREDITO', 'Acumulación simple', 'Micro AC. Simple Crediahorro', 'Ventas anuales de $20.000,01 hasta $120.000,00', 100, 80000, 60, NULL, 21.80, 0.00, 8.19, 7.00, 15.40, 'S', 'Crédito respaldado con ahorro programado.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (10, '640', 'MICROCREDITO', 'Acumulación simple', 'Micro AC. Simple Agrícola', 'Ventas anuales de $20.000,01 hasta $120.000,00', 100, 80000, 60, 21.80, NULL, NULL, NULL, 7.00, 14.50, 'N', 'Siembra, cosecha y producción agropecuaria.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (11, '642', 'MICROCREDITO', 'Acumulación simple', 'Microcrédito LC2 Simple', 'Ventas anuales de $20.000,01 hasta $120.000,00', 100, 60000, 48, 16.50, NULL, NULL, NULL, 7.00, 14.50, 'N', 'Línea de crédito con fondeo especial.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (12, '640', 'MICROCREDITO', 'Acumulación simple', 'Micro-Capital de Trabajo', 'Ventas anuales de $20.000,01 hasta $120.000,00', 100, 10000, 24, 16.50, NULL, NULL, NULL, NULL, NULL, 'N', 'Reposición de inventario y capital de trabajo.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (13, '640', 'MICROCREDITO', 'Acumulación ampliada', 'Micro AC. Ampliada', 'Ventas anuales de $120.000,01 hasta $300.000,00', 100, 80000, 60, 19.80, NULL, NULL, NULL, 7.30, 18.30, 'N', 'Para negocios consolidados.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (14, '645', 'MICROCREDITO', 'Acumulación ampliada', 'Micro AC. Ampliada Crediahorro', 'Ventas anuales de $120.000,01 hasta $300.000,00', 100, 80000, 60, NULL, 19.80, 0.00, 8.19, 7.30, 15.40, 'S', 'Crédito respaldado con ahorro programado.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (15, '640', 'MICROCREDITO', 'Acumulación ampliada', 'Micro AC. Ampliada Agrícola', 'Ventas anuales de $120.000,01 hasta $300.000,00', 100, 40000, 60, 19.80, NULL, NULL, NULL, 7.00, 15.40, 'N', 'Siembra, cosecha y producción agropecuaria.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (16, '643', 'MICROCREDITO', 'Acumulación ampliada', 'Microcrédito LC3 Ampliada', 'Ventas anuales de $120.000,01 hasta $300.000,00', 100, 60000, 48, 16.00, NULL, NULL, NULL, 7.00, 14.00, 'N', 'Línea de crédito con fondeo especial.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (17, '644', 'MICROCREDITO', 'Acumulación ampliada', 'Microcrédito LC4 Ampliada', 'Ventas anuales de $120.000,01 hasta $300.000,00', 100, 80000, 60, 15.90, NULL, NULL, NULL, 7.00, 13.50, 'N', 'Línea de crédito con fondeo especial.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (18, '640', 'MICROCREDITO', 'Acumulación ampliada', 'Micro-Capital de Trabajo', 'Ventas anuales de $120.000,01 hasta $300.000,00', 100, 10000, 24, 14.90, NULL, NULL, NULL, NULL, NULL, 'N', 'Reposición de inventario y capital de trabajo.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (19, '620', 'CONSUMO', 'Consumo', 'Consumo', NULL, 100, 150000, 72, 14.90, NULL, NULL, NULL, 7.00, 13.00, 'N', 'Para gastos personales y del hogar.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (20, '624', 'CONSUMO', 'Consumo', 'Credi Ágil', NULL, 100, 500, 6, 14.90, NULL, NULL, NULL, 7.00, 12.85, 'N', 'Montos pequeños con respuesta inmediata.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (21, '623', 'CONSUMO', 'Consumo', 'Crediahorro', NULL, 1000, 5000, 36, NULL, 14.59, 0.00, 8.19, 7.00, 13.00, 'S', 'Crédito respaldado con ahorro programado.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (22, '623', 'CONSUMO', 'Consumo', 'Credit on Demand', 'Hasta el 90 % del depósito a plazo fijo', 100, 5000, 12, 11.20, NULL, NULL, NULL, NULL, NULL, 'N', 'Crédito garantizado con tu depósito a plazo fijo.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (23, '623', 'CONSUMO', 'Consumo', 'Crediinversión', NULL, 100, 150000, 72, 13.50, 14.30, NULL, NULL, 7.30, 13.00, 'N', 'Para invertir en tu hogar o tu formación.');
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (24, '621', 'CONSUMO', 'Consumo', 'Crediconvenio', 'Empleados de instituciones con convenio', 100, 150000, 72, 13.50, NULL, NULL, NULL, 7.30, 13.00, 'N', 'Descuento por rol para empresas con convenio.');
-- Nanocrédito digital v2 (módulo de la cooperativa): socios nuevos, $50 a $520, 1 a 6 meses, cupos Oro / Plata / Bronce.
-- La tasa la fija el motor: 15,60 % TNA para dependientes formales y 25,12 % para los demás perfiles.
INSERT INTO tb_producto_credito (id_producto, codigo, segmento, subsegmento, nombre, rango_ventas, monto_minimo, monto_maximo, plazo_maximo_meses, tasa_sin_ahorro, tasa_con_ahorro, porcentaje_ahorro, tasa_ahorro, porcentaje_aportacion, tasa_con_aportacion, requiere_ahorro, descripcion)
  VALUES (25, '625', 'MICROCREDITO', 'Nanocrédito digital', 'Nanocrédito Digital', NULL, 50, 520, 6, 25.12, NULL, NULL, NULL, NULL, NULL, 'N', 'Crédito 100 % digital desde la app, con cupo escalonado según tu puntaje.');
-- Producto 25 · Nanocrédito Digital v2 (SAD §4.4): reglas por nivel parametrizadas en Oracle; los clientes no las fijan.
-- antiguedad_minima_meses y tasa_desgravamen quedan NULL: pendientes de definición institucional (no se inventan).
UPDATE tb_producto_credito SET parametros_json = '{"fuente":"Módulo de Scoring Nanocrédito Digital v2 (COAC Padre Julián Lorente)","combinacion_pd":"SAD v2.1.0 §4.3-§4.4: PD maestra = 0,60·PD interna (PD del nivel) + 0,40·PD del buró","puntaje_corte":58,"niveles":[{"nivel":"ORO","puntaje_min":85,"monto_max":520,"plazo_max":6,"pd_nivel":0.032,"factor_flujo":0.18},{"nivel":"PLATA","puntaje_min":72,"monto_max":300,"plazo_max":4,"pd_nivel":0.065,"factor_flujo":0.2},{"nivel":"BRONCE","puntaje_min":58,"monto_max":150,"plazo_max":3,"pd_nivel":0.11,"factor_flujo":0.2}],"pd_sin_nivel":0.22,"tasa_dependiente_formal":15.6,"tasa_otros_perfiles":25.12,"pricing":{"costo_fondeo":0.065,"gasto_operativo_digital":0.042,"margen_raroc":0.025},"lgd":{"dependiente_formal":0.65,"otros_perfiles":0.75},"filtros":{"edad_min":21,"edad_max":70,"mora_buro_max_dias":30,"cuota_ingreso_max":0.25,"carga_financiera_max":0.6}}' WHERE id_producto = 25;

COMMIT;

-- ---------------------------------------------------------------------
--  Parámetros institucionales versionados (PAR_DEFINICION). Solo la definición y sus límites técnicos:
--  los VALORES los registra y aprueba la cooperativa (PAR_VALOR, doble control). Ninguno se inventa aquí.
-- ---------------------------------------------------------------------
INSERT INTO par_definicion VALUES ('ANTIGUEDAD_MINIMA_MESES', 'Antigüedad mínima como socio para el Nanocrédito Digital (SAD §4.4)',
  'meses', 0, 600, 'PRODUCTO', 'S', 'El caso va a verificación manual (SUJETO_VERIFICACION); en producción no hay aprobación automática.', 'Riesgos / Gerencia');
INSERT INTO par_definicion VALUES ('TASA_DESGRAVAMEN', 'Tasa del seguro de desgravamen sobre el monto aprobado (CU-5.3)',
  'fracción del monto', 0, 1, 'PRODUCTO', 'S', 'Producción: el desembolso se bloquea (422). UAT: se desembolsa sin débito y queda registrado.', 'Operaciones / aseguradora');
INSERT INTO par_definicion VALUES ('RAROC_CAPITAL_ECONOMICO', 'Capital económico por unidad de exposición para el RAROC completo',
  'fracción de la exposición', 0, 1, 'GLOBAL', 'S', 'Se usa el margen RAROC del módulo v15 como proxy; en producción no hay aprobación automática.', 'Riesgos');
INSERT INTO par_definicion VALUES ('RAROC_COSTO_CAPITAL', 'Costo del capital (hurdle rate) anual para el RAROC completo',
  'fracción anual', 0, 1, 'GLOBAL', 'S', 'Se usa el margen RAROC del módulo v15 como proxy; en producción no hay aprobación automática.', 'Riesgos');
INSERT INTO par_definicion VALUES ('VIGENCIA_CONSULTAS_DIAS', 'Días que valen las consultas del buró y la central para definir, aceptar y desembolsar',
  'días', 1, 365, 'GLOBAL', 'N', 'Se usa el valor técnico pjl.decision.vigencia-consultas-dias; al vencer se consulta de nuevo.', 'Riesgos');
INSERT INTO par_definicion VALUES ('INGRESO_MAXIMO_MENSUAL', 'Ingreso mensual máximo que admite el producto en la solicitud',
  'USD', 1, 1000000, 'PRODUCTO', 'N', 'Rige solo el tope técnico pjl.decision.ingreso-maximo-tecnico.', 'Riesgos');
COMMIT;
INSERT INTO par_definicion SELECT 'CONSERVACION_SIN_CREDITO_MESES', 'Meses que se conserva el expediente de una solicitud cerrada sin crédito antes de eliminar sus datos personales',
  'meses desde el cierre', 1, 600, 'GLOBAL', 'N', 'No se elimina ningún dato, ni por plazo ni por pedido del titular.', 'Legal'
  FROM dual WHERE NOT EXISTS (SELECT 1 FROM par_definicion WHERE codigo = 'CONSERVACION_SIN_CREDITO_MESES');
-- La huella es SHA-256 en UTF-8, la misma que calcula quien firma: con otro juego de caracteres no coincidiría
DECLARE
  v_juego VARCHAR2(64);
BEGIN
  SELECT value INTO v_juego FROM nls_database_parameters WHERE parameter = 'NLS_CHARACTERSET';
  IF v_juego <> 'AL32UTF8' THEN
    RAISE_APPLICATION_ERROR(-20960, 'La base usa ' || v_juego || ' y el sistema necesita AL32UTF8.');
  END IF;
END;
/
INSERT INTO lop_texto (tipo, version, contenido, huella)
  SELECT 'AUTORIZACION', '2026.2', c, LOWER(RAWTOHEX(STANDARD_HASH(c, 'SHA256'))) FROM (SELECT 'Autorizo de manera expresa a la Cooperativa de Ahorro y Crédito «Padre Julián Lorente Ltda.» para que consulte mi información en la central de riesgo y en el buró de crédito, mientras esta autorización esté vigente, con el fin de evaluar mis solicitudes y dar seguimiento a mis créditos.' || CHR(10) || CHR(10) ||
    'En cumplimiento de la Ley Orgánica de Protección de Datos Personales, autorizo el tratamiento de mis datos de identidad, contacto, actividad económica, crediticios y transaccionales. La evaluación usa un cálculo automático; puedo pedir que una persona revise el resultado.' || CHR(10) || CHR(10) ||
    'Vigencia: 24 meses. Puedo revocarla cuando quiera desde la app o en una agencia. Si la revoco, mis solicitudes en trámite quedan suspendidas, sin que eso cuente como un rechazo.' AS c FROM dual)
   WHERE NOT EXISTS (SELECT 1 FROM lop_texto WHERE tipo = 'AUTORIZACION' AND version = '2026.2');
INSERT INTO lop_texto (tipo, version, contenido, huella)
  SELECT 'AVISO', '2026.2', c, LOWER(RAWTOHEX(STANDARD_HASH(c, 'SHA256'))) FROM (SELECT 'Responsable: Cooperativa de Ahorro y Crédito «Padre Julián Lorente Ltda.».' || CHR(10) || CHR(10) ||
    'Para qué usamos tus datos: identificarte, evaluar tus solicitudes de crédito, administrar tus créditos y cumplir las obligaciones legales de la cooperativa.' || CHR(10) || CHR(10) ||
    'Qué datos usamos: identidad, contacto, actividad económica, situación financiera, los documentos que cargas y tu información en el buró y la central de riesgo. La verificación con huella o rostro ocurre en tu teléfono: no recibimos ni guardamos tu biometría.' || CHR(10) || CHR(10) ||
    'Decisiones automáticas: un cálculo propone el resultado de tu solicitud. Puedes pedir que una persona lo revise.' || CHR(10) || CHR(10) ||
    'Tus derechos: acceder a tus datos, corregirlos, eliminarlos, oponerte a su uso, recibir una copia y revocar tu autorización. Pídelo desde tu perfil en la app o en cualquier agencia; respondemos en un plazo de 15 días.' || CHR(10) || CHR(10) ||
    'Este texto es provisional hasta que la cooperativa apruebe el definitivo.' AS c FROM dual)
   WHERE NOT EXISTS (SELECT 1 FROM lop_texto WHERE tipo = 'AVISO' AND version = '2026.2');
-- Una base nueva ya trae lo de todas las migraciones (migraciones/migrar.sql no las repite)
INSERT INTO ver_esquema (migracion) VALUES ('2026-11-15_recuperacion_clave');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-10_alineacion_sad_v7');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-10_motor_kiss_glm_v15');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-10_cu05_tres_subcasos');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-14_sad_v2_1_0');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-14_parametros_y_bandeja');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-15_auditoria_solo_insercion');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-15_bandeja_utc');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-15_campos_obligatorios');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-15_garantia_respaldada');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-15_reporte_diario');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-16_pd_no_determinada');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-19_bloqueo_acceso');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-26_biometria_webauthn_dactilar');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-28_comportamiento_no_informado');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-28_sin_hash_dactilar');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-29_validaciones_datos_y_cobranza');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-30_operaciones_core_y_sesion');
INSERT INTO ver_esquema (migracion) VALUES ('2026-12-31_cartera_avisos_y_decision');
INSERT INTO ver_esquema (migracion) VALUES ('2027-01-01_accesos_y_datos_personales');
INSERT INTO ver_esquema (migracion) VALUES ('2027-01-02_permisos_y_version');
INSERT INTO ver_esquema (migracion) VALUES ('2027-01-03_endurecimiento');

COMMIT;
