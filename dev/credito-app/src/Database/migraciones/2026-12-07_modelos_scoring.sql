WHENEVER SQLERROR EXIT SQL.SQLCODE

CREATE TABLE tb_modelo_scoring (
  version       VARCHAR2(40) NOT NULL CONSTRAINT pk_modelo_scoring PRIMARY KEY,
  estado        VARCHAR2(10) NOT NULL CONSTRAINT ck_modelo_estado CHECK (estado IN ('ACTIVO','SOMBRA','RETIRADO')),
  vigente_desde TIMESTAMP NOT NULL,
  parametros    VARCHAR2(4000) NOT NULL CONSTRAINT ck_modelo_parametros CHECK (parametros IS JSON),
  hash          CHAR(64) NOT NULL
);

CREATE OR REPLACE TRIGGER trg_modelo_parametros_inmutables
BEFORE UPDATE OF version, parametros, hash ON tb_modelo_scoring
BEGIN
  RAISE_APPLICATION_ERROR(-20000, 'Registre una nueva versión para cambiar los parámetros del modelo');
END;
/

INSERT INTO tb_modelo_scoring (version, estado, vigente_desde, parametros, hash)
SELECT 'logit-credito-v1.2', 'ACTIVO', TIMESTAMP '2000-01-01 00:00:00',
       parametros, LOWER(RAWTOHEX(STANDARD_HASH(parametros, 'SHA256')))
  FROM (SELECT '{"intercepto":-2.1,"rci":3.2,"rciOffset":-0.96,"endeudamiento":1.1,"endeudamientoOffset":-0.33,"buro":-0.0055,"mora":0.03,"antiguedad":-0.008,"antiguedadOffset":0.24,"estabilidad":-0.006,"estabilidadOffset":0.22,"ahorro":-0.45,"calificacion":0.9,"cortes":{"A":720,"B":650,"C":580,"D":500,"E":0},"ajusteTasa":{"A":-0.5,"B":0,"C":0.75,"D":1.5,"E":0}}' AS parametros FROM dual);

ALTER TABLE tb_evaluacion ADD (
  modelo_version        VARCHAR2(40) CONSTRAINT fk_eval_modelo REFERENCES tb_modelo_scoring,
  modelo_sombra         VARCHAR2(40) CONSTRAINT fk_eval_modelo_sombra REFERENCES tb_modelo_scoring,
  resultado_sombra      VARCHAR2(2000) CONSTRAINT ck_eval_sombra CHECK (resultado_sombra IS JSON)
);

UPDATE tb_evaluacion SET modelo_version = modelo WHERE modelo = 'logit-credito-v1.2';
COMMIT;
