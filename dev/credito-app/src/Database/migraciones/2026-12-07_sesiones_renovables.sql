WHENEVER SQLERROR EXIT SQL.SQLCODE

CREATE TABLE tb_refresh_token (
  hash_token      CHAR(64) NOT NULL CONSTRAINT pk_refresh_token PRIMARY KEY,
  id_usuario      NUMBER(8) NOT NULL CONSTRAINT fk_refresh_usuario REFERENCES tb_usuario,
  familia         VARCHAR2(36) NOT NULL,
  expira          TIMESTAMP NOT NULL,
  rotado          TIMESTAMP,
  revocado        TIMESTAMP
);
CREATE INDEX ix_refresh_usuario ON tb_refresh_token (id_usuario, familia);
CREATE INDEX ix_refresh_expira ON tb_refresh_token (expira);

CREATE OR REPLACE TRIGGER trg_revocar_sesiones
AFTER UPDATE OF activo, clave_hash ON tb_usuario FOR EACH ROW
BEGIN
  IF (:NEW.activo = 'N' AND :OLD.activo <> 'N') OR :NEW.clave_hash <> :OLD.clave_hash THEN
    UPDATE tb_refresh_token SET revocado = LOCALTIMESTAMP
     WHERE id_usuario = :NEW.id_usuario AND revocado IS NULL;
  END IF;
END;
/
