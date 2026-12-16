# Metodología KISS de scoring, 5 C's y pricing RAROC (GLM v15.0)

Fuente: Módulo de Scoring, Pricing RAROC v15.0 (KISS, base TNA) de la COAC Padre Julián Lorente. Aplica a los segmentos de consumo y microcrédito.

## Capacidad de pago y piso INEC
El ingreso líquido disponible es el ingreso neto consolidado menos el gasto familiar efectivo, los egresos estacionales y las cuotas vigentes que no se consolidan. El gasto familiar efectivo es el mayor entre el gasto declarado y el piso de la canasta familiar vital del INEC (558,50 dólares para un hogar de 4 miembros, escalado con factores 0,40; 0,65; 0,85; 1,00; 1,15 y 1,30 para hogares de 1 a 6 o más miembros). La cuota máxima permisible es el 60 % del ingreso líquido en consumo y el 50 % en microcrédito: una cuota mayor niega la operación por capacidad.

## Solvencia y endeudamiento proyectado
El endeudamiento proyectado es el pasivo proyectado (pasivo actual más el monto solicitado menos las deudas que se consolidan) sobre el activo proyectado (activo actual más el monto, si el crédito fortalece activos). El límite es 70 %: un endeudamiento proyectado mayor niega la operación por política financiera.

## Índice técnico de las 5 C's
Carácter (25 %): 80 puntos por la PD del buró externo (cero puntos con PD de 20 % o más) y 4 puntos por cada operación previa cancelada en la cooperativa, hasta 5. Capacidad (30 %): 100 puntos con cuota de hasta 30 % del ingreso líquido, decrece hasta 60 puntos en el techo y es cero si supera el techo. Capital (20 %): 100 puntos con endeudamiento bajo, cero sobre 70 %. Colateral (15 %): cobertura de la garantía sobre el monto más la prelación A11 a A17. Condiciones (10 %): antigüedad efectiva hasta 5 años y estabilidad del perfil laboral. El índice mínimo es 65 puntos: perfil A solvente desde 75, perfil B viable desde 65, perfil C débil bajo 65.

## Modelo logístico interno y PD maestra
La PD interna sale del modelo logístico calibrado por segmento (intercepto con mora de 5,62 %) con ingresos, deuda actual, plazo, edad, antigüedad efectiva, estado civil, perfil laboral, garantía, operaciones previas canceladas y diversificación de ingresos. Con ambas fuentes, la PD maestra combina 60 % de la PD interna y 40 % de la PD del buró externo. El punto de corte es el apetito de riesgo institucional (meta de mora de 4 %) multiplicado por 1,625 en consumo y por 1,95 en microcrédito. Una PD maestra dentro del corte está dentro del apetito; hasta 2 puntos sobre el corte queda condicionada a exigir garantía o reducir el plazo; más arriba excede el apetito estadístico y solo se puede compensar con pricing.

## Severidad de pérdida según la garantía
La severidad de pérdida (LGD) depende de la prelación de la garantía: sin garantía 55 %, garante personal A11 45 %, prendaria A12 35 %, hipotecaria A13 y fondo de garantía A16 20 %, póliza o depósito A17 10 %. Con póliza A17 que cubre el monto con un margen de 10 % (monto hasta el 90 % del depósito) la operación es autoliquidable back-to-back y su LGD es cero.

## Pricing RAROC en tasa nominal anual
La tasa nominal óptima técnica es la suma del costo de fondeo (6,5 %), el gasto operativo (3,8 %), la pérdida esperada (PD maestra por LGD) y el margen objetivo RAROC (1,5 %). Si la tasa óptima supera el techo legal del segmento hay que exigir garantía para bajar la LGD. Si la tasa pactada no cubre la tasa óptima, la operación requiere ajuste de tasa. La tabla regulatoria convierte la TEA máxima de la Junta en TNA con TNA = 12 × ((1 + TEA)^(1/12) − 1): consumo 16,77 % TEA, microcrédito minorista 25,50 %, acumulación simple 22,50 % y acumulación ampliada 20,50 %.

## Veredicto maestro
Se niega por política la operación que no cumple la capacidad de pago o el endeudamiento proyectado. Con historial, la garantía autoliquidable back-to-back permite aprobar aun sin capacidad. Sin historial la PD maestra es la interna, los filtros obligatorios siguen rechazando incluso con póliza y solo quien los supera pasa a verificación manual (ADR 0008). Dentro del apetito, con 5 C's de 65 puntos o más y tasa que cubre la óptima, la fábrica de crédito aprueba de forma autónoma; si la tasa no cubre la óptima, la aprobación queda condicionada a ajuste de tasa por gerencia. Fuera del apetito, con 5 C's de 65 o más y tasa suficiente, es viable por compensación de pricing y se escala a gerencia o comité; con 5 C's bajo 65 y tasa suficiente va al comité para reforzar garantía. Fuera del apetito y con tasa insuficiente se rechaza: el riesgo excede el apetito sin compensación de pricing.

## Oferta proactiva y alternativas
Cuando la cuota excede la máxima permisible se ofrece el monto máximo al plazo pedido (valor presente de la cuota máxima, truncado a centenas) o el plazo mínimo viable para el monto pedido, hasta el plazo tope comercial de 72 meses.
