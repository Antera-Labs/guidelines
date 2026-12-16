# Nanocrédito digital: scoring, cupos escalonados y pricing RAROC (v2)

Fuente: Módulo de Scoring Nanocrédito Digital v2 de la COAC Padre Julián Lorente. Originación 100 % digital para socios nuevos, de 50 a 520 dólares y de 1 a 6 meses, con enfoque de inclusión.

## Filtros duros del nanocrédito
Pasan al scoring solo las solicitudes que cumplen los cinco filtros: monto entre 50 y 520 dólares y plazo de 1 a 6 meses; edad de 21 a 70 años; buró limpio, con mora vigente de hasta 30 días y sin cartera castigada ni demanda activa; identidad validada contra el Registro Civil; y capacidad, con cuota de hasta 25 % del ingreso neto y carga financiera total (cuotas del buró más la nueva) de hasta 60 %.

## Puntaje del nanocrédito
Con historial, el puntaje va de 0 a 100. Buró externo hasta 40 puntos: PD de hasta 4 % 40 puntos, hasta 8 % 30, hasta 14 % 18 y más de 14 % 10, con 5 puntos menos si hubo más de 3 consultas en 30 días. Capacidad hasta 30: cuota sobre ingreso de hasta 12 % 30 puntos, hasta 18 % 22, hasta 25 % 12. Estabilidad hasta 20: dependiente formal 20 con un año o más (14 con menos), microempresario 16 con dos años o más (12 con menos), informal 12 con dos años o más (8 con menos). Arraigo e inclusión hasta 10: 5 por identidad y contacto validados y 5 por prioridad de mujer cabeza de hogar. El corte mínimo es 58 puntos.

## Cupos escalonados
Nivel Oro (85 a 100 puntos): hasta 520 dólares y 6 meses. Nivel Plata (72 a 84): hasta 300 dólares y 4 meses. Nivel Bronce (58 a 71): hasta 150 dólares y 3 meses. Bajo 58 puntos se rechaza. El cupo final es el menor entre el del nivel y el que soporta el flujo (valor presente de una cuota de 18 % del ingreso en Oro y de 20 % en los demás niveles). Si el plazo del nivel acorta el pedido y la cuota ya no cabe en el 25 % del ingreso o en el 60 % de carga total, el monto baja hasta que quepa. Si el cupo final es menor a 50 dólares se rechaza por capacidad; si la solicitud excede el cupo o el plazo del nivel se emite una contraoferta automática.

Sin historial (ADR 0008) solo hay puntaje parcial sobre 60. Quedan sin determinar el nivel, la PD, el score, la categoría y la TNA óptima. Si supera los filtros, el caso requiere verificación. El mayor valor presente por flujo entre los niveles limita el capital sin asignar nivel ni cupo automático. El comité y el analista deben respetarlo también al modificar la oferta.

## Pricing RAROC del nanocrédito
La tasa óptima del nanocrédito suma el costo de fondeo (6,5 %), el gasto operativo digital (4,2 %), la pérdida esperada y el margen RAROC (2,5 %). Con ambas fuentes, según el SAD v2.1.0 (§4.3 y §4.4), la PD maestra combina 60 % de la PD interna, que es la PD del nivel (Oro 3,2 %, Plata 6,5 %, Bronce 11 %), y 40 % de la PD del buró; el módulo v2 original usaba 50 % y 50 %, y prevalece el SAD. Los niveles, montos, plazos y tasas son parámetros del Producto 25 en Oracle; la LGD es quirografaria: 65 % para dependientes formales y 75 % para los demás. La tasa aplicable es el techo de consumo (15,60 % TNA) para dependientes formales y el de microcrédito (25,12 % TNA) para los demás perfiles.

## Backtesting de cosechas
Cada nivel se valida con cosechas maduras: número de operaciones, monto, PD estimada promedio frente a mora real, pérdida esperada frente a pérdida real (ratio A/E) y el efecto del enfoque de mujer cabeza de hogar. El modelo está bien calibrado si el ratio A/E es de hasta 1,10 y la mora crece de Oro a Bronce; con ratio sobre 1,15 hay que recalibrar el corte de puntaje o la LGD.
