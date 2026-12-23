# SAD v11 (2.2.0, propuesta)

`SAD_Padre_Julian_Lorente_v11.docx` declara la versión **2.2.0 (Propuesta)**, pendiente de aprobación. Según el propio documento, la versión oficial vigente es la 2.1.0.

- `img/`: las 31 figuras del Word, nombradas con su número de figura.
- [CONTRADICCIONES.md](CONTRADICCIONES.md): puntos en los que este SAD se contradice, con una propuesta de corrección para la v12.
- `wiki/`: scripts que pasan el Word a la wiki y comprueban que ambos coincidan. Solo necesitan Python 3.9 o posterior.

[DAS.md](../DAS.md) sigue en la versión 1.6.0 y no recoge los cambios de este Word.

## Actualizar la wiki

La wiki es otro repositorio: `https://github.com/Antera-Labs/guidelines.wiki.git`. Desde `docs/V11`, con ese repositorio clonado junto a este:

```bash
python -I wiki/extraer_sad.py SAD_Padre_Julian_Lorente_v11.docx <carpeta temporal> img
python -I wiki/verificar_wiki.py SAD_Padre_Julian_Lorente_v11.docx ../../../guidelines.wiki
```

1. `extraer_sad.py` escribe una página base por sección, con el texto literal, los enlaces entre secciones y las figuras.
2. `verificar_wiki.py` indica qué texto falta o sobra en la wiki y qué enlaces están rotos. Con una versión nueva del Word, su salida es la lista de lo que hay que cambiar.

No copies las páginas base encima de la wiki: se perderían los «Ver también», el contenido de la portada y el formato de código, que se agregaron a mano. Copia solo los apartados que cambiaron.
