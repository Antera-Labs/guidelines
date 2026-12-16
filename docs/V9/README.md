# SAD v2.2.0 (propuesta)

`SAD_Padre_Julian_Lorente_v2.2.0.docx` es una **propuesta pendiente de aprobación**. El SAD oficial sigue siendo el v2.1.0. Los cambios, uno por uno, están en [31-matriz-cambios-SAD-v2.2.0.csv](../../dev/pjl-credito/docs/compliance/31-matriz-cambios-SAD-v2.2.0.csv).

- `diagramas/`: fuentes PlantUML (`.puml`) y SVG de casos de uso.
- `img/`: las mismas figuras en PNG, como van en el Word.

## Volver a generarlo

Herramientas, en Debian 13 (o en un contenedor con esa imagen):

```bash
apt-get install -y plantuml graphviz librsvg2-bin python3-docx python3-lxml fonts-liberation fonts-dejavu
```

Desde `dev/pjl-credito`:

```bash
python3 scripts/generar_diagramas_sad.py            # clases y tablas, leídas del código; falla si una referencia no existe
python3 -I scripts/generar_figuras_cu.py            # figuras 4.0, 4.1 y 4.3
(cd ../../docs/V9/diagramas && PLANTUML_LIMIT_SIZE=16384 plantuml -tpng -charset UTF-8 -o ../img ./*.puml)
python3 scripts/generar_sad_v2_2_0.py --original <SAD v2.1.0.docx> --figuras ../../docs/V9/img --salida ../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx
python3 -I tests/documentacion/verificar_sad_word.py --nuevo ../../docs/V9/SAD_Padre_Julian_Lorente_v2.2.0.docx --original <SAD v2.1.0.docx>
```

Si cambia un SVG, conviértelo antes: `rsvg-convert -o img/<nombre>.png diagramas/<nombre>.svg`, desde `docs/V9`. Al abrir el Word, actualiza los campos (Ctrl+A, F9) para refrescar el índice. El original no se modifica nunca.
