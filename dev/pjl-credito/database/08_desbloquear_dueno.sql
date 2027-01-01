-- Desbloquea el dueño del esquema para migrar (ver 08_bloquear_dueno.sql): @08_desbloquear_dueno.sql SCORE_PJL
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET DEFINE ON
SET VERIFY OFF
ALTER USER &1 ACCOUNT UNLOCK;
PROMPT Dueño del esquema desbloqueado.
