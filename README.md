# NeonPK

Un mod cliente de Fabric (Minecraft 26.2) que **resuelve y ejecuta parkour**. Marcas los
bloques por los que quieres pasar volando en freecam, y el bot calcula la secuencia exacta de
teclas y la ejecuta.

No es un macro ni una grabación: hay un simulador de la física del jugador exacto tick a tick
y una búsqueda encima que descubre los saltos por sí sola.

## Cómo se usa

1. `%pk start` — entras en **freecam** (vuelas atravesando bloques, tu personaje se queda quieto).
2. **Click izquierdo** sobre un bloque → añade un **checkpoint** (el bot tiene que pisarlo).
3. **Click derecho** → ese bloque es la **meta**: sale de freecam, planifica y corre.
4. `%pk stop` aborta en cualquier momento.

```
%pk start --no-fall --speed      marcar con esas flags
%pk run [nombre]                 planificar y correr lo marcado, o una ruta guardada
%pk undo / %pk clear             quitar el último checkpoint / todos
%pk save <n> / load <n> / routes guardar y recuperar rutas
%pk flags                        ver las flags actuales
%pk set <flag> <valor>           cambiar una
%pk train [--iters n] [--pop n]  abrir freecam y marcar un circuito para entrenar
%pk train --generated           entrenar con circuitos generados (opcional)
%pk verify [ticks]               comprobar el simulador contra el juego real
%pk status
%pk help
```

### Flags

| Flag | Efecto |
|---|---|
| `--no-fall` | Ignora el daño de caída: habilita caídas de cualquier altura |
| `--speed` | Optimiza solo tiempo |
| `--safe` | Prefiere aterrizajes centrados y con margen |
| `--max-fall <n>` | Caída máxima aceptada, en bloques (def. 3) |
| `--no-sprint` / `--no-sneak` | Prohíbe correr / agacharse |
| `--tol <n>` | Radio de tolerancia del checkpoint (def. 0.6) |
| `--budget <n>` / `--time <ms>` | Presupuesto de búsqueda por tramo |
| `--nn` / `--no-nn` | Usar o no la red para guiar la búsqueda |
| `--dry` | Solo planifica y dibuja la ruta |
| `--debug` | Dibuja el camino y muestra estadísticas |

## Cómo funciona

```
core/sim    PlayerSim     — física del jugador de 26.2, reimplementada tick a tick
core/plan   Planner       — A* ponderado sobre "movimientos" (sprint-jump, neo, sneak...)
core/agent  Mlp + NnGuide — red que guía la búsqueda
core/train  Trainer       — entrenamiento por estrategia evolutiva (CEM)
client/*    freecam, comandos, captura del mundo, ejecución, render
```

`core` es **Java puro, sin un solo import de Minecraft**. Por eso se puede testear con JUnit y
entrenar a millones de ticks por segundo sin arrancar el juego. El cliente solo traduce: congela
una región del mundo en un `BlockGrid` (leyendo fricción, factores de salto y formas de colisión
*del bloque*, no hardcodeadas) y mete el `Input` planificado en el jugador real.

La búsqueda no expande ticks sueltos, sino **movimientos completos**: un salto es una sola
arista que corre hasta aterrizar. Eso convierte un salto de 25 ticks con 128 combinaciones de
teclas en una decisión, y es lo que lo hace viable.

### Exactitud de la física

Es la pieza de la que depende todo lo demás: si el simulador no coincide con el juego, el plan
falla el salto. Está copiada del código fuente decompilado de 26.2 (no de memoria) y fijada con
tests contra valores conocidos de vanilla:

| Magnitud | NeonPK | Vanilla |
|---|---|---|
| Altura de salto | 1.2522 | 1.2522 |
| Velocidad andando | 4.317 b/s | 4.317 b/s |
| Velocidad corriendo | 5.612 b/s | 5.612 b/s |
| Daño de caída (3/4/5/10 bloques) | 0/1/2/7 | 0/1/2/7 |
| Hueco de 3 vacíos | lo pasa | sprint jump estándar |
| Hueco de 4 vacíos | no lo pasa | tampoco en vanilla sin trucos |

Incluye detalles que importan y son fáciles de olvidar: la tabla de senos de `Mth` (no
`Math.sin`), la fricción del suelo aplicada en el tick del salto, el escalado del input al
*cuadrado* unidad de 26.x, el sneak en el borde, el step-up a losas, y la ventana de un tick en
la que puedes saltar estando ya fuera del bloque.

`%pk verify` cierra el círculo dentro del juego: graba tus propios movimientos y los reproduce
en el simulador. Si la desviación no es ~0, el plan no es fiable y te lo dice.

### Lo que la red hace y lo que no

#### Entrenar en tus propios circuitos o en un salto que falla

1. Abre tu mundo y ponte quieto en el bloque de salida, sin volar.
2. `%pk train --iters 30 --pop 24`: abre **la misma freecam** que `%pk start`, en modo
   **TRAIN**. La salida queda guardada automáticamente antes de mover la cámara.
3. Marca checkpoints con click izquierdo. Click derecho marca la meta y **empieza a
   entrenar**, no a ejecutar el parkour. No hace falta `--dry` ni otro comando.
4. El entrenamiento captura los bloques reales y hace los intentos en el simulador, sin
   mover al personaje. Continúa desde los pesos anteriores si existen y muestra el progreso.
5. Al acabar compara checkpoints alcanzados, ticks y nodos de búsqueda antes/después en
   simulación. Esto no sustituye una prueba dentro del juego.
6. `%pk run --dry=false` para probarlo; `%pk train stop` o `%pk stop` para detenerlo.

Para aislar un salto basta con marcar su aterrizaje como meta. Puedes guardar sus checkpoints
con `%pk save salto` y recuperarlos con `%pk load salto` para ejecutarlo en ese mismo mundo.
`%pk train` abre una selección nueva; los bloques se capturan al confirmar la meta, así que
puedes modificar el salto y repetir.

Esto entrena por intentos simulados; **no graba ni imita una demostración tuya**.
Tampoco garantiza resolver cualquier salto: la red ordena los movimientos que el solver
ya sabe explorar. Una física incorrecta o una maniobra ausente no se arreglan cambiando pesos.
Entrenar solo en un salto puede empeorar otros circuitos: conservar el mejor candidato
del entrenamiento actual no garantiza conservar el rendimiento en mapas anteriores.

La red **solo ordena** la búsqueda: escala la heurística (como máximo ±50%) y ajusta qué
movimiento se prueba antes (±4 ticks). **Nunca decide qué es posible** — un movimiento solo se
acepta si el simulador dice que funciona. Una red mal entrenada hace la búsqueda más lenta,
jamás incorrecta.

**Estado honesto del entrenamiento:** el bucle acepta tu circuito capturado o cursos
generados, con CEM multihilo y pesos guardados en `config/neonpk/weights.bin`. En los circuitos generados la
heurística geométrica ya resuelve casi todo en menos de 10 nodos, así que la mejora medida de la
red está a nivel de ruido (+0.1 a +2.8 puntos sobre la base). Dicho de otra forma: la
infraestructura entrenable está hecha y es real, pero todavía no he demostrado que la red aporte
nada. Donde debería notarse es en circuitos largos y con muchas rutas posibles. Sin pesos
entrenados el mod usa la heurística geométrica automáticamente.

## Limitaciones conocidas

- **No simula** nadar, lava, elytra, montar, levitación, jump boost ni auto-jump. El planificador
  trata los líquidos como terminales (la lava es peligro, el agua es aterrizaje del que no sale)
  y te avisa si tienes auto-jump activado, porque desincronizaría la ejecución.
- Si tienes **menos de 7 de comida** no puedes correr y el plan no coincidirá: te avisa.
- En **servidores** con corrección de posición o anti-cheat, la ejecución puede desincronizarse;
  se detecta comparando contra el plan tick a tick y se re-planifica (`--retries`).
- El cliente arranca y los mixins se aplican limpiamente, pero el comportamiento **dentro del
  mundo** (freecam, clicks, render de la ruta) no está probado automáticamente — eso necesita
  jugarlo.

## Compilar y probar

### Entrenar en IntelliJ y usar lo aprendido en tu instancia normal

1. Ejecuta **Minecraft Client** desde las configuraciones de IntelliJ, o la tarea Gradle
   `runClient`. El directorio del juego de desarrollo es `run/`.
2. Copia tus mundos a `run/saves/` y abre uno en ese cliente.
3. Ponte en la salida y usa `%pk train`: misma freecam, mismos checkpoints; click derecho
   confirma la meta y comienza el entrenamiento. Espera el mensaje de pesos guardados.
4. En IntelliJ ejecuta la tarea Gradle **exportTrainedJar**, o:

   ```sh
   ./gradlew exportTrainedJar
   ```

5. El resultado es `build/libs/neonpk-1.0.0-trained.jar`. Cópialo al directorio `mods/` de tu
   instancia normal, **en lugar del otro JAR de NeonPK**, con Fabric y Fabric API para MC 26.2.
   No necesitas trasladar los mundos de entrenamiento ni la carpeta de configuración.

El JAR incluye los pesos de `run/config/neonpk/weights.bin` en `assets/neonpk/weights.bin`.
Si tu instancia ya tiene `config/neonpk/weights.bin`, ese modelo local tiene prioridad:
renómbralo o haz una copia fuera de esa ruta si quieres usar el modelo incluido en el JAR.
Al seguir entrenando, los nuevos pesos se guardan en la instancia, sin modificar el JAR.

`build` sigue produciendo un JAR normal sin pesos. La exportación es explícita y falla si
todavía no hay modelo guardado; no inventa un modelo entrenado. Para usar pesos de otro lugar:

```sh
./gradlew exportTrainedJar -PneonpkWeights=/ruta/a/weights.bin
```

```sh
./gradlew build     # jar en build/libs
./gradlew test      # tests del simulador, planificador y entrenamiento
./gradlew runClient
```

## Licencias

La freecam está adaptada de [Freecam](https://github.com/MinecraftFreecam/Freecam) de hashalite
y MattSturgeon (**MIT**), con atribución en cada archivo afectado. Se descartó Meteor Client:
es GPL-3 y no da soporte a 26.2.
