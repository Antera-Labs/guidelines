-- Reglas de PKG_CREDITO sobre mora y novación: la mora sigue corriendo tras un abono parcial, pagar lo sugerido deja el
-- crédito al día, la vista y el total usan el mismo cálculo y un origen solo se cancela una vez.
-- Solo Oracle con datos sintéticos desechables; termina en ROLLBACK.
WHENEVER SQLERROR EXIT SQL.SQLCODE
SET SERVEROUTPUT ON
DECLARE
  v_hoy      DATE := TRUNC(CAST(LOCALTIMESTAMP AS DATE));
  v_cred     NUMBER;
  v_judicial NUMBER;
  v_origen   NUMBER;
  v_sol      NUMBER;
  v_sol2     NUMBER;
  v_nuevo    NUMBER;
  v_neto     NUMBER;
  v_pago     NUMBER;
  v_venc     DATE := TRUNC(CAST(LOCALTIMESTAMP AS DATE)) - 40;
  v_tasa     NUMBER;
  v_cuota    tb_cuota%ROWTYPE;
  v_mora     NUMBER;
  v_esperada NUMBER;
  v_total    NUMBER;
  v_vista    NUMBER;
  v_resto    NUMBER;
  v_dias     NUMBER;
  v_estado   VARCHAR2(20);
  v_cat      VARCHAR2(2);
  v_texto    VARCHAR2(4000);
  n          NUMBER;

  PROCEDURE exige (ok BOOLEAN, mensaje VARCHAR2) IS
  BEGIN
    IF ok IS NULL OR NOT ok THEN RAISE_APPLICATION_ERROR(-20914, 'Mora y novación: ' || mensaje); END IF;
    DBMS_OUTPUT.PUT_LINE('OK ' || mensaje);
  END;

  -- Interés de mora: 1,1 veces la tasa nominal, base 360 días
  FUNCTION interes_mora (p_capital NUMBER, p_dias NUMBER) RETURN NUMBER IS
  BEGIN
    RETURN ROUND(p_capital * (v_tasa * 1.1 / 100 / 360) * p_dias, 2);
  END;

  -- Crédito con una sola cuota atrasada, vencida hace 40 días, y el resto por vencer
  PROCEDURE preparar (p_id NUMBER) IS
  BEGIN
    pkg_credito.generar_tabla_amortizacion(p_id);
    UPDATE tb_cuota SET fecha_vencimiento = v_hoy + 30 * numero WHERE id_credito = p_id;
    UPDATE tb_cuota SET fecha_vencimiento = v_venc WHERE id_credito = p_id AND numero = 1;
    UPDATE tb_credito SET saldo_capital = monto, estado = 'VIGENTE', dias_mora = 0, categoria_riesgo = 'A' WHERE id_credito = p_id;
  END;

  PROCEDURE leer_cuota (p_id NUMBER) IS
  BEGIN
    SELECT * INTO v_cuota FROM tb_cuota WHERE id_credito = p_id AND numero = 1;
  END;
BEGIN
  SELECT MIN(id_credito), MAX(id_credito) INTO v_cred, v_judicial FROM tb_credito
   WHERE estado = 'VIGENTE' AND id_credito_origen IS NULL AND plazo_meses >= 6 AND monto >= 500;
  exige(v_cred < v_judicial, 'datos de prueba disponibles');
  preparar(v_cred);
  SELECT tasa_nominal INTO v_tasa FROM tb_credito WHERE id_credito = v_cred;
  leer_cuota(v_cred);

  -- ---------------------------------------------------------------- abono parcial hace 25 días
  pkg_credito.registrar_pago(v_cred, interes_mora(v_cuota.capital, 15) + v_cuota.interes + 5, 'VENTANILLA', 'MORA-1', 'prueba', v_pago,
                             CAST(v_hoy - 25 AS TIMESTAMP));
  leer_cuota(v_cred);
  exige(v_cuota.estado = 'VENCIDA' AND v_cuota.capital_pagado = 5, 'el abono parcial no salda la cuota');
  exige(v_cuota.mora_hasta = v_hoy - 25 AND v_cuota.mora_generada = v_cuota.mora_pagada, 'queda la fecha hasta la que se cobró mora');
  v_esperada := interes_mora(v_cuota.capital - 5, 25);
  v_total := pkg_credito.total_adeudado(v_cred);
  SELECT NVL(SUM(capital - capital_pagado + interes - interes_pagado), 0) INTO v_resto FROM tb_cuota WHERE id_credito = v_cred AND estado <> 'PAGADA';
  exige(v_total - v_resto = v_esperada AND v_esperada > 0, 'la mora sigue corriendo sobre el saldo de capital tras el abono');

  EXECUTE IMMEDIATE 'SELECT mora_pendiente, pendiente FROM v_tabla_amortizacion WHERE id_credito = :1 AND numero = 1'
     INTO v_mora, v_vista USING v_cred;
  exige(v_mora = v_esperada AND v_vista = v_cuota.capital - 5 + v_esperada, 'la tabla muestra la mora y la incluye en lo pendiente');

  -- ---------------------------------------------------------------- abono que cubre capital e interés pero no toda la mora
  pkg_credito.registrar_pago(v_cred, v_vista - 0.01, 'VENTANILLA', 'MORA-2', 'prueba', v_pago);
  leer_cuota(v_cred);
  exige(v_cuota.estado = 'VENCIDA', 'con un centavo pendiente la cuota no queda pagada');
  SELECT dias_mora, estado, categoria_riesgo INTO v_dias, v_estado, v_cat FROM tb_credito WHERE id_credito = v_cred;
  exige(v_dias = 40 AND v_estado = 'VENCIDO' AND v_cat = 'C', 'el pago recalcula días de mora, estado y categoría');

  -- ---------------------------------------------------------------- pagar lo que la tabla sugiere deja el crédito al día
  EXECUTE IMMEDIATE 'SELECT SUM(pendiente) FROM v_tabla_amortizacion WHERE id_credito = :1 AND estado = ''VENCIDA'''
     INTO v_vista USING v_cred;
  pkg_credito.registrar_pago(v_cred, v_vista, 'VENTANILLA', 'MORA-3', 'prueba', v_pago);
  SELECT COUNT(*) INTO n FROM tb_cuota WHERE id_credito = v_cred AND estado = 'VENCIDA';
  SELECT dias_mora, estado, categoria_riesgo INTO v_dias, v_estado, v_cat FROM tb_credito WHERE id_credito = v_cred;
  exige(n = 0 AND v_dias = 0 AND v_estado = 'VIGENTE' AND v_cat = 'A', 'pagar lo sugerido deja el crédito sin cuotas vencidas y al día');

  -- ---------------------------------------------------------------- abonos diarios de un centavo no alteran la mora
  preparar(v_judicial);
  SELECT tasa_nominal INTO v_tasa FROM tb_credito WHERE id_credito = v_judicial;
  leer_cuota(v_judicial);
  FOR d IN REVERSE 1 .. 20 LOOP
    pkg_credito.registrar_pago(v_judicial, 0.01, 'VENTANILLA', 'MORA-C' || d, 'prueba', v_pago, CAST(v_hoy - d AS TIMESTAMP));
  END LOOP;
  EXECUTE IMMEDIATE 'SELECT mora_pendiente FROM v_tabla_amortizacion WHERE id_credito = :1 AND numero = 1' INTO v_mora USING v_judicial;
  exige(v_mora = interes_mora(v_cuota.capital, 40) - 0.20, 'abonar centavos a diario no detiene ni infla la mora');

  -- ---------------------------------------------------------------- abono a capital, luego solo a mora y otra vez a capital
  preparar(v_judicial);
  leer_cuota(v_judicial);
  pkg_credito.registrar_pago(v_judicial, interes_mora(v_cuota.capital, 10) + v_cuota.interes + 5, 'VENTANILLA', 'MORA-D1', 'prueba', v_pago,
                             CAST(v_hoy - 30 AS TIMESTAMP));
  pkg_credito.registrar_pago(v_judicial, 0.01, 'VENTANILLA', 'MORA-D2', 'prueba', v_pago, CAST(v_hoy - 20 AS TIMESTAMP));
  EXECUTE IMMEDIATE 'SELECT mora_pendiente FROM v_tabla_amortizacion WHERE id_credito = :1 AND numero = 1' INTO v_mora USING v_judicial;
  exige(v_mora = interes_mora(v_cuota.capital - 5, 30) - 0.01, 'un pago que solo cubre mora se descuenta aunque antes bajara el capital');
  pkg_credito.registrar_pago(v_judicial, interes_mora(v_cuota.capital - 5, 20) - 0.01 + 5, 'VENTANILLA', 'MORA-D3', 'prueba', v_pago,
                             CAST(v_hoy - 10 AS TIMESTAMP));
  leer_cuota(v_judicial);
  exige(v_cuota.capital_pagado = 10 AND v_cuota.mora_generada = v_cuota.mora_pagada, 'el siguiente abono a capital no cobra dos veces la mora');

  -- ---------------------------------------------------------------- cobranza judicial se conserva
  preparar(v_judicial);
  UPDATE tb_credito SET estado = 'JUDICIAL' WHERE id_credito = v_judicial;
  EXECUTE IMMEDIATE 'SELECT pendiente FROM v_tabla_amortizacion WHERE id_credito = :1 AND numero = 1' INTO v_vista USING v_judicial;
  pkg_credito.registrar_pago(v_judicial, v_vista, 'VENTANILLA', 'MORA-4', 'prueba', v_pago);
  SELECT dias_mora, estado INTO v_dias, v_estado FROM tb_credito WHERE id_credito = v_judicial;
  exige(v_dias = 0 AND v_estado = 'JUDICIAL', 'ponerse al día no saca el crédito de cobranza judicial');

  -- ---------------------------------------------------------------- monitoreo: mismos datos que deja el pago
  pkg_credito.actualizar_cartera;
  SELECT dias_mora, estado INTO v_dias, v_estado FROM tb_credito WHERE id_credito = v_judicial;
  exige(v_dias = 0 AND v_estado = 'JUDICIAL', 'el monitoreo coincide con lo que dejó el pago');

  -- ---------------------------------------------------------------- un origen se cancela una sola vez
  v_origen := v_cred;
  SELECT MIN(s.id_solicitud), MAX(s.id_solicitud) INTO v_sol, v_sol2
    FROM tb_solicitud_credito s JOIN tb_condicion_credito c ON c.id_solicitud = s.id_solicitud
   WHERE NOT EXISTS (SELECT 1 FROM tb_credito k WHERE k.id_solicitud = s.id_solicitud) AND s.id_credito_origen IS NULL;
  exige(v_sol < v_sol2, 'hay dos solicitudes para novar');
  UPDATE tb_solicitud_credito SET estado = 'APROBADA', tipo_operacion = 'NOVACION', id_credito_origen = v_origen WHERE id_solicitud = v_sol;
  UPDATE tb_condicion_credito SET aceptada_socio = 'S', contrato_firmado = 'S', pagare_firmado = 'S', garantias_constituidas = 'S',
         monto_esperado = NULL, monto_aprobado = 500000 WHERE id_solicitud IN (v_sol, v_sol2);
  pkg_credito.desembolsar(v_sol, '123456789', 'prueba', v_nuevo, NULL, 'S');
  -- El índice de solicitudes en curso impide dos a la vez: la segunda llega cuando la primera ya está desembolsada
  UPDATE tb_solicitud_credito SET estado = 'APROBADA', tipo_operacion = 'NOVACION', id_credito_origen = v_origen WHERE id_solicitud = v_sol2;
  BEGIN
    pkg_credito.desembolsar(v_sol2, '123456789', 'prueba', v_nuevo, NULL, 'S');
    exige(FALSE, 'la segunda novación se rechaza');
  EXCEPTION WHEN OTHERS THEN
    exige(SQLCODE = -20021, 'la segunda novación del mismo origen se rechaza como regla de negocio');
  END;
  -- Aunque el origen volviera a figurar vigente, el índice único la detiene con un mensaje claro
  UPDATE tb_credito SET estado = 'VIGENTE' WHERE id_credito = v_origen;
  BEGIN
    pkg_credito.desembolsar(v_sol2, '123456789', 'prueba', v_nuevo, NULL, 'S');
    exige(FALSE, 'un segundo crédito con el mismo origen no se crea');
  EXCEPTION WHEN OTHERS THEN
    v_texto := SQLERRM;
    exige(SQLCODE = -20021 AND INSTR(v_texto, 'origen') > 0, 'un segundo crédito con el mismo origen da un error de negocio claro');
  END;
  SELECT COUNT(*) INTO n FROM tb_credito WHERE id_credito_origen = v_origen;
  exige(n = 1, 'queda un solo crédito nuevo sobre el origen');
END;
/
ROLLBACK;
PROMPT Mora y novación: OK
