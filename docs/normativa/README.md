# Normativa de ejemplo para la base de conocimiento (BORRADOR)

Estos archivos son **resúmenes orientativos** de la normativa que más consultan los rectores. Sirven para probar la
importación y el RAG, pero **no se deben cargar en producción hasta que un abogado los revise**: pueden tener errores,
estar incompletos o desactualizados, y no sustituyen el texto oficial.

## Cómo cargarlos
1. Entra como administrador a `/admin.html` → *Base de conocimiento* → importar archivo.
2. Sube uno de los `.txt` (o el PDF oficial de la norma, que es lo recomendable) y escribe el título y la fuente.
3. Cada archivo se trocea en fragmentos de ~1.200 caracteres y la búsqueda es léxica (BM25).

## Recomendación
Lo ideal es importar los **PDF oficiales** (Gestor Normativo de la Función Pública o Secretaría del Senado) en lugar de
estos resúmenes, y usar estos solo como guía de qué normas cargar. Cuando el abogado los apruebe, quita la primera línea
de advertencia de cada archivo.