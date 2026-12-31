-- Reglas de PKG_CREDITO para el dinero pedido al core (INT_OPERACION_CORE): el neto acreditado es el que se registra, y lo
-- debitado siempre se puede registrar. Solo Oracle con datos sintéticos desechables; termina en ROLLBACK.
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  v_hoy     DATE := TRUNC(CAST(LOCALTIMESTAMP AS DATE));
  v_origen  NUMBER;   -- crédito vigente que se nova
  v_otro    NUMBER;   -- crédito vigente que se paga
  v_sol     NUMBER;
  v_sol2    NUMBER;
  v_neto    NUMBER;
  v_tasa    NUMBER;
  v_monto   NUMBER;
  v_ayer    NUMBER;
  v_credito NUMBER;
  v_pago    NUMBER;
  v_total   NUMBER;
  v_saldo   NUMBER;
  v_estado  VARCHAR2(20);
  n         NUMBER;

  PROCEDURE exige (ok BOOLEAN, mensaje VARCHAR2) IS
  BEGIN
    IF ok IS NULL OR NOT ok THEN RAISE_APPLICATION_ERROR(-20913, 'Operaciones con el core: ' || mensaje); END IF;
    DBMS_OUTPUT.PUT_LINE('OK ' || mensaje);
  END;

  -- Código del error que levanta un bloque; 0 si no falla
  FUNCTION codigo (p_bloque VARCHAR2) RETURN NUMBER IS
  BEGIN
    EXECUTE IMMEDIATE 'DECLARE x NUMBER; t NUMBER; BEGIN ' || p_bloque || ' END;';
    RETURN 0;
  EXCEPTION WHEN OTHERS THEN RETURN SQLCODE;
  END;

  FUNCTION neto (p_sol NUMBER, p_fecha DATE) RETURN VARCHAR2 IS
  BEGIN
    RETURN 'pkg_credito.calcular_neto(' || p_sol || ', DATE ''' || TO_CHAR(p_fecha, 'YYYY-MM-DD') || ''', ''S'', x, t);';
  END;

  PROCEDURE novacion (p_sol NUMBER, p_origen NUMBER) IS
  BEGIN
    UPDATE tb_solicitud_credito SET estado = 'APROBADA', tipo_operacion = 'NOVACION', id_credito_origen = p_origen WHERE id_solicitud = p_sol;
    UPDATE tb_condicion_credito SET aceptada_socio = 'S', contrato_firmado = 'S', pagare_firmado = 'S', garantias_constituidas = 'S',
           monto_esperado = NULL, monto_aprobado = 500000
     WHERE id_solicitud = p_sol;
  END;

  FUNCTION numero (p NUMBER) RETURN VARCHAR2 IS
  BEGIN
    RETURN TO_CHAR(p, 'FM9999999990.00', 'NLS_NUMERIC_CHARACTERS=''.,''');
  END;
BEGIN
  -- Origen con una cuota vencida: su mora crece cada día, así que el neto de ayer y el de hoy son distintos
  SELECT MAX(c.id_credito) INTO v_origen FROM tb_credito c
   WHERE c.estado <> 'CANCELADO'
     AND EXISTS (SELECT 1 FROM tb_cuota q WHERE q.id_credito = c.id_credito AND q.estado <> 'PAGADA'
                    AND q.fecha_vencimiento < v_hoy - 5 AND q.capital - q.capital_pagado > 50);
  SELECT MAX(id_credito) INTO v_otro FROM tb_credito WHERE estado = 'VIGENTE' AND saldo_capital > 100 AND id_credito <> v_origen;
  SELECT MIN(s.id_solicitud), MAX(s.id_solicitud) INTO v_sol, v_sol2
    FROM tb_solicitud_credito s JOIN tb_condicion_credito c ON c.id_solicitud = s.id_solicitud
   WHERE NOT EXISTS (SELECT 1 FROM tb_credito k WHERE k.id_solicitud = s.id_solicitud);
  exige(v_origen IS NOT NULL AND v_otro IS NOT NULL AND v_sol < v_sol2, 'datos de prueba disponibles');
  novacion(v_sol, v_origen);

  -- Un pago pedido al core impide calcular el neto de la novación
  INSERT INTO int_operacion_core (clave_idempotencia, tipo, id_credito, cuenta, monto, actor)
  VALUES ('DEB-APP-PRUEBA', 'DEBITO', v_origen, '1', 10, 'prueba');
  exige(codigo(neto(v_sol, v_hoy)) = -20021, 'con un pago por confirmar en el origen no se inicia la novación');
  UPDATE int_operacion_core SET estado = 'RECHAZADA' WHERE clave_idempotencia = 'DEB-APP-PRUEBA';

  pkg_credito.calcular_neto(v_sol, v_hoy - 1, 'S', v_ayer, v_tasa);
  pkg_credito.calcular_neto(v_sol, v_hoy, 'S', v_neto, v_tasa);
  exige(v_ayer > v_neto, 'el neto depende del día en que se calcula');
  SELECT estado INTO v_estado FROM tb_solicitud_credito WHERE id_solicitud = v_sol;
  exige(v_estado = 'APROBADA', 'calcular el neto no cambia la solicitud');

  -- El dinero se pidió ayer
  UPDATE tb_solicitud_credito SET estado = 'ACREDITANDO' WHERE id_solicitud = v_sol;
  exige(codigo('pkg_credito.desembolsar(' || v_sol || ', ''123456789'', ''prueba'', x, NULL, ''S'', ' || numero(v_ayer) || ');') = -20021,
        'sin la acreditación pedida al core no se registra');
  -- Se pidió con una tasa que ya no es la vigente
  v_tasa := NVL(v_tasa, 0) + 0.0125;
  SELECT v_ayer + ROUND(monto_aprobado * (v_tasa - 0.0125), 2) - ROUND(monto_aprobado * v_tasa, 2) INTO v_ayer
    FROM tb_condicion_credito WHERE id_solicitud = v_sol;
  INSERT INTO int_operacion_core (clave_idempotencia, tipo, id_solicitud, cuenta, monto, tasa_desgravamen, actor)
  VALUES ('ACR-SOL-PRUEBA', 'ACREDITACION', v_sol, '123456789', v_ayer, v_tasa, 'prueba');
  exige(codigo('UPDATE tb_solicitud_credito SET estado = ''APROBADA'', tipo_operacion = ''NOVACION'', id_credito_origen = ' || v_origen ||
               ' WHERE id_solicitud = ' || v_sol2 || ';') = -1, 'otra solicitud no puede cancelar el mismo origen a la vez');
  exige(codigo('pkg_credito.registrar_pago(' || v_origen || ', 1, ''VENTANILLA'', ''X'', ''prueba'', x);') = -20021,
        'el origen no admite pagos mientras se acredita');
  exige(codigo('pkg_credito.desembolsar(' || v_sol || ', ''123456789'', ''prueba'', x, NULL, ''S'');') = -20021,
        'en ACREDITANDO se exige el monto acreditado');
  exige(codigo('pkg_credito.desembolsar(' || v_sol || ', ''123456789'', ''prueba'', x, NULL, ''S'', ' || numero(v_ayer) || ');') = -20010,
        'un neto distinto del acreditado no se registra');
  pkg_credito.desembolsar(v_sol, '123456789', 'prueba', v_credito, NULL, 'S', v_ayer, v_hoy - 1);
  SELECT estado INTO v_estado FROM tb_solicitud_credito WHERE id_solicitud = v_sol;
  exige(v_estado = 'DESEMBOLSADA' AND v_credito IS NOT NULL, 'al día siguiente se registra con el neto que se acreditó');
  SELECT monto_esperado INTO n FROM tb_condicion_credito WHERE id_solicitud = v_sol;
  exige(n = v_ayer, 'queda registrado el monto acreditado');
  SELECT k.valor_desgravamen, c.monto_aprobado INTO n, v_monto FROM tb_credito k JOIN tb_condicion_credito c ON c.id_solicitud = k.id_solicitud
   WHERE k.id_credito = v_credito;
  exige(n = ROUND(v_monto * v_tasa, 2), 'el desgravamen usa la tasa con que se pidió la acreditación, aunque haya cambiado');
  novacion(v_sol2, v_origen);
  exige(codigo(neto(v_sol2, v_hoy)) = -20021, 'un origen ya cancelado no se vuelve a novar');

  -- Lo debitado en el core queda reservado: otro pago no puede impedir que se registre
  v_total := pkg_credito.total_adeudado(v_otro, v_hoy);
  INSERT INTO int_operacion_core (clave_idempotencia, tipo, id_credito, cuenta, monto, estado, actor)
  VALUES ('DEB-APP-RESERVA', 'DEBITO', v_otro, '1', 20, 'POR_CONFIRMAR', 'prueba');
  exige(codigo('pkg_credito.validar_pago(' || v_otro || ', ' || numero(v_total) || ', ''APP-OTRO'');') = -20010, 'otro pago no usa lo reservado');
  exige(codigo('pkg_credito.validar_pago(' || v_otro || ', 20, ''APP-RESERVA'');') = 0, 'el pago reservado sí se puede registrar');
  pkg_credito.registrar_pago(v_otro, v_total - 20, 'VENTANILLA', 'VEN-PRUEBA', 'prueba', v_pago);
  pkg_credito.registrar_pago(v_otro, 20, 'MOVIL', 'APP-RESERVA', 'prueba', v_pago);
  SELECT estado, saldo_capital INTO v_estado, v_saldo FROM tb_credito WHERE id_credito = v_otro;
  exige(v_estado = 'CANCELADO' AND v_saldo = 0, 'los dos pagos entran y el crédito queda cancelado');
  exige(codigo('pkg_credito.validar_pago(' || v_otro || ', 1, ''APP-X'');') = -20011, 'un crédito cancelado no admite pagos');
  exige(codigo('pkg_credito.validar_pago(-1, 1, ''APP-X'');') = -20001, 'un crédito inexistente no admite pagos');
END;
/
ROLLBACK;
PROMPT Operaciones con el core: OK
