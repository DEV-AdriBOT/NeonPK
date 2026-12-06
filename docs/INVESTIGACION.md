# Investigación previa (§11 del encargo)

## Referencia TAS: Parkour Calculator

[Parkour Calculator](https://github.com/Leg0shii/ParkourCalculatorMod) usa una entidad
de Minecraft para verificar sus inputs y dispone de una búsqueda de duración de
carrerilla. [La versión 1.12.0 de Modrinth](https://modrinth.com/mod/parkourcalculator/version/92sDh7PP)
está publicada para Fabric 26.2, aunque su README actual prioriza 26.3. Es una
herramienta para diseñar secuencias de inputs, no un sustituto directo del solver de
rutas por checkpoints. NeonPK toma la idea de probar diferentes duraciones de
carrerilla antes del salto, sin incorporar su código, su motor ni su JAR.

[Minecraft Parkour Wiki: Timings](https://www.mcpk.wiki/wiki/Timings) y
[Parkour Nomenclature](https://www.mcpk.wiki/wiki/Parkour_Nomenclature) sirven de
catálogo comunitario. Gran parte se centra en 1.8: son hipótesis para generar
inputs, no datos de alcance para 26.2. NeonPK prueba ahora carrerillas de uno y
tres ticks, salto antes de pulsar avance, arcos con giro en vuelo y frenado en
vuelo. Las últimas dos son variantes de búsqueda, no implementaciones
verificadas de todos los neos ni de todos los aterrizajes con hielo.

Fecha: 2026-12-04. Todo lo de aquí está comprobado contra fuentes, no asumido.

---

## 1. Baritone

**Repositorio evaluado:** `MeteorDevelopment/baritone`, LGPL-3.0.
Cadena de forks: `cabaletta/baritone` → `wagyourtail/baritone` → `MeteorDevelopment/baritone`.

### ¿Está mantenido para 26.2?

**Sí.** Hay ramas `26.1`, `26.2` y `26.3`, y la rama por defecto es `26.3`
(último push al repositorio: 2026-10-17). **El README que se consultó estaba
desactualizado**: hablaba de 1.12–1.15, pero las ramas reales llegan a 26.3.
Ese punto del encargo queda confirmado: el README no es fuente fiable aquí.

### ¿Qué movimientos cubre de verdad?

Paquete `baritone.pathing.movement.movements` en la rama `26.2` — ocho clases:
`MovementTraverse`, `MovementAscend`, `MovementDescend`, `MovementDiagonal`,
`MovementPillar`, `MovementFall`, `MovementDownward`, `MovementParkour`.

El único relevante para parkour es `MovementParkour`. Leído completo, sus límites
son estructurales, no ajustables por configuración:

- **Solo direcciones cardinales.** La firma es `cost(context, x, y, z, Direction dir, res)`
  y `dir` recorre las cuatro caras horizontales. No existe el salto diagonal ni un
  yaw arbitrario.
- **Solo distancias enteras de 2 a 4 bloques.** `maxJump = 4` con sprint, `3` sin
  sprint, `2` desde `soul_sand`. El bucle es `for (int i = 2; i <= maxJump; i++)`.
- **Se niega a saltar desde una losa, una escalera de bloque o un bloque trepable:**

  ```java
  if (MovementHelper.isClimbable(standingOn.getBlock())
      || standingOn.getBlock() instanceof StairBlock
      || MovementHelper.isBottomSlab(standingOn)) {
      return;
  }
  ```

  Esto por sí solo lo descarta para los mapas del usuario, que están construidos
  con `smooth_quartz_slab`, `quartz_slab` y `smooth_stone_slab`.
- **El ascenso con salto exige sprint y `i <= 3`.**
- **No modela momentum.** Lo dice el propio código:

  ```java
  // since we don't really know anything about momentum, it suffices to say
  // Parkour can only be canceled on the 0th tick
  ```

  y los costes son literalmente a ojo:

  ```java
  case 2: return WALK_ONE_BLOCK_COST * 2; // IDK LOL
  ```
- **La ejecución es reactiva, no simulada.** `updateState` pulsa salto cuando
  `playerFeet != src` y corrige con umbrales ad-hoc (`distFromStart < 0.7`,
  `position().y - playerFeet().getY() < 0.094`). No hay predicción tick a tick.

### Decisión

**No se integra.** Baritone es un caminante de terreno con granularidad de bloque
y solo en ejes cardinales; no es un solver de parkour y no puede ni intentar lo que
NeonPK necesita (aterrizajes con precisión sub-bloque, yaw libre, preparación de
momentum, salida desde losas). Integrarlo significaría sustituir simulación exacta
por costes «IDK LOL».

**Se usa solo como referencia conceptual**, sin copiar código, por lo que no se
deriva obra y las obligaciones de la LGPL-3.0 no se activan más allá de la
atribución que deja este documento. (NeonPK es MIT y Baritone LGPL-3.0: si en el futuro se
copiara algo, esas partes tendrían que seguir bajo LGPL-3.0.)

Dos ideas que sí merece la pena retener de su diseño:

1. **Movimiento = arista con precondición y coste.** NeonPK ya lo hace con
   `Primitive`, que además es más general porque la arista se simula.
2. **`checkOvershootSafety`**: comprobar los bloques *más allá* del aterrizaje,
   porque el jugador va a deslizarse hacia ellos. NeonPK **no** hacía esto; es una
   carencia real detectada gracias a leer Baritone.

---

## 2. Otras soluciones de parkour automático

Buscadas en Modrinth y CurseForge. **Ninguna resuelve parkour simulando física
tick a tick**, así que no hay catálogo de maniobras que reutilizar:

| Mod | Qué es realmente |
|---|---|
| **Auto Parkour** (Modrinth, hasta 26.1.2) | Auto-salto reactivo al llegar al borde de un bloque. Su propia descripción no garantiza que el salto salga bien. No planifica. |
| **Better Auto Jump** | Mejora del auto-jump vanilla. Reactivo. |
| **Kine**, **HELM** | Pathfinders tipo Baritone («a better Baritone»). Heredan las limitaciones de arriba. |
| **ParCool!**, **Parkour+**, **Warframe Parkour** | Añaden mecánicas de movimiento *nuevas* al juego. No son solvers y además cambian la física, lo que los hace incompatibles con el objetivo de parkour vanilla. |

Conclusión: el enfoque de NeonPK no duplica trabajo existente. El catálogo de
maniobras hay que construirlo aquí.

---

## 3. Física de 26.2 verificada contra el código decompilado

Hecho con las fuentes de `./gradlew genSources`
(`.gradle/loom-cache/minecraftMaven/.../26.2-sources.jar`).

### Lo que ya era correcto

- `LocalPlayer.modifyInput` + `modifyInputSpeedForSquareMovement`: el 0.98, el
  factor `Attributes.SNEAKING_SPEED` y el escalado `distanceToUnitSquare` al
  cuadrado unidad coinciden **exactamente** con `PlayerSim.applyInput`.
- `getFrictionInfluencedSpeed`: `blockFriction > 0.6 ? speed * (0.21600002F / f³) : speed`. Idéntico.
- `handleRelativeFrictionAndCalculateMovement`: orden `moveRelative` →
  `handleOnClimbable` → `move` → `0.2` si trepable y colisión/salto → gravedad.
  El orden de `PlayerSim.travelInAir` coincide.
- Dragado de aire: horizontal `0.91`, vertical `0.98` (`omnidirectionalAirMover()`
  es falso para un jugador normal). Correcto.
- `maxUpStep` = atributo `STEP_HEIGHT` = 0.6. Correcto.
- El desfase de un tick en `wasShiftKeyDown` / `hasForwardImpulse`: se leen antes
  de `input.tick()`. `PlayerSim` ya lo hacía bien con `prevShift` /
  `prevForwardImpulse`.
- `hasForwardImpulse()` es `moveVector.y > 1e-5`, equivalente a
  `forward && !backward` con entrada de teclado.

### Tres fallos reales encontrados y corregidos

1. **Aceleración en el aire con sprint.** `Player.getFlyingSpeed()` sobreescribe la
   de `LivingEntity`:

   ```java
   return this.isSprinting() ? 0.025999999F : 0.02F;
   ```

   `PlayerSim` usaba `0.02F` siempre. **Medido: el alcance de un salto con sprint
   pasa de 3.337 a 3.629 bloques, un error de 0.292 bloques (~8.8%) en cada salto
   corriendo.** El `DRIFT_LIMIT` del ejecutor es 0.35, así que un solo salto ya
   dejaba la ejecución al borde de declararse desincronizada, y dos seguidos la
   rompían. Esto por sí solo explicaría que una ruta simulada correcta falle en el
   juego. Fijado en `AirControlTest`.

2. **`crouching` iba un tick adelantado.** `LocalPlayer.aiStep` calcula
   `this.crouching` a partir de `isShiftKeyDown()`, que lee `input.keyPresses`
   **antes** de `this.input.tick()`. Es decir, el agachado responde a la tecla con
   un tick de retraso. `PlayerSim` usaba la tecla del tick actual. Ese tick es
   justo la diferencia entre que el *back-off* de borde se aplique en el tick del
   aterrizaje o en el siguiente.

3. **No se modelaba el agachado forzado.** La condición real es

   ```java
   crouching = ... canFit(CROUCHING) && (isShiftKeyDown() || !canFit(STANDING))
   ```

   Sin la segunda mitad, el simulador paseaba a un jugador de 1.8 de alto por un
   túnel de 1.5. Relevante porque los mapas del usuario usan losas como techo.

### Pendiente de comprobar dentro del juego

Nada de lo anterior sustituye a `%pk verify`. Las correcciones están validadas
contra el **código fuente** de 26.2 y contra los tests, no contra el juego en
marcha. La desviación real sigue sin medirse.

---

## 4. Los mundos convertidos no cargaban en 26.2

**Síntoma:** *«Errors in the currently selected data pack(s) prevented the world
from loading»* al abrir cualquiera de los dos mundos.

**Causa real**, sacada del log (`run/logs/latest.log`), no deducida:

```
Unable to read or access the world gen settings file! Falling back to the
default settings with a random world seed.
  .../NeonPK-13-18-10/data/minecraft/world_gen_settings.dat
...
Caused by: java.lang.IllegalStateException: Overworld settings missing
  at WorldDimensions.<init>(WorldDimensions.java:47)
```

En 26.2 los ajustes de generación **ya no están en `level.dat`**: viven en
`data/minecraft/world_gen_settings.dat` como *saved data*
(`LevelStorageSource.writeSavedData`). El conversor que hizo estos mundos a
partir de las `.litematic` escribió el `level.dat` con la forma de 1.21.x
—`Data.WorldGenSettings` dentro— pero le estampó `DataVersion 4903`, que es
justo el `SharedConstants.WORLD_VERSION` de 26.2.

Esa combinación es la trampa: Minecraft ve una versión ya actual, **no ejecuta
el datafixer** (`LevelDatToSavedDataFileFix`) que habría movido el tag al
fichero nuevo, no encuentra el fichero, cae al fallback
`new WorldDimensions(datapackDimensions)` con el registro de dimensiones vacío,
y el constructor lanza «Overworld settings missing». El mensaje de datapack que
ve el usuario es solo cómo se presenta ese fallo en la GUI.

**Solución:** `tools/fix_world_gen_settings.py`. Mueve el tag al fichero que
26.2 espera, renombrando `generate_features` → `generate_structures` igual que
hace `LevelDatToSavedDataPreparationFix`, y lo quita del `level.dat` para que
haya una sola fuente de verdad. Deja `level.dat.neonpk-backup` al lado.

```sh
python3 tools/fix_world_gen_settings.py run/saves/<mundo>
```

El lector/escritor NBT de `tools/nbtio.py` conserva los tipos, y el round trip
sobre un `level.dat` real se comprobó byte a byte idéntico antes de tocar nada.
La herramienta se niega (sin escribir) si el mundo ya está arreglado.

Nota: las dos `.litematic` originales son capturas **nativas de 26.2**
(`MinecraftDataVersion: 4903`, autor «AUTISM Client»), 79×66×79 y ~60.000
bloques cada una. El "1.21.11" que aparece en `Version.Name` de los mundos lo
puso el conversor, no el juego.

---

## 5. Resultado de `%pk verify`: desviación cero

Medido en MC 26.2 nativo, 199 ticks de juego real con ratón:

```
replayed 199 ticks: worst drift 0.000000 blocks (vertical 0.000000)
single-tick error: mean 0.000000, worst 0.000000 blocks
every individual tick matches; the simulator matches the game
```

Y con el bot conduciendo, dos recorridos completos (4 y 2 checkpoints) con
`worst drift 0.000 blocks`.

### Los dos errores del medidor, que no eran de la física

Importa distinguirlos, porque durante tres pruebas apuntaron a un fallo
inexistente de ~0.002 bloques/tick:

1. **`noJumpDelay` reiniciado.** La comprobación de un tick reconstruía el
   estado desde la grabación, pero `noJumpDelay`, `sprintTriggerTime` y las
   teclas del tick anterior no son legibles del jugador. Arrancar con
   `noJumpDelay = 0` dejaba al simulador volver a saltar durante el cooldown de
   10 ticks del juego, aplicando aceleración de suelo donde el juego aplica la
   de aire. La aritmética cuadraba exacta: `(0.13 − 0.026) × 0.98 = 0.1019`
   frente a los `0.1005` observados.

2. **Yaw emparejado con el tick equivocado.** Teclas y yaw se muestrean en
   momentos distintos del frame:
   - `ClientInput.tick()` corre **dentro** del tick del jugador → las teclas de
     un tick solo se ven al inicio del **siguiente**.
   - `MouseHandler.handleAccumulatedMovement()` se llama desde
     `Minecraft.runTick` (línea 1237), en la sección de render **después** del
     bucle de ticks → el yaw de un tick sigue puesto al inicio de **ese mismo**
     tick.

   Tomar ambos de la misma muestra rotaba cada movimiento un tick de ratón.

La pista que lo resolvió: el error vertical era **siempre exactamente
0.000000**, en las tres grabaciones. El yaw no puede afectar al eje vertical, y
un salto espurio habría dado 0.42 de error vertical. Eso descartaba a la vez la
gravedad, el salto, la caída y la hipótesis del sprint — y solo dejaba en pie
algo puramente direccional.

**Lección, para el resto del proyecto:** cuando el instrumento y el objeto
medido comparten supuestos, un fallo del instrumento se lee como un fallo del
objeto. Las tres hipótesis que formulé sobre la física (aceleración aérea,
estado de sprint, colisión/step-up) eran todas falsas.
