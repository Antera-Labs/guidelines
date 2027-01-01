-- =====================================================================
--  Migración: CU-05 con los tres subcasos del SAD v7 (§4)
--  Para bases creadas antes de este cambio. Las nuevas ya lo traen en
--  02_catalogos.sql y 03_pkg_credito.sql. Ejecutar conectado como el dueño
--  del esquema (SCORE_PJL). Después, volver a ejecutar 03_pkg_credito.sql
--  completo (PKG_CREDITO.DESEMBOLSAR registra el desembolso en la 5.3) y
--  recompilar el esquema: EXEC DBMS_UTILITY.COMPILE_SCHEMA(USER, FALSE)
--
--  5.1 Validar expediente · 5.2 Instrumentar y firmar operación ·
--  5.3 Desembolsar y legalizar crédito. Antes eran 5.1 Aceptación del
--  cliente y 5.2 Desembolso.
--  También corrige dos textos del catálogo: la 1.2 ya no menciona la
--  validación biométrica (SAD v7) y la 3.3 describe el modelo actual.
-- =====================================================================
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE OFF

DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM tb_subetapa WHERE id_subetapa = '5.3';
  IF n = 0 THEN
    UPDATE tb_etapa SET descripcion = 'Validación del expediente, instrumentación y firma, desembolso y legalización.' WHERE id_etapa = 5;

    UPDATE tb_subetapa SET orden = orden + 1 WHERE id_etapa = 6;
    INSERT INTO tb_subetapa (id_subetapa, id_etapa, nombre, capacidades, automatica, orden) VALUES ('5.3', 5, 'Desembolsar y legalizar crédito',
      'Acreditación en cuenta; verificación del crédito desembolsado; legalización y carga de pagarés', 'N', 16);
    UPDATE tb_subetapa SET nombre = 'Validar expediente',
      capacidades = 'Verificación de aprobación (fábrica / comité); revisión de la ficha del socio; control de situación económica y declaraciones (PEPS)'
     WHERE id_subetapa = '5.1';
    UPDATE tb_subetapa SET nombre = 'Instrumentar y firmar operación',
      capacidades = 'Registro de la operación; contrato, pagaré, garantías y tabla de amortización; firma del socio'
     WHERE id_subetapa = '5.2';
    UPDATE tb_subetapa SET capacidades = 'Verificación de cédula y datos contra el Registro Civil; consulta en listas restrictivas (PLA/FT)' WHERE id_subetapa = '1.2';
    UPDATE tb_subetapa SET capacidades = 'PD con XGBoost o GLM v15; PD maestra con el buró; puntaje crediticio' WHERE id_subetapa = '3.3';

    -- Los desembolsos ya registrados pasan de la 5.2 a la 5.3. Las solicitudes con todo
    -- firmado que esperan el desembolso quedan en la 5.2 (instrumentada y firmada).
    UPDATE tb_historial_solicitud SET id_subetapa = '5.3' WHERE id_subetapa = '5.2' AND evento = 'Desembolso acreditado';
    UPDATE tb_solicitud_credito s SET id_subetapa = '5.2'
     WHERE s.estado = 'APROBADA' AND s.id_subetapa = '5.1'
       AND EXISTS (SELECT 1 FROM tb_condicion_credito c
                    WHERE c.id_solicitud = s.id_solicitud
                      AND c.contrato_firmado = 'S' AND c.pagare_firmado = 'S' AND c.garantias_constituidas = 'S');
    COMMIT;
  END IF;
END;
/
