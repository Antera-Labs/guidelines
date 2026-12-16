-- =====================================================================
--  Reversión de 2026-12-14_sad_v2_1_0.sql (solo si la validación falló o en UAT).
--  Requiere las tablas BK_V210_* que creó la migración. Restaura el diccionario anterior
--  (cedula, probabilidad_default, score, categoria_riesgo, factores, dictamen, acta) y retira
--  las columnas nuevas. Después ejecute 03_pkg_credito.sql y 04_vistas.sql de la versión anterior
--  (git show <tag-anterior>:dev/pjl-credito/database/03_pkg_credito.sql). Si algo falla, restaure el expdp.
--  Nota: los datos creados después de la migración en columnas nuevas se pierden (quedan en el expdp).
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET SERVEROUTPUT ON
DECLARE
  PROCEDURE ddl (p VARCHAR2) IS BEGIN EXECUTE IMMEDIATE p; DBMS_OUTPUT.PUT_LINE('  ok  ' || SUBSTR(p, 1, 110)); END;
  PROCEDURE intenta (p VARCHAR2) IS BEGIN ddl(p); EXCEPTION WHEN OTHERS THEN DBMS_OUTPUT.PUT_LINE('  --  ' || SQLERRM); END;
BEGIN
  -- tb_decision
  intenta('ALTER TABLE tb_decision DROP CONSTRAINT ck_dec_acta');
  intenta('ALTER TABLE tb_decision DROP CONSTRAINT fk_decision_evaluacion');
  intenta('DROP INDEX ix_decision_eval');
  intenta('ALTER TABLE tb_decision DROP (id_evaluacion, monto_aprobado, plazo, usuario_dec)');
  intenta('ALTER TABLE tb_decision RENAME COLUMN veredicto_maestro TO dictamen');
  intenta('ALTER TABLE tb_decision RENAME CONSTRAINT ck_dec_veredicto TO ck_dec_dictamen');
  intenta('ALTER TABLE tb_decision RENAME COLUMN acta_comite TO acta');
  -- tb_evaluacion
  intenta('ALTER TABLE tb_evaluacion ADD (probabilidad_default NUMBER(7,5))');
  EXECUTE IMMEDIATE 'UPDATE tb_evaluacion SET probabilidad_default = pd_maestra';
  intenta('ALTER TABLE tb_evaluacion DROP CONSTRAINT ck_eval_pd');
  intenta('ALTER TABLE tb_evaluacion DROP (pd_interna, pd_buro, pd_maestra, tasa_raroc)');
  intenta('ALTER TABLE tb_evaluacion MODIFY (probabilidad_default NOT NULL)');
  intenta('ALTER TABLE tb_evaluacion ADD CONSTRAINT ck_eval_pd CHECK (probabilidad_default BETWEEN 0 AND 1)');
  intenta('ALTER TABLE tb_evaluacion RENAME COLUMN score_num TO score');
  intenta('ALTER TABLE tb_evaluacion RENAME COLUMN categoria TO categoria_riesgo');
  intenta('ALTER TABLE tb_evaluacion RENAME COLUMN factores_json TO factores');
  -- Vistas que agregó la v2.1.0 (el 04_vistas.sql anterior no las conoce)
  intenta('DROP VIEW v_evaluacion_scoring');
  intenta('DROP VIEW v_decision_credito');
  intenta('DROP VIEW v_alertas_cartera');
  -- tb_socio
  intenta('ALTER TABLE tb_socio DROP (nombres_completos, actividad_economica)');
  intenta('ALTER TABLE tb_socio RENAME COLUMN identificacion TO cedula');
  intenta('ALTER TABLE tb_socio RENAME CONSTRAINT uk_socio_identificacion TO uk_socio_cedula');
  -- formalización, crédito, producto, subetapa
  intenta('ALTER TABLE tb_condicion_credito DROP (pendientes_garantia, monto_esperado, legalizado_por, fecha_legalizacion)');
  intenta('ALTER TABLE tb_credito DROP (tipo_operacion, id_credito_origen, valor_desgravamen)');
  intenta('ALTER TABLE tb_producto_credito DROP (tasa_desgravamen, antiguedad_minima_meses, parametros_json)');
  intenta('ALTER TABLE tb_subetapa DROP (ultima_ejecucion, ejecutado_por)');
  intenta('ALTER TABLE tb_solicitud_credito DROP CONSTRAINT fk_solicitud_credito_origen');
  intenta('ALTER TABLE tb_solicitud_credito DROP (tipo_operacion, id_credito_origen)');
  -- catálogos con valores nuevos: se restauran las filas respaldadas
  EXECUTE IMMEDIATE q'[UPDATE tb_solicitud_credito s SET estado = (SELECT b.estado FROM bk_v210_solicitud_credito b WHERE b.id_solicitud = s.id_solicitud)
                        WHERE estado = 'BLOQUEADA' AND EXISTS (SELECT 1 FROM bk_v210_solicitud_credito b WHERE b.id_solicitud = s.id_solicitud)]';
  EXECUTE IMMEDIATE q'[UPDATE tb_solicitud_credito SET estado = 'RECHAZADA' WHERE estado = 'BLOQUEADA']';
  EXECUTE IMMEDIATE q'[UPDATE tb_usuario SET activo = 'N', rol = 'ADMIN' WHERE rol IN ('JEFE_AGENCIA','CUMPLIMIENTO')]';
  EXECUTE IMMEDIATE q'[DELETE FROM tb_alerta_cartera WHERE tipo = 'MORA_CRITICA']';
  intenta('ALTER TABLE tb_usuario DROP CONSTRAINT ck_usuario_rol');
  ddl(q'[ALTER TABLE tb_usuario ADD CONSTRAINT ck_usuario_rol CHECK (rol IN ('SOCIO','ASESOR','ANALISTA','RIESGO','COMITE','OPERACIONES','CARTERA','COBRANZA','ADMIN'))]');
  intenta('ALTER TABLE tb_solicitud_credito DROP CONSTRAINT ck_sol_estado');
  ddl(q'[ALTER TABLE tb_solicitud_credito ADD CONSTRAINT ck_sol_estado CHECK (estado IN ('EN_PROCESO','EN_COMITE','APROBADA','RECHAZADA','DESEMBOLSADA','DESISTIDA','ANULADA'))]');
  intenta('ALTER TABLE tb_alerta_cartera DROP CONSTRAINT ck_alerta_tipo');
  ddl(q'[ALTER TABLE tb_alerta_cartera ADD CONSTRAINT ck_alerta_tipo CHECK (tipo IN ('MORA_TEMPRANA','MORA_ALTA','DETERIORO_SCORE','VENCIMIENTO_PROXIMO'))]');
  -- tb_dictamen_scoring: vuelve a su nombre si la migración la había respaldado
  intenta('ALTER TABLE bk_v210_dictamen_scoring RENAME TO tb_dictamen_scoring');
END;
/
COMMIT;
PROMPT Reversión aplicada. Ejecute 03_pkg_credito.sql y 04_vistas.sql de la versión anterior.
