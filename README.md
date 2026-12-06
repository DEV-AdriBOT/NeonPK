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

Teclas (rebindables en Controles):

| Tecla | Efecto |
|---|---|
| **Z** | Deshace el último checkpoint mientras marcas |
| **C** | Cancela la selección entera o la ejecución |
| **F10** | **Parada inmediata** del bot, en cualquier modo |

```
%pk start --no-fall --speed      marcar con esas flags
%pk run [nombre]                 planificar y correr lo marcado, o una ruta guardada
%pk undo / %pk clear             quitar el último checkpoint / todos
%pk save <n> / load <n> / routes guardar y recuperar rutas
%pk flags                        ver las flags actuales
%pk set <flag> <valor>           cambiar una
%pk train [flags]                abrir freecam y marcar un circuito para practicar
%pk train --endpoints [flags]    click izq. = salida; click der. = meta
%pk train stop                   parar la práctica y guardar lo verificado
%pk train report                 las maniobras con menos margen encontradas
%pk verify [ticks]               comprobar el simulador contra el juego real
%pk status
%pk help
```

Antes de planificar hay que estar **quieto sobre un bloque**. Durante la búsqueda NeonPK
bloquea las teclas de movimiento del personaje: si te mueves, el plan empezaría en una
posición que ya no es la tuya. Si aun así el personaje cambia de sitio (empujón, corrección
del servidor), el plan se descarta en vez de ejecutarse desfasado.

Para ir directamente de A a B, ponte en A, usa `%pk start` y marca **solo B con el
botón derecho**. El solver dedica una pasada corta a buscar un camino sin saltos,
incluidos rodeos sobre suelo llano. Si no encuentra uno, prueba el catálogo de
parkour dentro del mismo presupuesto. Las rutas con varios checkpoints siguen
buscando con el planificador de parkour desde el principio.

En un apoyo estrecho, un salto largo empezando parado puede necesitar preparación.
Para un destino único, el solver también puede saltar a un apoyo cercano detrás,
volver al apoyo inicial con impulso y hacer la transferencia. Todo se simula y se
reproduce con teclas normales, sin teletransportes ni rebobinado. Estos apoyos son
internos: no necesitas marcarlos y no aumentan el presupuesto configurado.
En un bloque corto, la vuelta puede enlazarse con el despegue desde el borde en
vez de frenar o girar hacia el centro. Esa transición solo se acepta si la
simulación real de colisiones todavía indica apoyo; no se añade suelo ficticio.

Las filas horizontales de escaleras de mano también se buscan como una travesía:
salto de entrada, desplazamiento lateral y salida al destino. Sus puntos de entrada
y salida se detectan en la captura y no cuentan como checkpoints tuyos. El catálogo
incluye desplazamiento lateral sin salto continuo, con variantes de agachado que
respetan `--no-sneak`; todas las colisiones con vallas se comprueban en simulación.
Si el bloque final tiene una escalera de mano adjunta, la guía incluye ese agarre
antes de subir al bloque, en lugar de suponer un aterrizaje directo encima.
Para el último tramo slime → valla con head-hitter → dos bandas de escaleras →
salto final, hay además una secuencia semilla marcada como **solo simulada**. Solo
se ofrece desde su bloque inicial concreto, con los tres destinos esperados y si el
replay íntegro pasa otra vez por la colisión capturada, alcanza los checkpoints y se
frena en el final. Si algo no coincide, se descarta y sigue la búsqueda normal. No
sustituye ni sobrescribe las maniobras entrenadas y verificadas por el jugador.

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
| `--library` / `--no-library` | Reutilizar o no las maniobras verificadas |
| `--floor <y>` | Altura por debajo de la cual un intento de práctica es fallo (auto) |
| `--dry` | Solo planifica y dibuja la ruta |
| `--debug` | Dibuja el camino y muestra estadísticas |

## Cómo funciona

```
core/sim    PlayerSim     — física del jugador de 26.2, reimplementada tick a tick
core/plan   Planner       — A* ponderado sobre "movimientos" (sprint-jump, neo, sneak...)
core/lib    Maneuver      — biblioteca de maniobras verificadas (condiciones + inputs)
client/train PracticeJob  — práctica con el personaje real en singleplayer
client/*    freecam, comandos, captura del mundo, ejecución, render
```

`core` es **Java puro, sin un solo import de Minecraft**. Por eso se puede testear con JUnit y
simular millones de ticks por segundo sin arrancar el juego. El cliente solo traduce: congela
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

#### Cuatro errores encontrados leyendo el código de 26.2

Auditando `PlayerSim` contra las fuentes decompiladas (`./gradlew genSources`) aparecieron
cuatro discrepancias reales, todas corregidas y fijadas con tests. Detalle completo en
[`docs/INVESTIGACION.md`](docs/INVESTIGACION.md):

1. **Aceleración en el aire con sprint.** `Player.getFlyingSpeed()` devuelve `0.025999999F`
   corriendo, no `0.02F`. **Medido: el alcance de un salto con sprint pasa de 3.337 a 3.629
   bloques — 0.292 de error (~8.8%) en cada salto.** El límite de desincronización del
   ejecutor es 0.35, así que un solo salto ya dejaba la ejecución al borde de romperse. Esto
   por sí solo explicaría que una ruta correcta en simulación falle en el juego.
2. **`crouching` iba un tick adelantado.** `LocalPlayer.aiStep` lo calcula con la tecla *antes*
   de `input.tick()`, así que el agachado responde con un tick de retraso.
3. **No se modelaba el agachado forzado** bajo un techo de 1.5 (losas, que estos mapas usan).
4. **Sneak en escalera.** `handleOnClimbable` anula la caída al agacharse; los mapas tienen
   **21 escaleras**, así que no era académico.

#### Medido dentro del juego: desviación cero

`%pk verify` cierra el círculo: graba tus propios movimientos y los reproduce en el simulador.
Resultado sobre 199 ticks de juego real (andar, correr, saltar, diagonales y girando el ratón),
**MC 26.2 nativo**:

```
replayed 199 ticks: worst drift 0.000000 blocks (vertical 0.000000)
single-tick error: mean 0.000000, worst 0.000000 blocks
every individual tick matches; the simulator matches the game
```

Cero exacto, no «cerca de cero». Y de extremo a extremo, con el bot conduciendo: dos recorridos
planificados y ejecutados (4 y 2 checkpoints) terminados con `worst drift 0.000 blocks`.

Llegar ahí costó encontrar cuatro errores de física **y dos de la propia herramienta de medida**
(el desfase de `noJumpDelay` y el emparejamiento del yaw). Merece la pena saberlo: durante tres
pruebas el simulador *parecía* tener un error horizontal de ~0.002 bloques por tick, y no lo
tenía — el medidor rotaba cada movimiento un tick de ratón. La pista que lo delató fue que el
error vertical era **siempre exactamente 0.000000**, y el yaw no puede afectar al eje vertical.

### Práctica y biblioteca de maniobras

**No hay red neuronal.** Se quitó con una medida detrás: la heurística geométrica ya resolvía
los circuitos en menos de 10 nodos y la red daba +0.1 a +2.8 puntos sobre la base, es decir
ruido. Lo que se guarda ahora no son pesos, sino **maniobras verificadas**.

Una maniobra es una grabación de lo que funcionó *de verdad*, con las condiciones bajo las que
se observó:

- condiciones de salida: posición de aterrizaje relativa, velocidad, en suelo o aire, sprint sí/no;
- la **geometría local** alrededor del salto (altura de superficie y hueco libre por columna,
  no nombres de bloques: un salto a cuarzo liso se comporta igual que uno a piedra);
- los inputs y el yaw tick a tick, con el yaw **relativo al rumbo** salida→aterrizaje, para que
  la misma grabación sirva en cualquier dirección;
- el margen del aterrizaje y la desviación medida entre simulación y juego.

Se reutiliza **solo si las condiciones y la geometría encajan**, y aun así **se vuelve a
simular**: una grabación es evidencia de que algo funcionó una vez, no permiso para darlo por
bueno. Si el replay no aterriza donde dice la grabación, el terreno no es el mismo y la búsqueda
sigue. Por eso una biblioteca mala hace la búsqueda más lenta, nunca incorrecta.

#### Practicar un circuito

Solo en **singleplayer con comandos**, porque en ningún otro sitio se puede devolver al jugador
a la salida de forma honesta. Si no se cumple, se niega y explica por qué.

1. Abre tu mundo singleplayer con comandos. En el modo normal, ponte quieto en la salida;
   para marcar ambos extremos no hace falta estar físicamente en la salida.
2. `%pk train`: practica un circuito con checkpoints intermedios. Para marcar solo la salida y
   la meta usa `%pk train --endpoints [flags]`.
3. En `--endpoints`, haz clic izquierdo en el bloque de salida y derecho en el bloque de meta.
   En `capture-173657`, marca el marco del Portal del End de salida y el bloque de bedrock
   rodeado de blackstone. Deja la nieve bajo el muro tal como está en la captura original.
4. La búsqueda prueba variantes contigo, en supervivencia y sin vuelo. Cuando completa la ruta,
   guarda tanto los saltos individuales como una grabación de **todo el recorrido**, incluida la
   travesía de escaleras. El replay completo vuelve a comprobarse contra la geometría antes de usarlo.
5. Si falla, vuelve a la salida y prueba otra variante. No termina solo: usa `%pk train stop`,
   `%pk stop` o **F10**; cada recorrido completado se guarda inmediatamente.

Los fallos se distinguen **a propósito**, porque se arreglan en sitios distintos:

| Mensaje | Qué significa |
|---|---|
| *no route found* / *the plan ran out* | Falta un movimiento en el catálogo o la búsqueda es insuficiente |
| *the game disagreed with the simulation by X blocks* | La física o la ejecución están mal. **Repetir el intento no lo arregla**, solo lo localiza |
| *fell past the course floor* / *died* | El plan era malo; los mapas sobre el vacío hacen esto fiable de detectar |

Si falla a mitad, el siguiente intento vuelve a empezar en la salida. Un tramo que funciona
empezando parado no demuestra que funcione con el impulso del recorrido: solo se registran
maniobras tras completar el recorrido entero.

## Limitaciones conocidas

- **No simula** nadar, lava, elytra, montar, levitación, jump boost ni auto-jump. El planificador
  trata los líquidos como terminales (la lava es peligro, el agua es aterrizaje del que no sale)
  y te avisa si tienes auto-jump activado, porque desincronizaría la ejecución.
- Si tienes **menos de 7 de comida** no puedes correr y el plan no coincidirá: te avisa.
- En **servidores** con corrección de posición o anti-cheat, la ejecución puede desincronizarse;
  se detecta comparando contra el plan tick a tick. Solo se reintenta si el personaje ha
  aterrizado y está quieto: en el aire no hay posición segura desde la que continuar y el
  reintento nacería desfasado. Con `%pk set retries 0` se detiene en el primer desfase.
- Mecánicas no simuladas (nadar, lava, elytra, montar, levitación, jump boost, speed, slowness,
  slow falling, auto-jump, vuelo creativo): `Preflight` las **detecta y se niega a planificar**,
  en lugar de producir un plan inválido en silencio. La única condición que sí resuelve es la
  falta de sprint (comida ≤ 6): replanifica sin correr y lo dice.
- **Otros mods que cambian el movimiento** (clientes de utilidades/cheats) rompen la ejecución
  aunque NeonPK no tenga ningún fallo: si su módulo de sprint ignora las colisiones o su módulo
  de parkour añade saltos, el jugador real ya no sigue la física vanilla que el simulador
  modela y el plan se desincroniza a los pocos ticks. Desactiva esos módulos mientras corre
  NeonPK. Ejemplos vistos en pruebas: `Sprint` con `ignore-collision` y `Parkour` de AUTISM
  Client. Para saber exactamente qué tick difiere y sobre qué bloque, ejecuta `%pk verify 400`
  justo antes de una pasada y mira el informe que sale en el chat.
- El cliente arranca y los mixins se aplican limpiamente, pero **el comportamiento dentro del
  mundo no está probado**: freecam, clicks de marcado, teclas Z/C/F10, render con los `Gizmos`
  de 26.2, ejecución real del plan, modo práctica y `%pk verify` compilan y tienen la lógica
  escrita, pero nadie los ha ejecutado jugando. Que compile no demuestra nada sobre esto.

## Compilar y probar

### Practicar en IntelliJ y llevarlo a tu instancia normal

1. Ejecuta **Minecraft Client** desde IntelliJ, o la tarea Gradle `runClient`. El directorio
   del juego de desarrollo es `run/`.
2. Los dos mundos de prueba ya están copiados en `run/saves/` (ambos con comandos activados).
3. Ponte en la salida y usa `%pk train`. Para cuando quieras con `%pk train stop`: ahí se
   guarda `run/config/neonpk/maneuvers.neonpk`.
4. Exporta:

   ```sh
   ./gradlew exportTrainedJar
   ```

5. El resultado es `build/libs/neonpk-1.0.0-trained.jar`. Cópialo al `mods/` de tu instancia,
   **en lugar del otro JAR de NeonPK**, con Fabric y Fabric API para MC 26.2. No necesitas
   trasladar mundos ni la carpeta de configuración.

El JAR incluye la biblioteca en `assets/neonpk/maneuvers.neonpk`. **Lo local manda**: si tu
instancia ya tiene `config/neonpk/maneuvers.neonpk`, se usa ese, para poder seguir practicando
sin perder nada. `%pk status` dice cuál está en uso.

`build` sigue produciendo un JAR normal **sin** datos locales. La exportación es explícita y
**falla con un mensaje útil** si no hay nada entrenado o si el fichero no contiene maniobras; no
inventa un JAR vacío. Para exportar desde otra ruta:

```sh
./gradlew exportTrainedJar -PneonpkLibrary=/ruta/a/maneuvers.neonpk
```

Si la biblioteca es de un formato más nuevo que el del mod, se **rechaza con aviso** en vez de
malinterpretarla; si es más vieja o tiene líneas corruptas, carga lo que puede y dice qué
descartó.

```sh
./gradlew build     # jar en build/libs
./gradlew test      # tests del simulador, planificador y entrenamiento
./gradlew runClient
```

## Licencias

NeonPK se publica bajo la **licencia MIT** (ver `LICENSE`): puedes usarlo, modificarlo y
redistribuirlo, también en otros proyectos, siempre que conserves el aviso de copyright de
Neon, es decir, que se atribuya al autor original.


La freecam está adaptada de [Freecam](https://github.com/MinecraftFreecam/Freecam) de hashalite
y MattSturgeon (**MIT**), con atribución en cada archivo afectado. Se descartó Meteor Client:
es GPL-3 y no da soporte a 26.2.
