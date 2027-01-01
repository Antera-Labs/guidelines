-- =====================================================================
--  03_pkg_credito.sql — Transacciones del ciclo de crédito (PL/SQL)
--  Las transacciones viven en la base: el backend solo invoca estos
--  procedimientos dentro de su transacción.
-- =====================================================================

CREATE OR REPLACE PACKAGE pkg_credito AS

  -- Errores de negocio (ORA-20xxx) que el backend traduce a HTTP 409/422
  e_credito_inexistente   CONSTANT PLS_INTEGER := -20001;
  e_monto_invalido        CONSTANT PLS_INTEGER := -20010;
  e_credito_cancelado     CONSTANT PLS_INTEGER := -20011;
  e_no_formalizado        CONSTANT PLS_INTEGER := -20020;
  e_estado_invalido       CONSTANT PLS_INTEGER := -20021;
  e_duplicado             CONSTANT PLS_INTEGER := -20022;
  e_sin_legalizar         CONSTANT PLS_INTEGER := -20023;

  -- Mora crítica (CU-6.2, notificación a los ~4 meses de mora; misma regla que LST_MORA_4M):
  -- pasados estos días la gestión escala a cobranza judicial (SD-06).
  c_mora_critica_dias     CONSTANT PLS_INTEGER := 90;

  FUNCTION cuota_francesa (p_monto NUMBER, p_tasa_anual NUMBER, p_plazo NUMBER) RETURN NUMBER DETERMINISTIC;
  FUNCTION categoria_por_mora (p_dias NUMBER) RETURN VARCHAR2 DETERMINISTIC;

  -- Única fuente de la hora y del día del crédito: hora de Ecuador, sin depender de la zona del servidor ni de la sesión.
  FUNCTION ahora RETURN TIMESTAMP;
  FUNCTION hoy RETURN DATE;

  -- IP de la persona y petición que atiende esta sesión, para lo que auditan los disparadores. Con NULL se borran.
  PROCEDURE marcar_origen (p_ip IN VARCHAR2, p_correlacion IN VARCHAR2);

  PROCEDURE avanzar_etapa (
    p_id_solicitud  IN NUMBER,
    p_id_subetapa   IN VARCHAR2,
    p_evento        IN VARCHAR2,
    p_detalle       IN VARCHAR2 DEFAULT NULL,
    p_actor         IN VARCHAR2 DEFAULT 'Sistema',
    p_visible_socio IN VARCHAR2 DEFAULT 'S',
    p_fecha         IN TIMESTAMP DEFAULT NULL);

  PROCEDURE generar_tabla_amortizacion (p_id_credito IN NUMBER);

  -- CU-5.3 · Neto que se pedirá al core para una solicitud lista para desembolso. Valida lo mismo que DESEMBOLSAR y deja
  -- bloqueadas la solicitud y la operación de origen hasta el fin de la transacción. No cambia datos.
  PROCEDURE calcular_neto (
    p_id_solicitud     IN  NUMBER,
    p_fecha            IN  DATE,
    p_admite_sintetico IN  VARCHAR2,
    o_neto             OUT NUMBER,
    o_tasa_desgravamen OUT NUMBER);

  -- Registra el crédito. Si el dinero ya se pidió al core (ACREDITANDO), p_neto_operacion es lo acreditado y p_fecha_neto el
  -- día en que se calculó: el neto debe ser el mismo o no se registra nada. El desgravamen usa la tasa guardada con la operación.
  PROCEDURE desembolsar (
    p_id_solicitud  IN  NUMBER,
    p_cuenta        IN  VARCHAR2,
    p_actor         IN  VARCHAR2,
    o_id_credito    OUT NUMBER,
    p_fecha         IN  DATE DEFAULT NULL,
    p_admite_sintetico IN VARCHAR2 DEFAULT 'N',
    p_neto_operacion   IN NUMBER DEFAULT NULL,
    p_fecha_neto       IN DATE DEFAULT NULL);

  -- Parámetro institucional vigente (PAR_VALOR) en la fecha; NULL si no hay valor aprobado.
  -- p_admite_sintetico = 'S' solo fuera de producción: acepta valores SINTETICO_UAT (el OFICIAL siempre prevalece).
  FUNCTION parametro (p_codigo VARCHAR2, p_id_producto NUMBER, p_fecha DATE DEFAULT NULL, p_admite_sintetico VARCHAR2 DEFAULT 'N') RETURN NUMBER;
  FUNCTION parametro_origen (p_codigo VARCHAR2, p_id_producto NUMBER, p_fecha DATE DEFAULT NULL, p_admite_sintetico VARCHAR2 DEFAULT 'N') RETURN VARCHAR2;

  -- CU-5.3 · El Jefe de Agencia legaliza y carga los pagarés al cierre del día
  PROCEDURE legalizar_pagare (p_id_solicitud IN NUMBER, p_id_usuario IN NUMBER, p_actor IN VARCHAR2);

  -- Comprueba, con el crédito bloqueado, que REGISTRAR_PAGO aceptará este pago. Se llama antes de debitar en el core.
  PROCEDURE validar_pago (p_id_credito IN NUMBER, p_monto IN NUMBER, p_referencia IN VARCHAR2);

  PROCEDURE registrar_pago (
    p_id_credito    IN  NUMBER,
    p_monto         IN  NUMBER,
    p_canal         IN  VARCHAR2,
    p_referencia    IN  VARCHAR2,
    p_actor         IN  VARCHAR2,
    o_id_pago       OUT NUMBER,
    p_fecha         IN  TIMESTAMP DEFAULT NULL);

  -- Mora por cobrar de una cuota a la fecha: lo devengado sin pagar más la que corre sobre el capital pendiente desde
  -- p_mora_hasta (NULL: desde el vencimiento). Único cálculo para el total adeudado, el pago y la tabla de amortización.
  FUNCTION mora_pendiente (p_capital_pendiente NUMBER, p_tasa NUMBER, p_venc DATE, p_mora_generada NUMBER,
                           p_mora_pagada NUMBER, p_mora_hasta DATE, p_fecha DATE DEFAULT NULL) RETURN NUMBER;

  FUNCTION total_adeudado (p_id_credito NUMBER, p_fecha DATE DEFAULT NULL) RETURN NUMBER;

  PROCEDURE actualizar_cartera (p_fecha IN DATE DEFAULT NULL);

  PROCEDURE calcular_provisiones (p_periodo IN VARCHAR2 DEFAULT NULL);

  -- CU-6.3 · Reporte diario de gestión y pérdida esperada del día de cierre p_fecha (REP_DIARIO, una fila por día)
  PROCEDURE generar_reporte_diario (p_fecha IN DATE, p_periodo IN VARCHAR2 DEFAULT NULL);

END pkg_credito;
/

CREATE OR REPLACE PACKAGE BODY pkg_credito AS

  FUNCTION ahora RETURN TIMESTAMP IS
  BEGIN
    RETURN CAST(SYSTIMESTAMP AT TIME ZONE 'America/Guayaquil' AS TIMESTAMP);
  END ahora;

  FUNCTION hoy RETURN DATE IS
  BEGIN
    RETURN TRUNC(CAST(ahora AS DATE));
  END hoy;

  PROCEDURE marcar_origen (p_ip IN VARCHAR2, p_correlacion IN VARCHAR2) IS
  BEGIN
    DBMS_SESSION.SET_IDENTIFIER(SUBSTR(p_ip, 1, 45));
    DBMS_APPLICATION_INFO.SET_CLIENT_INFO(SUBSTR(p_correlacion, 1, 64));
  END marcar_origen;

  -- -------------------------------------------------------------------
  FUNCTION cuota_francesa (p_monto NUMBER, p_tasa_anual NUMBER, p_plazo NUMBER) RETURN NUMBER DETERMINISTIC IS
    v_i NUMBER := p_tasa_anual / 100 / 12;
  BEGIN
    IF v_i = 0 THEN
      RETURN ROUND(p_monto / p_plazo, 2);
    END IF;
    RETURN ROUND(p_monto * v_i / (1 - POWER(1 + v_i, -p_plazo)), 2);
  END cuota_francesa;

  -- -------------------------------------------------------------------
  FUNCTION categoria_por_mora (p_dias NUMBER) RETURN VARCHAR2 DETERMINISTIC IS
  BEGIN
    RETURN CASE
             WHEN p_dias <= 5  THEN 'A'
             WHEN p_dias <= 30 THEN 'B'
             WHEN p_dias <= 60 THEN 'C'
             WHEN p_dias <= 90 THEN 'D'
             ELSE 'E'
           END;
  END categoria_por_mora;

  -- -------------------------------------------------------------------
  FUNCTION mora_cuota (p_saldo_capital NUMBER, p_tasa NUMBER, p_venc DATE, p_fecha DATE) RETURN NUMBER IS
    v_dias NUMBER := GREATEST(0, TRUNC(p_fecha) - p_venc);
  BEGIN
    -- Interés de mora: 1,1 veces la tasa nominal, base 360 días
    RETURN ROUND(p_saldo_capital * (p_tasa * 1.1 / 100 / 360) * v_dias, 2);
  END mora_cuota;

  FUNCTION mora_pendiente (p_capital_pendiente NUMBER, p_tasa NUMBER, p_venc DATE, p_mora_generada NUMBER,
                           p_mora_pagada NUMBER, p_mora_hasta DATE, p_fecha DATE DEFAULT NULL) RETURN NUMBER IS
    v_fecha DATE := NVL(TRUNC(p_fecha), hoy);
  BEGIN
    IF p_mora_hasta IS NULL THEN
      RETURN GREATEST(0, mora_cuota(p_capital_pendiente, p_tasa, p_venc, v_fecha) - p_mora_pagada);
    END IF;
    -- Lo pagado se descuenta del total: un abono que no llegó a capital pudo cubrir parte del tramo que aún corre
    RETURN GREATEST(0, p_mora_generada + mora_cuota(p_capital_pendiente, p_tasa, p_mora_hasta, v_fecha) - p_mora_pagada);
  END mora_pendiente;

  -- -------------------------------------------------------------------
  PROCEDURE avanzar_etapa (
    p_id_solicitud  IN NUMBER,
    p_id_subetapa   IN VARCHAR2,
    p_evento        IN VARCHAR2,
    p_detalle       IN VARCHAR2 DEFAULT NULL,
    p_actor         IN VARCHAR2 DEFAULT 'Sistema',
    p_visible_socio IN VARCHAR2 DEFAULT 'S',
    p_fecha         IN TIMESTAMP DEFAULT NULL)
  IS
    v_etapa_nueva  tb_subetapa.id_etapa%TYPE;
    v_etapa_actual tb_solicitud_credito.id_etapa%TYPE;
    v_sub_actual   tb_solicitud_credito.id_subetapa%TYPE;
    v_estado       tb_solicitud_credito.estado%TYPE;
    v_fecha        TIMESTAMP := NVL(p_fecha, ahora);
  BEGIN
    SELECT id_etapa INTO v_etapa_nueva FROM tb_subetapa WHERE id_subetapa = p_id_subetapa;
    SELECT id_etapa, id_subetapa, estado INTO v_etapa_actual, v_sub_actual, v_estado
      FROM tb_solicitud_credito WHERE id_solicitud = p_id_solicitud FOR UPDATE;
    -- Suspendida (el socio revocó su autorización): admite notas en su historial, pero no avanza
    IF v_estado = 'SUSPENDIDA' AND p_id_subetapa <> v_sub_actual THEN
      RAISE_APPLICATION_ERROR(e_estado_invalido, 'La solicitud está suspendida: el socio debe firmar de nuevo su autorización.');
    END IF;

    UPDATE tb_solicitud_credito
       SET id_subetapa = p_id_subetapa,
           id_etapa    = v_etapa_nueva,
           fecha_etapa = CASE WHEN v_etapa_nueva <> v_etapa_actual THEN v_fecha ELSE fecha_etapa END
     WHERE id_solicitud = p_id_solicitud;

    INSERT INTO tb_historial_solicitud (id_solicitud, id_subetapa, evento, detalle, visible_socio, actor, fecha)
    VALUES (p_id_solicitud, p_id_subetapa, p_evento, p_detalle, p_visible_socio, p_actor, v_fecha);
  END avanzar_etapa;

  -- -------------------------------------------------------------------
  PROCEDURE generar_tabla_amortizacion (p_id_credito IN NUMBER) IS
    v_cr      tb_credito%ROWTYPE;
    v_i       NUMBER;
    v_saldo   NUMBER;
    v_interes NUMBER;
    v_capital NUMBER;
  BEGIN
    SELECT * INTO v_cr FROM tb_credito WHERE id_credito = p_id_credito;
    DELETE FROM tb_cuota WHERE id_credito = p_id_credito;

    v_i     := v_cr.tasa_nominal / 100 / 12;
    v_saldo := v_cr.monto;

    FOR k IN 1 .. v_cr.plazo_meses LOOP
      v_interes := ROUND(v_saldo * v_i, 2);
      IF k = v_cr.plazo_meses THEN
        v_capital := v_saldo;
      ELSE
        v_capital := v_cr.cuota_mensual - v_interes;
      END IF;
      v_saldo := v_saldo - v_capital;

      INSERT INTO tb_cuota (id_credito, numero, fecha_vencimiento, capital, interes, valor_cuota, saldo_capital)
      VALUES (p_id_credito, k, ADD_MONTHS(v_cr.fecha_desembolso, k), v_capital, v_interes, v_capital + v_interes, v_saldo);
    END LOOP;
  END generar_tabla_amortizacion;

  -- -------------------------------------------------------------------
  -- Neto a acreditar = Monto Esperado o, por defecto, aprobado − desgravamen − saldo de la operación de origen
  PROCEDURE neto_a_acreditar (
    p_sol              IN  tb_solicitud_credito%ROWTYPE,
    p_fecha            IN  DATE,
    p_admite_sintetico IN  VARCHAR2,
    o_cond             OUT tb_condicion_credito%ROWTYPE,
    o_tasa_desg        OUT NUMBER,
    o_origen_desg      OUT VARCHAR2,
    o_desgravamen      OUT NUMBER,
    o_neto             OUT NUMBER)
  IS
    v_saldo_origen  NUMBER := 0;
    v_estado_origen tb_credito.estado%TYPE;
    v_n             NUMBER;
    v_tasa_pedida   NUMBER;
  BEGIN
    BEGIN
      SELECT * INTO o_cond FROM tb_condicion_credito WHERE id_solicitud = p_sol.id_solicitud;
    EXCEPTION WHEN NO_DATA_FOUND THEN
      RAISE_APPLICATION_ERROR(e_no_formalizado, 'La solicitud no tiene condiciones definidas.');
    END;

    IF o_cond.aceptada_socio <> 'S' OR o_cond.contrato_firmado <> 'S' OR o_cond.pagare_firmado <> 'S' THEN
      RAISE_APPLICATION_ERROR(e_no_formalizado, 'Falta la aceptación del socio, el contrato o el pagaré firmado.');
    END IF;

    -- Garantía real (hipotecaria / prendaria) sin constituir: el SAD (CU-05) deja pendiente de confirmación si
    -- bloquea el desembolso; aquí no se inventa el bloqueo, pero el pendiente debe quedar registrado.
    IF o_cond.tipo_garantia IN ('HIPOTECARIA','PRENDARIA') AND o_cond.garantias_constituidas <> 'S'
       AND o_cond.pendientes_garantia IS NULL THEN
      RAISE_APPLICATION_ERROR(e_no_formalizado, 'Registre los pendientes de la garantía real antes del desembolso.');
    END IF;

    -- Débito automático de valores (desgravamen): parámetro versionado PAR_VALOR vigente en la fecha; si no hay,
    -- la columna histórica del producto. NULL = parámetro institucional pendiente.
    o_desgravamen := 0;
    o_tasa_desg := parametro('TASA_DESGRAVAMEN', p_sol.id_producto, p_fecha, p_admite_sintetico);
    o_origen_desg := parametro_origen('TASA_DESGRAVAMEN', p_sol.id_producto, p_fecha, p_admite_sintetico);
    IF o_tasa_desg IS NULL THEN
      SELECT tasa_desgravamen INTO o_tasa_desg FROM tb_producto_credito WHERE id_producto = p_sol.id_producto;
      o_origen_desg := 'tasa del producto';
    END IF;
    -- Dinero ya pedido al core: vale la tasa con que se calculó (NULL = sin parametrizar), aunque el parámetro haya cambiado
    IF p_sol.estado = 'ACREDITANDO' THEN
      BEGIN
        SELECT tasa_desgravamen INTO v_tasa_pedida FROM int_operacion_core
         WHERE id_solicitud = p_sol.id_solicitud AND tipo = 'ACREDITACION' AND estado IN ('ABIERTA','POR_CONFIRMAR');
      EXCEPTION WHEN NO_DATA_FOUND THEN
        RAISE_APPLICATION_ERROR(e_estado_invalido, 'La solicitud no tiene una acreditación pedida al core.');
      END;
      IF NVL(v_tasa_pedida, -1) <> NVL(o_tasa_desg, -1) THEN
        o_tasa_desg := v_tasa_pedida;
        o_origen_desg := 'tasa de la acreditación';
      END IF;
    END IF;
    IF o_tasa_desg IS NOT NULL THEN
      o_desgravamen := ROUND(o_cond.monto_aprobado * o_tasa_desg, 2);
    END IF;

    -- Novación / refinanciamiento / reestructuración: la operación de origen se cancela con el nuevo crédito. Se bloquea
    -- antes de leer su saldo: ningún pago puede cambiarlo entre el cálculo y el fin de la transacción.
    IF p_sol.tipo_operacion <> 'NUEVA' THEN
      IF p_sol.id_credito_origen IS NULL THEN
        RAISE_APPLICATION_ERROR(e_estado_invalido, 'La ' || LOWER(p_sol.tipo_operacion) || ' requiere la operación de origen.');
      END IF;
      SELECT estado INTO v_estado_origen FROM tb_credito WHERE id_credito = p_sol.id_credito_origen FOR UPDATE;
      IF v_estado_origen = 'CANCELADO' THEN
        RAISE_APPLICATION_ERROR(e_estado_invalido, 'La operación de origen ya está cancelada.');
      END IF;
      SELECT COUNT(*) INTO v_n FROM int_operacion_core
       WHERE id_credito = p_sol.id_credito_origen AND tipo = 'DEBITO' AND estado IN ('ABIERTA','POR_CONFIRMAR');
      IF v_n > 0 THEN
        RAISE_APPLICATION_ERROR(e_estado_invalido, 'La operación de origen tiene un pago por confirmar.');
      END IF;
      SELECT COUNT(*) INTO v_n FROM tb_solicitud_credito
       WHERE id_credito_origen = p_sol.id_credito_origen AND estado = 'ACREDITANDO' AND id_solicitud <> p_sol.id_solicitud;
      IF v_n > 0 THEN
        RAISE_APPLICATION_ERROR(e_estado_invalido, 'Otra solicitud ya está cancelando la operación de origen.');
      END IF;
      v_saldo_origen := total_adeudado(p_sol.id_credito_origen, p_fecha);
      IF v_saldo_origen > o_cond.monto_aprobado THEN
        RAISE_APPLICATION_ERROR(e_monto_invalido, 'El monto no cubre el saldo de la operación de origen.');
      END IF;
    END IF;

    -- Monto Esperado (CU-5.3): por defecto el neto; si Operaciones fijó uno, nunca puede superarlo
    o_neto := o_cond.monto_aprobado - o_desgravamen - v_saldo_origen;
    IF o_neto < 0 THEN
      RAISE_APPLICATION_ERROR(e_monto_invalido, 'El monto no cubre el desgravamen y el saldo de la operación de origen.');
    END IF;
    IF o_cond.monto_esperado < 0 OR o_cond.monto_esperado > o_neto THEN
      RAISE_APPLICATION_ERROR(e_monto_invalido, 'El Monto Esperado supera el neto a acreditar (aprobado menos desgravamen y saldo de origen).');
    END IF;
    o_neto := NVL(o_cond.monto_esperado, o_neto);
  END neto_a_acreditar;

  -- -------------------------------------------------------------------
  PROCEDURE calcular_neto (
    p_id_solicitud     IN  NUMBER,
    p_fecha            IN  DATE,
    p_admite_sintetico IN  VARCHAR2,
    o_neto             OUT NUMBER,
    o_tasa_desgravamen OUT NUMBER)
  IS
    v_sol    tb_solicitud_credito%ROWTYPE;
    v_cond   tb_condicion_credito%ROWTYPE;
    v_origen VARCHAR2(60);
    v_desg   NUMBER;
  BEGIN
    SELECT * INTO v_sol FROM tb_solicitud_credito WHERE id_solicitud = p_id_solicitud FOR UPDATE;
    IF v_sol.estado = 'SUSPENDIDA' THEN
      RAISE_APPLICATION_ERROR(e_estado_invalido, 'La solicitud está suspendida: el socio debe firmar de nuevo su autorización.');
    END IF;
    IF v_sol.estado <> 'APROBADA' THEN
      RAISE_APPLICATION_ERROR(e_estado_invalido, 'La solicitud no está aprobada (estado ' || v_sol.estado || ').');
    END IF;
    neto_a_acreditar(v_sol, TRUNC(p_fecha), p_admite_sintetico, v_cond, o_tasa_desgravamen, v_origen, v_desg, o_neto);
  END calcular_neto;

  -- -------------------------------------------------------------------
  PROCEDURE desembolsar (
    p_id_solicitud  IN  NUMBER,
    p_cuenta        IN  VARCHAR2,
    p_actor         IN  VARCHAR2,
    o_id_credito    OUT NUMBER,
    p_fecha         IN  DATE DEFAULT NULL,
    p_admite_sintetico IN VARCHAR2 DEFAULT 'N',
    p_neto_operacion   IN NUMBER DEFAULT NULL,
    p_fecha_neto       IN DATE DEFAULT NULL)
  IS
    v_origen_desg  VARCHAR2(60);
    v_sol   tb_solicitud_credito%ROWTYPE;
    v_cond  tb_condicion_credito%ROWTYPE;
    v_existe       NUMBER;
    v_tasa_desg    NUMBER;
    v_desgravamen  NUMBER;
    v_neto         NUMBER;
    v_fecha DATE := NVL(TRUNC(p_fecha), hoy);
    -- En línea se usa la hora real; en cargas históricas (p_fecha informada) las 10:00 de ese día
    v_momento TIMESTAMP := CASE WHEN p_fecha IS NULL THEN ahora ELSE CAST(TRUNC(p_fecha) AS TIMESTAMP) + INTERVAL '10' HOUR END;
  BEGIN
    SELECT * INTO v_sol FROM tb_solicitud_credito WHERE id_solicitud = p_id_solicitud FOR UPDATE;
    IF v_sol.estado = 'SUSPENDIDA' THEN
      RAISE_APPLICATION_ERROR(e_estado_invalido, 'La solicitud está suspendida: el socio debe firmar de nuevo su autorización.');
    END IF;

    -- Desembolso duplicado: una solicitud genera a lo sumo una operación (también uk_credito_solicitud)
    SELECT COUNT(*) INTO v_existe FROM tb_credito WHERE id_solicitud = p_id_solicitud;
    IF v_existe > 0 THEN
      RAISE_APPLICATION_ERROR(e_duplicado, 'La solicitud ya fue desembolsada.');
    END IF;

    -- DESISTIDA, RECHAZADA, BLOQUEADA, ANULADA… nunca se desembolsan
    IF v_sol.estado NOT IN ('APROBADA','ACREDITANDO') THEN
      RAISE_APPLICATION_ERROR(e_estado_invalido, 'La solicitud no está aprobada (estado ' || v_sol.estado || ').');
    END IF;
    IF v_sol.estado = 'ACREDITANDO' AND p_neto_operacion IS NULL THEN
      RAISE_APPLICATION_ERROR(e_estado_invalido, 'Falta el monto acreditado por el core.');
    END IF;

    neto_a_acreditar(v_sol, TRUNC(NVL(p_fecha_neto, v_fecha)), p_admite_sintetico, v_cond, v_tasa_desg, v_origen_desg, v_desgravamen, v_neto);
    IF p_neto_operacion <> v_neto THEN
      RAISE_APPLICATION_ERROR(e_monto_invalido, 'El neto calculado no coincide con el monto acreditado por el core.');
    END IF;

    BEGIN
      INSERT INTO tb_credito (id_solicitud, id_socio, id_producto, monto, plazo_meses, tasa_nominal, cuota_mensual,
                              cuenta_acreditacion, fecha_desembolso, fecha_vencimiento, saldo_capital, categoria_riesgo,
                              score_comportamiento, estado, tipo_operacion, id_credito_origen, valor_desgravamen)
      VALUES (p_id_solicitud, v_sol.id_socio, v_sol.id_producto, v_cond.monto_aprobado, v_cond.plazo_meses,
              v_cond.tasa_nominal, v_cond.cuota_mensual, p_cuenta, v_fecha, ADD_MONTHS(v_fecha, v_cond.plazo_meses),
              v_cond.monto_aprobado, 'A', 880, 'VIGENTE', v_sol.tipo_operacion, v_sol.id_credito_origen, v_desgravamen)
      RETURNING id_credito INTO o_id_credito;
    EXCEPTION WHEN DUP_VAL_ON_INDEX THEN
      IF INSTR(UPPER(SQLERRM), 'UK_CREDITO_ORIGEN') > 0 THEN
        RAISE_APPLICATION_ERROR(e_estado_invalido, 'La operación de origen ya fue cancelada con otro crédito.');
      END IF;
      RAISE;
    END;

    UPDATE tb_condicion_credito
       SET monto_esperado = v_neto
     WHERE id_solicitud = p_id_solicitud;

    IF v_sol.id_credito_origen IS NOT NULL THEN
      UPDATE tb_cuota SET estado = 'PAGADA', fecha_pago = v_fecha
       WHERE id_credito = v_sol.id_credito_origen AND estado <> 'PAGADA';
      UPDATE tb_credito SET saldo_capital = 0, dias_mora = 0, estado = 'CANCELADO'
       WHERE id_credito = v_sol.id_credito_origen;
    END IF;

    generar_tabla_amortizacion(o_id_credito);

    UPDATE tb_solicitud_credito
       SET estado = 'DESEMBOLSADA', fecha_cierre = v_momento
     WHERE id_solicitud = p_id_solicitud;

    -- CU-5.3: acreditación, verificación del crédito desembolsado y entrega del pagaré para su legalización
    avanzar_etapa(p_id_solicitud, '5.3', 'Desembolso acreditado',
                  'Se acreditaron $' || TO_CHAR(v_neto, 'FM999G999G990D00', 'NLS_NUMERIC_CHARACTERS=''.,''') ||
                  ' en la cuenta ' || SUBSTR(p_cuenta, 1, 3) || '****' || SUBSTR(p_cuenta, -3) || '.',
                  p_actor, 'S', v_momento);
    avanzar_etapa(p_id_solicitud, '5.3', 'Pagaré en legalización',
                  'Crédito verificado como desembolsado. El pagaré pasa al jefe de agencia para su legalización y carga al cierre del día.',
                  p_actor, 'N', v_momento);
    IF v_tasa_desg IS NOT NULL THEN
      avanzar_etapa(p_id_solicitud, '5.3', 'Débito de desgravamen',
                    'Débito automático de $' || TO_CHAR(v_desgravamen, 'FM999G990D00', 'NLS_NUMERIC_CHARACTERS=''.,''') ||
                    CASE WHEN v_origen_desg LIKE 'SINTETICO%' THEN ' (tasa sintética de UAT, no institucional).'
                         WHEN v_origen_desg = 'tasa de la acreditación' THEN ' (tasa vigente al pedir la acreditación).' ELSE '.' END,
                    p_actor, 'S', v_momento);
    ELSE
      avanzar_etapa(p_id_solicitud, '5.3', 'Desgravamen sin parametrizar',
                    'El producto no tiene tasa de desgravamen definida por la cooperativa: no se debitó valor alguno.',
                    'Sistema', 'N', v_momento);
    END IF;
    avanzar_etapa(p_id_solicitud, '6.1', 'Crédito en seguimiento',
                  'Operación activa; tabla de amortización de ' || v_cond.plazo_meses || ' cuotas generada.',
                  'Sistema', 'S', v_momento + INTERVAL '1' SECOND);
  END desembolsar;

  -- -------------------------------------------------------------------
  --  CU-5.3 · Legalización y carga de pagarés (Jefe de Agencia)
  -- -------------------------------------------------------------------
  PROCEDURE legalizar_pagare (p_id_solicitud IN NUMBER, p_id_usuario IN NUMBER, p_actor IN VARCHAR2) IS
    v_estado tb_solicitud_credito.estado%TYPE;
    v_legal  tb_condicion_credito.fecha_legalizacion%TYPE;
  BEGIN
    SELECT s.estado, c.fecha_legalizacion INTO v_estado, v_legal
      FROM tb_solicitud_credito s JOIN tb_condicion_credito c ON c.id_solicitud = s.id_solicitud
     WHERE s.id_solicitud = p_id_solicitud
       FOR UPDATE OF c.fecha_legalizacion;
    IF v_estado <> 'DESEMBOLSADA' THEN
      RAISE_APPLICATION_ERROR(e_sin_legalizar, 'Solo se legaliza el pagaré de un crédito desembolsado.');
    END IF;
    IF v_legal IS NOT NULL THEN
      RAISE_APPLICATION_ERROR(e_duplicado, 'El pagaré ya fue legalizado.');
    END IF;
    UPDATE tb_condicion_credito SET legalizado_por = p_id_usuario, fecha_legalizacion = ahora
     WHERE id_solicitud = p_id_solicitud;
    avanzar_etapa(p_id_solicitud, '5.3', 'Pagaré legalizado',
                  'El jefe de agencia legalizó el pagaré y lo cargó al sistema.', p_actor, 'N', ahora);
  EXCEPTION
    WHEN NO_DATA_FOUND THEN
      RAISE_APPLICATION_ERROR(e_credito_inexistente, 'La solicitud no tiene condiciones registradas.');
  END legalizar_pagare;

  -- -------------------------------------------------------------------
  FUNCTION parametro_fila (p_codigo VARCHAR2, p_id_producto NUMBER, p_fecha DATE, p_admite_sintetico VARCHAR2) RETURN par_valor%ROWTYPE IS
    v par_valor%ROWTYPE;
    v_fecha DATE := NVL(TRUNC(p_fecha), hoy);
  BEGIN
    SELECT * INTO v FROM (
      SELECT * FROM par_valor
       WHERE codigo = p_codigo AND estado = 'VIGENTE'
         AND (id_producto = p_id_producto OR id_producto IS NULL)
         AND (origen = 'OFICIAL' OR (p_admite_sintetico = 'S' AND origen = 'SINTETICO_UAT'))
         AND vigente_desde <= v_fecha AND (vigente_hasta IS NULL OR vigente_hasta >= v_fecha)
       ORDER BY CASE origen WHEN 'OFICIAL' THEN 0 ELSE 1 END, CASE WHEN id_producto IS NULL THEN 1 ELSE 0 END,
                vigente_desde DESC, version DESC)
     WHERE ROWNUM = 1;
    RETURN v;
  EXCEPTION WHEN NO_DATA_FOUND THEN
    RETURN NULL;
  END parametro_fila;

  FUNCTION parametro (p_codigo VARCHAR2, p_id_producto NUMBER, p_fecha DATE DEFAULT NULL, p_admite_sintetico VARCHAR2 DEFAULT 'N') RETURN NUMBER IS
  BEGIN
    RETURN parametro_fila(p_codigo, p_id_producto, p_fecha, p_admite_sintetico).valor;
  END parametro;

  FUNCTION parametro_origen (p_codigo VARCHAR2, p_id_producto NUMBER, p_fecha DATE DEFAULT NULL, p_admite_sintetico VARCHAR2 DEFAULT 'N') RETURN VARCHAR2 IS
    v par_valor%ROWTYPE := parametro_fila(p_codigo, p_id_producto, p_fecha, p_admite_sintetico);
  BEGIN
    RETURN CASE WHEN v.id_valor IS NULL THEN NULL ELSE v.origen || ' v' || v.version END;
  END parametro_origen;

  FUNCTION total_adeudado (p_id_credito NUMBER, p_fecha DATE DEFAULT NULL) RETURN NUMBER IS
    v_total NUMBER := 0;
    v_tasa  NUMBER;
    v_fecha DATE := NVL(TRUNC(p_fecha), hoy);
  BEGIN
    SELECT tasa_nominal INTO v_tasa FROM tb_credito WHERE id_credito = p_id_credito;
    FOR c IN (SELECT * FROM tb_cuota WHERE id_credito = p_id_credito AND estado <> 'PAGADA') LOOP
      v_total := v_total
               + (c.capital - c.capital_pagado)
               + (c.interes - c.interes_pagado)
               + mora_pendiente(c.capital - c.capital_pagado, v_tasa, c.fecha_vencimiento, c.mora_generada, c.mora_pagada,
                                c.mora_hasta, v_fecha);
    END LOOP;
    RETURN v_total;
  END total_adeudado;

  -- -------------------------------------------------------------------
  -- Reglas de un pago sobre el crédito ya bloqueado. Lo pedido al core y aún sin registrar cuenta como pagado: así un
  -- cobro hecho siempre se puede registrar, aunque entretanto entre otro pago.
  PROCEDURE comprobar_pago (p_cr tb_credito%ROWTYPE, p_monto NUMBER, p_fecha DATE, p_referencia VARCHAR2) IS
    v_n         NUMBER;
    v_reservado NUMBER;
  BEGIN
    IF p_cr.estado = 'CANCELADO' THEN
      RAISE_APPLICATION_ERROR(e_credito_cancelado, 'El crédito ya está cancelado.');
    END IF;
    IF p_monto IS NULL OR p_monto <= 0 THEN
      RAISE_APPLICATION_ERROR(e_monto_invalido, 'El monto del pago debe ser mayor que cero.');
    END IF;
    SELECT COUNT(*) INTO v_n FROM tb_solicitud_credito WHERE id_credito_origen = p_cr.id_credito AND estado = 'ACREDITANDO';
    IF v_n > 0 THEN
      RAISE_APPLICATION_ERROR(e_estado_invalido, 'El crédito se está cancelando con una operación nueva y no admite pagos.');
    END IF;
    SELECT NVL(SUM(monto), 0) INTO v_reservado FROM int_operacion_core
     WHERE id_credito = p_cr.id_credito AND tipo = 'DEBITO' AND estado IN ('ABIERTA','POR_CONFIRMAR')
       AND clave_idempotencia <> 'DEB-' || p_referencia;
    IF p_monto > total_adeudado(p_cr.id_credito, p_fecha) - v_reservado + 0.005 THEN
      RAISE_APPLICATION_ERROR(e_monto_invalido, CASE WHEN v_reservado = 0 THEN 'El monto supera el total adeudado.'
        ELSE 'El monto supera el total adeudado, porque hay un pago desde la app por confirmar.' END);
    END IF;
  END comprobar_pago;

  -- -------------------------------------------------------------------
  PROCEDURE validar_pago (p_id_credito IN NUMBER, p_monto IN NUMBER, p_referencia IN VARCHAR2) IS
    v_cr tb_credito%ROWTYPE;
  BEGIN
    SELECT * INTO v_cr FROM tb_credito WHERE id_credito = p_id_credito FOR UPDATE;
    comprobar_pago(v_cr, p_monto, CAST(ahora AS DATE), p_referencia);
  EXCEPTION WHEN NO_DATA_FOUND THEN
    RAISE_APPLICATION_ERROR(e_credito_inexistente, 'El crédito ' || p_id_credito || ' no existe.');
  END validar_pago;

  -- -------------------------------------------------------------------
  -- Cuotas vencidas, días de mora, categoría y estado de un crédito no cancelado. Quien llama ya lo tiene bloqueado: siempre
  -- se bloquea primero el crédito y después sus cuotas. JUDICIAL solo lo cambia una persona.
  PROCEDURE actualizar_mora (p_id_credito NUMBER, p_fecha DATE, o_dias OUT NUMBER) IS
  BEGIN
    UPDATE tb_cuota
       SET estado = 'VENCIDA'
     WHERE id_credito = p_id_credito AND estado IN ('PENDIENTE','PARCIAL') AND fecha_vencimiento < p_fecha;

    SELECT NVL(MAX(GREATEST(0, p_fecha - fecha_vencimiento)), 0) INTO o_dias
      FROM tb_cuota WHERE id_credito = p_id_credito AND estado = 'VENCIDA';

    UPDATE tb_credito
       SET dias_mora = o_dias,
           categoria_riesgo = categoria_por_mora(o_dias),
           estado = CASE WHEN estado = 'JUDICIAL' THEN 'JUDICIAL'
                         WHEN o_dias > 30 THEN 'VENCIDO'
                         ELSE 'VIGENTE' END
     WHERE id_credito = p_id_credito;
  END actualizar_mora;

  -- -------------------------------------------------------------------
  PROCEDURE registrar_pago (
    p_id_credito    IN  NUMBER,
    p_monto         IN  NUMBER,
    p_canal         IN  VARCHAR2,
    p_referencia    IN  VARCHAR2,
    p_actor         IN  VARCHAR2,
    o_id_pago       OUT NUMBER,
    p_fecha         IN  TIMESTAMP DEFAULT NULL)
  IS
    v_cr        tb_credito%ROWTYPE;
    v_fecha     TIMESTAMP := NVL(p_fecha, ahora);
    v_resto     NUMBER := p_monto;
    v_cap_tot   NUMBER := 0;
    v_int_tot   NUMBER := 0;
    v_mora_tot  NUMBER := 0;
    v_mora      NUMBER;
    v_a_mora    NUMBER;
    v_a_int     NUMBER;
    v_a_cap     NUMBER;
    v_dia       DATE;
    v_dias      NUMBER;
    v_saldo     NUMBER;
  BEGIN
    v_dia := TRUNC(CAST(v_fecha AS DATE));
    BEGIN
      SELECT * INTO v_cr FROM tb_credito WHERE id_credito = p_id_credito FOR UPDATE;
    EXCEPTION WHEN NO_DATA_FOUND THEN
      RAISE_APPLICATION_ERROR(e_credito_inexistente, 'El crédito ' || p_id_credito || ' no existe.');
    END;

    comprobar_pago(v_cr, p_monto, CAST(v_fecha AS DATE), p_referencia);

    -- Prelación: mora, interés y capital, cuota por cuota desde la más antigua
    FOR c IN (SELECT * FROM tb_cuota
               WHERE id_credito = p_id_credito AND estado <> 'PAGADA'
               ORDER BY numero
               FOR UPDATE) LOOP
      EXIT WHEN v_resto <= 0;

      v_mora := mora_pendiente(c.capital - c.capital_pagado, v_cr.tasa_nominal, c.fecha_vencimiento, c.mora_generada,
                               c.mora_pagada, c.mora_hasta, v_dia);
      v_a_mora := LEAST(v_resto, v_mora);                         v_resto := v_resto - v_a_mora;
      v_a_int  := LEAST(v_resto, c.interes - c.interes_pagado);   v_resto := v_resto - v_a_int;
      v_a_cap  := LEAST(v_resto, c.capital - c.capital_pagado);   v_resto := v_resto - v_a_cap;
      -- Si baja el capital de una cuota vencida se fija lo devengado hasta hoy: desde aquí corre sobre el que quede. Sin
      -- abono a capital no se fija nada, para no redondear la mora de cada día por separado.
      IF c.fecha_vencimiento < v_dia AND v_a_cap > 0 THEN
        UPDATE tb_cuota
           SET mora_generada = c.mora_pagada + v_mora,
               mora_hasta = GREATEST(NVL(mora_hasta, v_dia), v_dia)
         WHERE id_cuota = c.id_cuota;
      END IF;

      UPDATE tb_cuota
         SET mora_pagada    = mora_pagada + v_a_mora,
             interes_pagado = interes_pagado + v_a_int,
             capital_pagado = capital_pagado + v_a_cap,
             estado = CASE
                        WHEN capital_pagado + v_a_cap >= capital AND interes_pagado + v_a_int >= interes AND v_a_mora >= v_mora THEN 'PAGADA'
                        WHEN fecha_vencimiento < TRUNC(CAST(v_fecha AS DATE)) THEN 'VENCIDA'
                        ELSE 'PARCIAL'
                      END,
             fecha_pago = CASE
                            WHEN capital_pagado + v_a_cap >= capital AND interes_pagado + v_a_int >= interes AND v_a_mora >= v_mora THEN CAST(v_fecha AS DATE)
                            ELSE fecha_pago
                          END
       WHERE id_cuota = c.id_cuota;

      v_cap_tot  := v_cap_tot + v_a_cap;
      v_int_tot  := v_int_tot + v_a_int;
      v_mora_tot := v_mora_tot + v_a_mora;
    END LOOP;

    INSERT INTO tb_pago (id_credito, fecha_pago, monto, canal, referencia, aplicado_capital, aplicado_interes, aplicado_mora, registrado_por)
    VALUES (p_id_credito, v_fecha, p_monto, p_canal, p_referencia, v_cap_tot, v_int_tot, v_mora_tot, p_actor)
    RETURNING id_pago INTO o_id_pago;

    UPDATE tb_credito
       SET saldo_capital = GREATEST(0, saldo_capital - v_cap_tot),
           estado        = CASE WHEN saldo_capital - v_cap_tot <= 0.004 THEN 'CANCELADO' ELSE estado END,
           dias_mora     = CASE WHEN saldo_capital - v_cap_tot <= 0.004 THEN 0 ELSE dias_mora END
     WHERE id_credito = p_id_credito
     RETURNING saldo_capital INTO v_saldo;

    -- Quien se pone al día deja de figurar en mora sin esperar al monitoreo diario
    IF v_saldo > 0.004 THEN
      actualizar_mora(p_id_credito, v_dia, v_dias);
    END IF;
  END registrar_pago;

  -- -------------------------------------------------------------------
  PROCEDURE alerta (p_id_credito NUMBER, p_tipo VARCHAR2, p_sev VARCHAR2, p_desc VARCHAR2, p_fecha DATE) IS
    v_existe NUMBER;
  BEGIN
    SELECT COUNT(*) INTO v_existe FROM tb_alerta_cartera
     WHERE id_credito = p_id_credito AND tipo = p_tipo AND atendida = 'N';
    IF v_existe = 0 THEN
      INSERT INTO tb_alerta_cartera (id_credito, tipo, severidad, descripcion, fecha)
      VALUES (p_id_credito, p_tipo, p_sev, p_desc, CAST(p_fecha AS TIMESTAMP) + INTERVAL '7' HOUR);
    END IF;
  END alerta;

  -- -------------------------------------------------------------------
  --  6.1 Monitoreo: mora, categoría, score de comportamiento y alertas
  -- -------------------------------------------------------------------
  PROCEDURE actualizar_cartera (p_fecha IN DATE DEFAULT NULL) IS
    v_fecha   DATE := NVL(TRUNC(p_fecha), hoy);
    v_dias    NUMBER;
    v_atrasos NUMBER;
    v_score   NUMBER;
    v_prox    DATE;
    v_estado  tb_credito.estado%TYPE;
  BEGIN
    -- Crédito por crédito y en orden estable, bloqueando primero el crédito y después sus cuotas, igual que un pago
    FOR c IN (SELECT id_credito FROM tb_credito WHERE estado <> 'CANCELADO' ORDER BY id_credito) LOOP
      SELECT estado INTO v_estado FROM tb_credito WHERE id_credito = c.id_credito FOR UPDATE;
      CONTINUE WHEN v_estado = 'CANCELADO';           -- se canceló mientras se procesaban los anteriores

      actualizar_mora(c.id_credito, v_fecha, v_dias);

      SELECT COUNT(*) INTO v_atrasos
        FROM tb_cuota WHERE id_credito = c.id_credito AND estado = 'PAGADA' AND fecha_pago > fecha_vencimiento + 5;

      v_score := GREATEST(150, LEAST(950, 900 - v_dias * 6 - v_atrasos * 25));

      UPDATE tb_credito SET score_comportamiento = v_score WHERE id_credito = c.id_credito;

      IF v_dias BETWEEN 1 AND 30 THEN
        alerta(c.id_credito, 'MORA_TEMPRANA', 'MEDIA', 'Cuota vencida hace ' || v_dias || ' días.', v_fecha);
      ELSIF v_dias > c_mora_critica_dias THEN
        alerta(c.id_credito, 'MORA_CRITICA', 'ALTA', 'Mora crítica de ' || v_dias || ' días: notificación en domicilio y cobranza judicial (CU-6.2).', v_fecha);
      ELSIF v_dias > 30 THEN
        alerta(c.id_credito, 'MORA_ALTA', 'ALTA', 'Mora de ' || v_dias || ' días; categoría ' || categoria_por_mora(v_dias) || '.', v_fecha);
      ELSE
        SELECT MIN(fecha_vencimiento) INTO v_prox FROM tb_cuota
         WHERE id_credito = c.id_credito AND estado IN ('PENDIENTE','PARCIAL');
        IF v_prox IS NOT NULL AND v_prox - v_fecha BETWEEN 0 AND 5 THEN
          alerta(c.id_credito, 'VENCIMIENTO_PROXIMO', 'BAJA', 'La próxima cuota vence el ' || TO_CHAR(v_prox, 'DD/MM/YYYY') || '.', v_fecha);
        END IF;
      END IF;

      IF v_score < 600 THEN
        alerta(c.id_credito, 'DETERIORO_SCORE', 'ALTA', 'El score de comportamiento bajó a ' || v_score || '.', v_fecha);
      END IF;
    END LOOP;
  END actualizar_cartera;

  -- -------------------------------------------------------------------
  --  6.3 Provisiones: pérdida esperada = PD x LGD x EAD
  -- -------------------------------------------------------------------
  PROCEDURE calcular_provisiones (p_periodo IN VARCHAR2 DEFAULT NULL) IS
    v_periodo VARCHAR2(7) := NVL(p_periodo, TO_CHAR(hoy, 'YYYY-MM'));
  BEGIN
    DELETE FROM tb_provision WHERE periodo = v_periodo;

    INSERT INTO tb_provision (periodo, id_credito, categoria, pd, lgd, ead)
    SELECT v_periodo,
           c.id_credito,
           c.categoria_riesgo,
           CASE c.categoria_riesgo WHEN 'A' THEN 0.02 WHEN 'B' THEN 0.08 WHEN 'C' THEN 0.25 WHEN 'D' THEN 0.60 ELSE 1 END,
           CASE cc.tipo_garantia
             WHEN 'HIPOTECARIA'      THEN 0.20
             WHEN 'PRENDARIA'        THEN 0.30
             WHEN 'AHORRO_ENCAJE'    THEN 0.35
             WHEN 'GARANTE_PERSONAL' THEN 0.45
             ELSE 0.60
           END,
           c.saldo_capital + NVL((SELECT SUM(q.interes - q.interes_pagado)
                                    FROM tb_cuota q
                                   WHERE q.id_credito = c.id_credito AND q.estado = 'VENCIDA'), 0)
      FROM tb_credito c
      LEFT JOIN tb_condicion_credito cc ON cc.id_solicitud = c.id_solicitud
     WHERE c.estado <> 'CANCELADO';
  END calcular_provisiones;

  -- -------------------------------------------------------------------
  PROCEDURE generar_reporte_diario (p_fecha IN DATE, p_periodo IN VARCHAR2 DEFAULT NULL) IS
    v_dia       DATE := TRUNC(p_fecha);
    v_periodo   VARCHAR2(7) := NVL(p_periodo, TO_CHAR(p_fecha, 'YYYY-MM'));
    v_contenido CLOB;
  BEGIN
    SELECT JSON_OBJECT(
             'fecha' VALUE TO_CHAR(v_dia, 'YYYY-MM-DD'),
             'periodo' VALUE v_periodo,
             -- Cartera al momento del cierre
             'cartera' VALUE (
               SELECT JSON_OBJECT('creditos' VALUE COUNT(*), 'saldoCapital' VALUE NVL(SUM(saldo_capital), 0),
                                  'enMora' VALUE COUNT(CASE WHEN dias_mora > 0 THEN 1 END),
                                  'saldoEnMora' VALUE NVL(SUM(CASE WHEN dias_mora > 0 THEN saldo_capital END), 0),
                                  'moraCritica' VALUE COUNT(CASE WHEN dias_mora > c_mora_critica_dias THEN 1 END),
                                  'enCobroJudicial' VALUE COUNT(CASE WHEN estado = 'JUDICIAL' THEN 1 END) RETURNING CLOB)
                 FROM tb_credito WHERE estado <> 'CANCELADO') FORMAT JSON,
             -- Gestión del día: cobranza, alertas, recaudo y renovaciones (novación, refinanciamiento, reestructuración)
             'gestion' VALUE (
               SELECT JSON_OBJECT(
                        'asignadas' VALUE (SELECT COUNT(*) FROM tb_gestion_cobranza WHERE fecha_asignacion >= v_dia AND fecha_asignacion < v_dia + 1),
                        'ejecutadas' VALUE (SELECT COUNT(*) FROM tb_gestion_cobranza WHERE estado = 'EJECUTADA' AND fecha >= v_dia AND fecha < v_dia + 1),
                        'visitas' VALUE (SELECT COUNT(*) FROM tb_gestion_cobranza WHERE estado = 'EJECUTADA' AND accion IN ('VISITA','NOTIFICACION')
                                            AND fecha >= v_dia AND fecha < v_dia + 1),
                        'compromisos' VALUE (SELECT COUNT(*) FROM tb_gestion_cobranza WHERE resultado = 'PROMESA_PAGO' AND fecha >= v_dia AND fecha < v_dia + 1),
                        'alertasNuevas' VALUE (SELECT COUNT(*) FROM tb_alerta_cartera WHERE fecha >= v_dia AND fecha < v_dia + 1),
                        'alertasAbiertas' VALUE (SELECT COUNT(*) FROM tb_alerta_cartera WHERE atendida = 'N'),
                        'pagos' VALUE (SELECT COUNT(*) FROM tb_pago WHERE fecha_pago >= v_dia AND fecha_pago < v_dia + 1),
                        'recaudado' VALUE (SELECT NVL(SUM(monto), 0) FROM tb_pago WHERE fecha_pago >= v_dia AND fecha_pago < v_dia + 1),
                        'renovaciones' VALUE (SELECT COUNT(*) FROM tb_credito WHERE tipo_operacion <> 'NUEVA' AND fecha_desembolso >= v_dia AND fecha_desembolso < v_dia + 1)
                        RETURNING CLOB)
                 FROM dual) FORMAT JSON,
             -- Pérdida esperada = PD × LGD × EAD del período (tb_provision)
             'perdidaEsperada' VALUE (
               SELECT JSON_OBJECT('creditos' VALUE COUNT(*), 'ead' VALUE NVL(SUM(ead), 0), 'total' VALUE NVL(SUM(perdida_esperada), 0) RETURNING CLOB)
                 FROM tb_provision WHERE periodo = v_periodo) FORMAT JSON,
             'categorias' VALUE NVL((
               SELECT JSON_ARRAYAGG(JSON_OBJECT('categoria' VALUE categoria, 'creditos' VALUE creditos, 'ead' VALUE ead,
                                                'pdPromedio' VALUE pd_promedio, 'lgdPromedio' VALUE lgd_promedio,
                                                'perdidaEsperada' VALUE perdida_esperada) ORDER BY categoria RETURNING CLOB)
                 FROM (SELECT categoria, COUNT(*) AS creditos, SUM(ead) AS ead, ROUND(AVG(pd), 4) AS pd_promedio,
                              ROUND(AVG(lgd), 4) AS lgd_promedio, SUM(perdida_esperada) AS perdida_esperada
                         FROM tb_provision WHERE periodo = v_periodo GROUP BY categoria)), TO_CLOB('[]')) FORMAT JSON
             RETURNING CLOB)
      INTO v_contenido FROM dual;

    MERGE INTO rep_diario r USING (SELECT v_dia AS fecha FROM dual) d ON (r.fecha = d.fecha)
     WHEN MATCHED THEN UPDATE SET r.periodo = v_periodo, r.contenido = v_contenido, r.generado = SYS_EXTRACT_UTC(SYSTIMESTAMP)
     WHEN NOT MATCHED THEN INSERT (fecha, periodo, contenido) VALUES (d.fecha, v_periodo, v_contenido);
  END generar_reporte_diario;

END pkg_credito;
/

SHOW ERRORS PACKAGE BODY pkg_credito
