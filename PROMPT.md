# Prompt: terminar NeonPK (solver de parkour para Minecraft 26.2)

> Este fichero es el encargo completo. Léelo entero antes de escribir una línea de código.
> Está pensado para que un agente sin contexto previo pueda acabar el mod.

---

## 1. Qué hay que construir

Un mod **cliente** de Fabric para **Minecraft 26.2** que resuelve y ejecuta parkour:

1. El usuario marca un recorrido con el ratón en una cámara libre (freecam).
2. El mod **simula la física del jugador de Minecraft tick a tick** y **busca** una secuencia
   de inputs (teclas + yaw) que complete el recorrido.
3. Ejecuta esa secuencia pulsando las teclas del jugador real.

Es un **solver lógico**: física exacta + búsqueda determinista + una biblioteca de maniobras
comprobadas. **No es una IA que aprende a jugar.** La decisión está tomada: ver §5.

«Entrenar» significa: **practicar en mundos locales con el personaje real**, encontrar y
**verificar** soluciones, y guardar las maniobras que funcionan para que después, en un
servidor, el solver busque menos y acierte más.

**El encargo es el mod final, no un MVP.** Nada de funciones a medias, comandos que no hacen
nada, ni flags que se aceptan y se ignoran. Si algo no se va a implementar, no debe existir en
la interfaz.

---

## 2. Dónde trabajar

| Qué | Ruta |
|---|---|
| Proyecto (único sitio donde se edita código) | `/Users/neondev/Desktop/Projects/Minecraft/NeonPK` |
| Cliente de desarrollo (Gradle `runClient`) | `NeonPK/run/` |
| Mundos de entrenamiento (copiar a `run/saves/`) | `/Users/neondev/Downloads/NeonPK-mundos/NeonPK-13-18-10` y `NeonPK-13-54-46` |
| Instancia real de juego | `/Users/neondev/Library/Application Support/PrismLauncher/instances/Autism inc 26.2/minecraft` |
| Schems originales (solo lectura, ya convertidas) | `/Users/neondev/Downloads/Capture 2026-11-29 13-*.litematic` |

- Mojmap (mappings oficiales), Java 25, Loom 1.19.7, `splitEnvironmentSourceSets`.
- `src/main` = `neon.dev.neonpk.core`, **Java puro sin un solo import de Minecraft**.
  Esa frontera es obligatoria: es lo que permite testear y simular sin arrancar el juego.
- `src/client` = pegamento con Minecraft.
- Las fuentes decompiladas de 26.2 están disponibles con `./gradlew genSources`. **Úsalas.**
  La física se copia del código real, no de memoria ni de la wiki.

---

## 3. Hardware (condiciona el diseño)

MacBook Air **M1, 8 núcleos, 8 GB de RAM**, macOS. Es la misma máquina para entrenar y jugar.

- El entrenamiento no puede ahogar el juego: limita hilos (deja 1-2 núcleos libres) y memoria.
- Nada de estructuras que escalen a gigabytes. Un circuito capturado debe caber holgadamente.
- Si una operación puede tardar, va **fuera del hilo principal** y con presupuesto de tiempo.

---

## 4. Estado actual del código: qué está verificado y qué no

Hay un commit (`8fce86f`) **más cambios sin confirmar** en `README.md`, `build.gradle`,
`Session.java`, `Storage.java`, `Commands.java`, `TrainingJob.java`, `Trainer.java` y un test
nuevo sin añadir. Revísalos antes de tocar nada.

### Verificado de verdad
- `core/sim/PlayerSim` reproduce la física de 26.2 y **19 tests pasan**. Coincide al decimal con
  valores vanilla conocidos: altura de salto **1.2522**, andar **4.317 b/s**, correr **5.612 b/s**,
  daño de caída 3/4/5/10 bloques → 0/1/2/7, hueco de 3 vacíos superable y de 4 no.
  Incluye detalles que importan: tabla de senos de `Mth` (no `Math.sin`), fricción del suelo
  aplicada en el tick del salto, escalado del input al **cuadrado** unidad de 26.x, sneak en el
  borde, step-up a losas, y la ventana de un tick en la que puedes saltar ya fuera del bloque.
- El planificador resuelve circuitos sintéticos y **los planes se re-simulan y verifican** en los
  tests (pilares con huecos de 2 y 3, escaleras, descensos, caída de 12 bloques con `--no-fall`).
- `./gradlew build` pasa y el cliente de desarrollo **arranca hasta el menú principal con cero
  errores de mixin**.

### NO verificado (asúmelo roto hasta probarlo)
- **Todo el comportamiento dentro del mundo**: freecam, clicks de marcado, render de la ruta con
  los `Gizmos` de 26.2, ejecución real del plan, detección de desincronización. Compila y los
  mixins se aplican; nadie ha comprobado que funcione jugando.
- `%pk verify` (graba al jugador y compara con el simulador) está escrito pero **nunca se ha
  ejecutado**. Es la herramienta clave para validar la física dentro del juego: haz que funcione
  y úsala.

### Roto, conocido
- La tarea Gradle `exportTrainedJar` **falla**: usa `zipTree` dentro de un closure de Groovy en
  tiempo de ejecución y eso es incompatible con la configuration cache de Gradle 9.8.
  Hay que rehacerla (o reemplazarla, ver §9).

---

## 5. Qué se quita

**Fuera la red neuronal.** Borra `core/agent/` (`Mlp`, `NnGuide`, `Features`) y la parte de
`core/train/` que solo existía para entrenarla (`Trainer` con CEM, `Rollout`, `CourseGenerator`,
`TrainingCourse` si no se reutiliza), más `client/train/TrainingJob` y
`CustomCourseTrainingTest`.

Motivo, medido: la heurística geométrica ya resolvía los circuitos en menos de 10 nodos, y la red
daba una mejora de **+0.1 a +2.8 puntos sobre la base, es decir ruido**. No aportaba nada y
complicaba el diseño.

Lo que **sí se conserva** de esa zona:
- La interfaz `Guide` (heurística + orden de expansión) es un buen punto de extensión. Mantenla
  con la implementación geométrica como única implementación, o simplifícala si estorba.
- La idea de guardar algo aprendido en disco y meterlo en el JAR: ahora guardará la **biblioteca
  de maniobras**, no pesos.

Mantén `PlayerSim`, `BlockGrid`, `Planner`, `Primitives`, `Flags`, `Route`, `Checkpoint`,
`WorldCapture`, `Executor`, `PlanInput`, `Freecam`, `RouteRenderer`, `Verifier` y los tests de
`sim/` y `plan/` — con las correcciones que hagan falta.

---

## 6. Diseño acordado

### 6.1 Simulador
Fidelidad total con 26.2, entorno **estático** (no hay pistones ni bloques que cambien).

Debe cubrir **todas las mecánicas de movimiento vanilla** relevantes para parkour, no una lista
cerrada de cinco saltos. Como mínimo, y porque **aparecen en los mapas reales del usuario**:

`packed_ice`, `blue_ice` (fricción), `smooth_quartz_slab`, `quartz_slab`, `smooth_stone_slab`
(medias alturas y step-up), `soul_sand` (speedFactor), `ladder` (trepar), `slime_block` (rebote y
cancelación de daño), `snow` en capas (altura parcial), `barrier`, `end_portal_frame`,
`iron_chain`, paneles de cristal (`*_stained_glass_pane`), cristal completo, `glowstone`,
`white_concrete`, `smooth_quartz`, `smooth_stone`, `quartz_block`.

Las propiedades se leen **del bloque en tiempo de captura** (`getFriction`, `getSpeedFactor`,
`getJumpFactor`, `getBounceRestitution`, `getCollisionShape(...).toAabbs()`), nunca hardcodeadas.
Eso ya funciona así en `WorldCapture`; mantenlo.

Lo que hoy **no** simula y hay que decidir explícitamente: nadar/lava (`travelInFluid`), elytra,
montar, levitación/jump boost, auto-jump. Mínimo exigible: detectarlo y negarse a planificar o
avisar, nunca producir un plan silenciosamente inválido. Si lo implementas, pruébalo.

**La única variable del jugador que importa: puede no tener sprint** (hambre ≤ 6, o el servidor
lo impide). El solver debe resolver con y sin sprint y avisar cuando la condición cambie lo
planificado. El resto de atributos: léelos del jugador real en vez de asumir los valores por
defecto.

### 6.2 Búsqueda
- A* ponderado sobre **movimientos completos** (un salto = una arista que corre hasta aterrizar),
  no sobre ticks sueltos. Esto ya está y es lo que lo hace viable: no lo tires.
- **Debe poder prepararse momentum**: retroceder, dar carrerilla, encadenar saltos o rodear antes
  del salto difícil. No está obligado a seguir la línea recta entre checkpoints.
- Aprende de los errores ya corregidos (están en el historial y en los comentarios del código):
  comprobar el objetivo al **crear** el hijo y no al sacarlo de la cola; podar caídas al vacío;
  no expandir control aéreo tick a tick. Si reescribes el planificador, no vuelvas a caer en
  ellos — hay tests que lo impiden.
- Cuando no encuentre solución debe **explicar por qué** (hasta dónde llegó, qué le faltó). Nunca
  fallar en silencio ni afirmar que un recorrido es imposible cuando solo se agotó el presupuesto.

### 6.3 Biblioteca de maniobras
Lo que el entrenamiento produce y el servidor consume:
- condiciones de entrada (posición relativa, velocidad, en suelo o aire, sprint sí/no);
- geometría local alrededor del salto;
- inputs y yaw usados, tick a tick;
- tiempo y **margen** del aterrizaje (cuánto le sobró);
- diferencia medida entre simulación y movimiento real.

Se reutiliza **solo cuando las condiciones de entrada encajan**; si la geometría es nueva, se
vuelve a buscar y a verificar. Guardar una maniobra no es prometer que valga en cualquier mapa.

---

## 7. Interfaz exacta

**Solo comandos** con prefijo `%` interceptados antes de enviar el chat (ya implementado en
`ChatScreenMixin`), más overlay en pantalla. Sin GUI.

### Editor de recorrido (el mismo para ejecutar y para entrenar)
- `%pk start [flags]` → freecam, modo **RUN**: al confirmar, planifica y ejecuta.
- `%pk train [flags]` → freecam, modo **TRAIN**: al confirmar, **practica** en vez de ejecutar.
- **Click izquierdo**: añade checkpoint (numerado, dibujado en el mundo).
- **Click derecho**: marca la meta y confirma.
- **Z**: deshace el último checkpoint.
- **C**: cancela la selección entera y sale de freecam.
- **F10**: parada inmediata del bot, en cualquier momento y en cualquier modo.

La salida es **donde está el jugador al ejecutar el comando** (guárdala antes de mover la
cámara). Los checkpoints son **obligatorios y en orden**: si marcas aunque sea uno, debe pasar
por él antes de la meta. Si no marcas ninguno, basta con llegar a la meta por donde quiera.

### Overlay
Durante un parkour real, estilo Baritone: **por dónde va a ir** (trayectoria dibujada), el
checkpoint actual, el tiempo y, si falla, el motivo. Durante el entrenamiento: intento actual,
progreso, mejor resultado y motivo del último fallo.

### Resto de comandos
Conserva y deja funcionando de verdad: `run`, `stop`, `undo`, `clear`, `save`, `load`, `routes`,
`flags`, `set`, `status`, `verify`, `help`. Revisa cada uno: ahora mismo varios no se han probado
dentro del juego.

### Flags
Las de `core/config/Flags` ya están declaradas en un solo sitio y eso alimenta el parser, `set`,
`flags` y la ayuda. Mantén ese patrón.

**`--no-fall` significa «este mapa o servidor no aplica daño de caída»**, no que el mod lo
elimine. Solo ignora ese daño al planificar; lava y demás siguen contando. Sin la flag, el solver
**rechaza rutas que matarían al jugador según su salud actual** y, en general, prefiere menos daño
antes que ahorrar unas décimas.

Objetivo por defecto: **equilibrado** — primero demostrar fiabilidad (aterrizajes con margen),
después reducir tiempo sin perder demasiado margen.

### Idioma
El código y los comentarios, en inglés (como está ahora). Los mensajes en juego están en inglés y
el README en español. Si prefieres los mensajes en español, dilo: es un cambio localizado en
`Chat`/`Commands`, no lo cambies por iniciativa propia a medias.

---

## 8. Modo práctica (entrenamiento)

Solo en **singleplayer con comandos habilitados**. Ahí se puede restaurar posición, velocidad,
salud y hambre de forma fiable.

Flujo:
1. `%pk train` → freecam → marcas el recorrido → click derecho confirma.
2. Captura el circuito real a un `BlockGrid` inmutable (en el hilo principal) y guarda la salida.
3. **Explora muchos candidatos en simulación** (en paralelo, limitado por §3).
4. **Prueba los mejores con el personaje real**, uno detrás de otro — el cliente solo controla a
   tu jugador, no habrá varios personajes simultáneos. Los intentos reales son **sin vuelo y con
   física normal**, aunque el mundo sea creativo; si no, no sirven.
5. Si falla, teletransporta al inicio y prueba otra variante.
6. Si funciona, intenta mejorar tiempo y margen.
7. Guarda las maniobras verificadas y la diferencia simulación/realidad.

**Cámara**: tercera persona siguiendo al bot, con opción de pasar a freecam **sin alterar sus
inputs**.

**Cuándo termina**: no termina solo. Corre hasta que el usuario lo pare (`%pk train stop`, `%pk
stop` o **F10**). Lo conseguido se conserva.

**Detección de fallo** (los mapas están hechos **sobre el vacío** a propósito, lo que lo hace
fácil y fiable):
- cae por debajo de un **límite de caída configurable** del circuito → fallo;
- muere → fallo;
- se queda atascado y no encuentra cómo continuar → fallo.

**Perder altura no es fallo**: puede haber descensos intencionados. Además del límite inferior,
puedes usar el simulador para detectar antes que la caída ya es irrecuperable, pero el límite
debe seguir siendo la red de seguridad simple.

**Si falla en mitad del circuito**: puede practicar ese tramo aislado, pero después **debe volver
a comprobar el recorrido completo** con el momentum real de llegada. Un tramo que funciona
empezando parado no demuestra nada.

**Deja claro en los mensajes qué tipo de fallo es**, porque se arreglan de forma distinta:
- *no encuentra solución* → falta un movimiento en el catálogo o la búsqueda es insuficiente;
- *la simulación dice que sí y el juego dice que no* → la física o la ejecución están mal.

Repetir intentos **no arregla un error del código**. Sirve para localizarlo y para comprobar que
la corrección funciona.

---

## 9. Persistencia y exportación

- Rutas con nombre: ya existe en `Storage` (`config/neonpk/routes/*.route`). Mantenlo.
- Biblioteca de maniobras: formato propio, versionado, en `config/neonpk/`. Si el formato cambia,
  **detéctalo y degrada con un aviso claro**; no revientes al cargar algo viejo.
- **Exportación al JAR**: el flujo es entrenar en el cliente de IntelliJ y llevarse lo aprendido a
  la instancia de Prism.
  - Tarea Gradle explícita que mete la biblioteca en el JAR (`assets/neonpk/...`).
  - `build` normal **no** empaqueta datos locales.
  - Debe **fallar con un mensaje útil** si no hay nada entrenado, no inventar un JAR vacío.
  - Lo local tiene prioridad sobre lo incluido en el JAR, para poder seguir entrenando sin
    perderlo.
  - **Arregla el fallo de configuration cache** (§4): no uses `zipTree` dentro de un closure en
    tiempo de ejecución.

---

## 10. Uso en servidor

Objetivo: **parkour vanilla**. El usuario se conecta a todo tipo de servidores y tiene
**ViaFabricPlus** instalado.

- Puede **pensar antes de salir**, pero el sentido del entrenamiento es que en un parkour real
  tenga que pensar poco. Presupuesto de planificación configurable; se permite ir preparando los
  tramos siguientes mientras avanza.
- **Sin teletransportes ni reinicios automáticos.**
- Vigila la posición real contra el plan tick a tick. Si se desvía: recalcula desde una posición
  segura o se detiene. **Nunca seguir a ciegas.**
- Si un bloque cambia o el mundo no coincide con lo capturado, vuelve a simular.
- **F10** devuelve el control al instante. Cualquier intervención manual debe poder abortar.

Sobre ViaFabricPlus: su propio README dice que incluye correcciones de **movimiento** e
interacciones para reproducir versiones antiguas. Por tanto **no asumas que la física efectiva es
idéntica en todas las versiones**. Integra con la versión seleccionada, reutiliza maniobras solo
si sus condiciones son compatibles, y avisa cuando la combinación no esté validada. El alcance
que se puede afirmar es **26.2**; el resto, hasta que se compruebe, no.

No se promete nada respecto a anticheats ni a servidores concretos.

---

## 11. Investigación obligatoria antes de codificar

No des por hecho ninguna de estas; compruébalas y escribe la conclusión:

1. **Baritone** (`MeteorDevelopment/baritone`, LGPL-3.0, fork del original de cabaletta). El
   usuario lo propone para el pathfinding global. Averigua qué ramas/versiones están mantenidas
   para 26.2 y **qué movimientos cubre de verdad**. Es razonable para desplazarse por terreno,
   pero **no asumas que resuelve saltos técnicos de parkour**: cualquier maniobra que venga de
   ahí tiene que pasar por el simulador. El README que se consultó estaba desactualizado (habla
   de 1.12–1.15). Decide con datos si se integra, si se usa solo como referencia o si no se usa,
   y **respeta la licencia** (LGPL-3.0 implica obligaciones; el proyecto actual es LGPL-3.0, lo
   cual encaja, pero verifica y atribuye).
2. **Soluciones existentes** de parkour automático en MC que puedan ahorrar trabajo o enseñar algo
   sobre el catálogo de maniobras.
3. La física concreta de los bloques de §6.1 contra el juego real, con `%pk verify`.

---

## 12. Compatibilidad de mods

La instancia real lleva, entre otros: **AUTISM Client**, Sodium (+extra, +reeses), Lithium,
Krypton, C2ME, FerriteCore, ImmediatelyFast, EntityCulling, MoreCulling, BadOptimizations,
**Litematica** + malilib + printer, **ViaFabricPlus**, WorldEdit, Essential, ModMenu, Cloth
Config, owo-lib, fabric-language-kotlin, dynamiccrosshair, Gamma Utils, spark, simple-world-downloader.

Riesgos a revisar explícitamente: **cámara e inputs** (freecam propia vs. otras cámaras),
rendimiento con los mods de optimización, y conflictos de mixins. Debe funcionar también en
**Windows** (el usuario puede cambiar de máquina): nada de rutas ni supuestos específicos de macOS.

---

## 13. Reglas de calidad

- **No declares probado lo que no has probado.** Que compile no demuestra nada sobre el
  comportamiento en el juego. Distingue siempre: «compila», «hay test», «lo he ejecutado en el
  juego».
- Si una medida sale mal o una idea no funciona, **dilo con el número**, no lo escondas.
- No dejes funciones a medias ni comandos decorativos.
- Comentarios que expliquen **por qué**, no qué. El código actual sigue ese estilo: mantenlo.
- Los valores de física van acompañados de su referencia al código de 26.2.
- Tests para todo lo que sea `core` (es Java puro, no hay excusa). Los 19 actuales deben seguir
  pasando salvo que haya una razón explicada para cambiar una expectativa.
- Commits con mensajes que digan qué se decidió y por qué.

---

## 14. Cómo se da por acabado

El usuario prueba jugando y reporta fallos. Aun así, **antes de entregar**:

1. `./gradlew build` y `./gradlew test` en verde, con el número de tests a la vista.
2. El cliente de desarrollo arranca sin errores de mixin.
3. `%pk verify` ejecutado **en el juego** sobre movimiento real (andar, correr, saltar, hielo,
   losas, escaleras, slime) con la desviación medida y reportada. Si no es ~0, está roto y se
   dice.
4. Los dos mundos del usuario cargados y al menos un recorrido marcado, planificado y ejecutado
   de principio a fin, con el resultado real descrito.
5. Un ciclo completo de entrenamiento: practica, falla, reinicia, encuentra, verifica, guarda.
6. Exportación al JAR probada e instalada en la instancia de Prism, arrancando con el resto de
   mods.
7. Todos los comandos y teclas (**Z**, **C**, **F10**) probados a mano.
8. Un resumen final que separe con claridad: qué funciona comprobado, qué funciona en teoría y
   qué queda fuera.

---

## 15. Resumen de decisiones ya tomadas (no las revisites sin motivo)

| Tema | Decisión |
|---|---|
| Enfoque | Física exacta + búsqueda determinista + biblioteca de maniobras. **Sin red neuronal.** |
| Versión | MC 26.2, Fabric, mojmap, Java 25 |
| Entorno | Estático. Sin pistones ni bloques cambiantes |
| Maniobras | Todas las vanilla de 26.2, incluidas las técnicas y la preparación de momentum |
| Variable del jugador | Puede no tener sprint |
| Checkpoints | Obligatorios y en orden si se marcan; si no, solo la meta |
| Salida | Donde está el jugador al lanzar el comando |
| Teclas | Z deshacer, C cancelar, F10 parada inmediata |
| Interfaz | Solo comandos `%pk` + overlay de trayectoria |
| Entrenamiento | Singleplayer con comandos, personaje real, reinicio por teletransporte |
| Paralelismo | Muchos candidatos simulados; **un solo personaje real** probándolos en serie |
| Mapas de entrenamiento | Sobre el vacío, para detectar fallos por límite de caída |
| Fin del entrenamiento | Manual; lo conseguido se conserva |
| Objetivo de ruta | Equilibrado (fiabilidad primero, luego tiempo) |
| Daño | Lo evita; lo acepta si no hay alternativa; nunca una ruta mortal salvo `--no-fall` |
| Reaprovechar | Baritone a investigar, no a asumir |
| Exportación | JAR con la biblioteca incluida; lo local manda |
| Reescribir | Autorizado donde haga falta, auditando primero |
