# Only The Best Music

Reproductor de música local para Android (**gratis**, **rápido**, **sin internet** y **sin anuncios**), con interfaz limpia inspirada en **Files**.

## Funciones (Versión 1.0)
- **Interfaz rápida y limpia estilo Files:** explora **Audio** y **Carpetas**, con buscador instantáneo, orden **A–Z / Recientes** y tema claro u oscuro (`☾ / ☀`).
- **Marcar y reproducir solo esas** *(como VLC o Windows Media Player)*: toca la casilla **✓** junto a tus canciones (o **Marcar carpeta**) y pulsa **▶ Reproducir marcadas**.
- **Pestaña Marcadas:** revisa tu lista, cambia el orden (**▲ / ▼**), quita canciones o limpia todo.
- **Ecualizador gráfico real:** 5 bandas verticales deslizables, modos rápidos, interruptor **ON/OFF** y **Refuerzo de graves (Bass Boost)**.
- **Renombrar canciones:** toca el ícono **✎** junto a cualquier canción para cambiarle el nombre visual dentro de la app (con orden natural `1, 2, 10` y opción para restaurar el nombre original, sin alterar tus archivos en Files).
- **Canción activa inconfundible:** barra lateral verde, borde resaltado, barras animadas de sonido, etiqueta **● SONANDO**, carpeta destacada y botón **⌖** para volver a la canción que suena.
- **Tiempo en vivo y adelanto con el dedo siempre visibles:** reloj desde el primer segundo hasta el final y barra deslizable tanto en el mini-reproductor (mientras buscas canciones) como en el reproductor grande (con botones **-10s / +10s**).
- **Eliminar y mover archivos entre carpetas (menú `⋮`):** quita canciones solo del reproductor (ocultas, reversible desde **Ocultas**) o elimínalas del teléfono (también de Files), y mueve una o varias canciones marcadas entre carpetas reales o crea carpetas nuevas dentro de `Music/`.
- **Bloque 1 — Formatos y Biblioteca (v2.0):** base de datos SQLite local (`LibraryDb`), vistas **Audio / Álbumes / Artistas / Géneros / Carpetas / SD y USB / Listas / Historial**, búsqueda completa, carátulas incrustadas de álbum, listas de reproducción (**M3U/M3U8 y PLS**, importar y exportar) y **continuar donde iba** al reabrir la app. *(Soporta los formatos nativos de Android: MP3, FLAC, AAC, M4A, OGG, Opus, WAV y MIDI; WMA/APE/WV/AIFF se listan y avisan con claridad que requieren LibVLC si el teléfono no trae códec nativo).*
- **Bloque 2 — Reproducción (v2.1):** velocidad variable (**0.25x a 4x**) manteniendo el tono, **reproducción sin pausas (gapless)** y **fundido cruzado (crossfade)** de 1 a 10 segundos, **temporizador para dormir** (15/30/45/60 min, personalizado o al terminar la canción, con bajada suave de volumen), controles en notificación/pantalla de bloqueo y con auriculares (pausa automática al desconectarlos), **gestos táctiles** en la carátula (izquierda = brillo, derecha = volumen, horizontal = adelantar/retroceder), **widget para la pantalla de inicio** y **cola de reproducción editable** (arrastrar `≡`, subir/bajar `▲/▼`, quitar `✕`, «Reproducir a continuación» y «Añadir a la cola»).
- **Bloque 3 — Sonido (v2.2):** preajustes en español (**Plano, Rock, Pop, Jazz, Clásica, Graves, Electrónica, Voz, Metal, Hip-Hop, Acústico** + guardar **«★ Mi ajuste»**), **normalizador / refuerzo de volumen** (`LoudnessEnhancer`), **compresor dinámico** (`DynamicsProcessing` en Android 9+), **reverberación** (`PresetReverb`), **virtualizador / espacialización 3D**, **sincronía de audio (-500 ms a +500 ms)** y **selección de pista de audio** (`⋮ → Pista de audio`).
- **Bloque 4 — Letras y Subtítulos (v2.3):** lector de **letras sincronizadas** desde archivos **`.lrc`** externos (automáticos junto a la canción o elegidos manualmente) y **MP3 ID3v2 (`SYLT` / `USLT`) incrustados**, resaltando la línea que suena y **tocando cualquier línea para saltar a ese segundo**; más lector de **subtítulos `.srt` / `.ass` / `.ssa`** con vista previa y salto rápido.
- **100% local y privado:** no solicita permiso de internet (hasta el Bloque 4).

## Cómo descargar e instalar en Android
1. **Descarga directa (v2.3 — Bloques 1, 2, 3 y 4):** [OnlyTheBestMusic-v2.3.apk](https://github.com/luisgamez7/only-the-best-music/raw/main/descargas/OnlyTheBestMusic-v2.3.apk)
   *(Versiones anteriores: [v2.2](https://github.com/luisgamez7/only-the-best-music/raw/main/descargas/OnlyTheBestMusic-v2.2.apk) · [v2.1](https://github.com/luisgamez7/only-the-best-music/raw/main/descargas/OnlyTheBestMusic-v2.1.apk) · [v2.0](https://github.com/luisgamez7/only-the-best-music/raw/main/descargas/OnlyTheBestMusic-v2.0.apk))*
2. En tu teléfono abre **Files** → **Descargas** → toca **OnlyTheBestMusic-v2.3.apk**.
3. Pulsa **Actualizar** (conserva tus marcas, listas, ajustes y nombres).
4. Abre **Only The Best Music** y toca **Permitir** cuando te pida leer tu música local.
