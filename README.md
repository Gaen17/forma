# Forma · Launcher para Android

<p align="center"><img src="docs/cover.svg" alt="Forma, un launcher para Android que toma los colores de tu fondo" width="100%"></p>

<p align="center">
  <a href="https://gaen17.github.io/forma/"><b>Probar la interfaz en el navegador</b></a> ·
  <a href="https://github.com/Gaen17/forma/releases/latest"><b>Descargar el APK</b></a>
</p>

**Tu fondo elige los colores. Tú decides dónde va cada widget.** Prueba Forma en el navegador antes de instalarla. Puedes cambiar el fondo, mover los mosaicos y guardar tu diseño. La demo usa datos de ejemplo.

**Android 13 o posterior** · Probado en Galaxy S24 FE · [Instalación y permisos](#instalación) · [Gestos](#gestos)

En el editor de escritorio, pulsa **Tab** y luego **Enter** para ir directamente a Personalización. Usa **Tab** para recorrer los controles y las flechas para ajustar los deslizadores.

## Qué hace

- **Colores del fondo.** La paleta, los íconos y los widgets salen de tu imagen, GIF o video.
- **Pantallas libres.** Una cuadrícula de 8 × 14: mueve, estira y lleva widgets de una pantalla a otra.
- **Widgets de puntos.** Reloj, fecha, batería, accesos y música, en tarjeta o círculo.
- **Widgets de otras apps.** Los de Android también caben en la cuadrícula.
- **Música viva.** Siete dibujos que siguen el sonido del celular, incluida la portada.
- **Letras en las esquinas.** Mantén una esquina inferior y desliza para buscar una app por su inicial.
- **Video como fondo.** Un solo reproductor para el inicio y Recientes, con letras que se aclaran u oscurecen según la escena.

<details>
<summary>Ver la demo animada de la interfaz</summary>

<img src="docs/demo.webp" alt="La paleta cambia al elegir otro fondo. Después se abre la lista de apps y se arrastra un widget en la cuadrícula." width="280">

</details>

## Capturas

| Widgets redondos | Edición | Buscar por letra |
|:---:|:---:|:---:|
| <img src="docs/widgets.webp" width="230" alt="Pantalla con widgets redondos"> | <img src="docs/edicion.webp" width="230" alt="Modo de edición con la cuadrícula visible"> | <img src="docs/letras.webp" width="230" alt="Arco de letras en la esquina inferior"> |

| Acabado Frost | Aspectos de música |
|:---:|:---:|
| <img src="docs/frost.webp" width="230" alt="Widgets con acabado Frost"> | <img src="docs/musica.webp" width="230" alt="Menú con los dibujos de música"> |

Las capturas y la demo son de la vista previa web, con datos de ejemplo.

## Gestos

| Gesto | Resultado |
|---|---|
| Deslizar hacia arriba | Todas las apps |
| Mantener una esquina inferior y deslizar | Buscar por letra |
| Tocar un widget | Abrir su app |
| Mantener una app | Moverla, quitarla o elegir varias |
| Mantener un widget | Editar la pantalla |
| Llevar un widget al borde | Pasarlo a la otra pantalla |

## Instalación

Necesitas Android 13 o posterior. Está probada solo en un Galaxy S24 FE con Android 17.

1. Descarga el APK desde [Releases](https://github.com/Gaen17/forma/releases/latest) y ábrelo en el celular.
2. Elige Forma como aplicación de inicio en los ajustes de Android.
3. Sigue la guía: arma tu primera pantalla en cuatro pasos.

### Permisos

Forma no solicita permiso de internet. Los permisos de música son opcionales.

| Permiso | Para qué | ¿Obligatorio? |
|---|---|:---:|
| Acceso a notificaciones | Mostrar la canción activa. Android concede acceso a las notificaciones al activar esta función. | No |
| Micrófono | Así llama Android a medir el sonido que emite el celular. No graba. | No |
| Vibración y estado del wifi | Respuesta al tocar y accesos rápidos | Automáticos |

## Cómo funciona

```mermaid
flowchart LR
  A[index.html<br>toda la interfaz] <-->|puente Native| B[MainActivity<br>apps, música, permisos]
  B --> C[Widgets<br>widgets de otras apps]
  B --> D[FormaWallpaper<br>fondo de Android]
  B --> F[Beat<br>dibuja la música con OpenGL]
  G[FilmPrep<br>prepara el video una vez] --> D
  D -->|colores de cada escena| A
```

La interfaz es una sola página, [`index.html`](index.html). En el navegador es una simulación; dentro de la app, un `WebView` muestra esa misma página y un puente en Java le da las apps, la música y los widgets reales. No usa librerías externas.

## Desarrollo

```bash
cd android
./gradlew assembleDebug
```

Hace falta JDK 17 o posterior y el SDK de Android 34. Para probar solo la interfaz, abre `index.html` en el navegador.

Las pruebas usan [Playwright](https://playwright.dev) y Google Chrome:

```bash
mkdir -p evidence && node check.cjs
```

## Estado

Versión 1.1. Lo que conviene saber:

- El widget de clima todavía es una muestra: en el celular dice «Próximamente».
- Un video gasta más que una imagen fija, y bastante más si no activas el fondo de Forma en **Estilo → También en Recientes**. Al elegirlo, Forma lo recorta a tu pantalla y le quita el audio una sola vez.
- Tras actualizar la app, Android puede dejar apagado el fondo de Forma. Si pasa, Forma avisa y ofrece ponerlo de nuevo.
