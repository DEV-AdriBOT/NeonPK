# NeonPK — arquitectura

Mod cliente de Fabric (MC 26.2, Java 25, mojmap) que resuelve y ejecuta parkour de Minecraft.

## Idea en una frase

Un **simulador exacto de la física del jugador** + una **búsqueda** sobre secuencias de input
encuentran la ruta; una **red neuronal entrenable** guía esa búsqueda para que sea rápida y
para optimizar el tiempo. La lógica garantiza que funcione; la red la hace buena.

## Separación de capas (importante)

- `neon.dev.neonpk.core` (en `src/main`) — **Java puro, cero imports de Minecraft**.
  Simulador, búsqueda, red neuronal, entrenamiento, flags, rutas. Se puede testear y
  entrenar sin arrancar el juego, y correr a millones de ticks/segundo.
- `neon.dev.neonpk.client` (en `src/client`) — **pegamento con Minecraft**.
  Freecam, comandos de chat, captura del mundo a `BlockGrid`, render, ejecución de inputs.

Todo lo que cruza la frontera usa dobles y `Vec3d` propios, nunca tipos de MC.

## Flujo de uso

1. `%pk start [flags]` → entra en **freecam** (cámara desacoplada, vuelas atravesando bloques).
2. **Click izquierdo** sobre un bloque → añade un **checkpoint** (el bot debe pisar ese bloque).
3. **Click derecho** → marca el **punto final** y arranca: se sale de freecam, se captura el
   mundo, se planifica y el bot ejecuta el parkour.
4. `%pk stop` aborta en cualquier momento.

## Módulos

### core/sim — simulador
- `BlockGrid`: snapshot del mundo en arrays planos (paleta de AABBs + propiedades por bloque:
  solidez, fricción/slipperiness, trepable, líquido, peligroso, slime/honey). Sin acceso a MC.
- `PlayerSim`: física del jugador tick a tick, copiada 1:1 del código fuente de 26.2
  (gravedad, drag, friction, sprint-jump boost, colisión por ejes, daño de caída).
  Es el corazón: si esto no es exacto, nada funciona.
- `SimInput`: `(forward, backward, left, right, jump, sneak, sprint, yaw)` — espejo del
  record `Input` de MC, así lo que se simula es exactamente lo que se envía al juego.

### core/plan — búsqueda
- Nodos = estado del jugador discretizado (pos, velocidad, onGround).
- Expansión por **primitivas** (secuencias de input de varios ticks): sprint-jump, neo,
  salto parado, salto 1-tick, caída controlada, sneak en el borde...
- A*/beam search por tramos (checkpoint a checkpoint) con presupuesto de nodos.
- Heurística: distancia admisible al siguiente checkpoint, o la de la red si `--nn`.

### core/agent — red neuronal
- `Mlp`: perceptrón multicapa en Java puro, forward + backprop, sin dependencias.
- `Features`: rejilla local de bloques + delta al objetivo + velocidad → vector de entrada.
- Dos cabezas: **heurística** (coste restante estimado, guía la búsqueda) y **política**
  (prioriza qué primitiva probar primero). Nunca sustituye a la búsqueda, la ordena.

### core/train — entrenamiento
- Rollouts headless en el simulador sobre mapas de entrenamiento.
- CEM / estrategia evolutiva sobre los pesos (robusto, sin gradientes frágiles) +
  imitación de las soluciones que encuentra la búsqueda (DAgger).
- Pesos a `config/neonpk/weights.bin`.

### client — integración
- `freecam/` — adaptado de [MinecraftFreecam/Freecam](https://github.com/MinecraftFreecam/Freecam) (MIT).
- `command/` — prefijo `%` interceptado antes de enviar el chat.
- `capture/` — `ClientLevel` → `BlockGrid`.
- `exec/` — inyecta el `Input` planificado en el jugador real tick a tick, con
  comprobación de desincronización (si la posición real se desvía del plan, re-planifica).
- `render/` — checkpoints, ruta planificada y estado.

## Flags

| Flag | Efecto |
|---|---|
| `--no-fall` | Ignora el daño de caída: permite caídas de cualquier altura |
| `--speed` | Objetivo = tiempo mínimo (agresivo) |
| `--safe` | Objetivo = fiabilidad (aterrizajes centrados, margen al borde) |
| `--max-fall <n>` | Caída máxima permitida en bloques (def. 3) |
| `--no-sprint` / `--no-sneak` | Desactiva sprint / sneak en el borde |
| `--tol <n>` | Radio de tolerancia del checkpoint (def. 0.6) |
| `--budget <n>` | Presupuesto de nodos por tramo |
| `--nn` / `--no-nn` | Usa o no la red para guiar la búsqueda |
| `--dry` | Solo planifica y dibuja la ruta, no la ejecuta |
| `--debug` | Render y estadísticas de búsqueda |

## Licencias de terceros

- Freecam (hashalite / MinecraftFreecam) — **MIT**, atribución en los archivos adaptados.
  Se descartó Meteor Client (GPL-3 y sin soporte de 26.2).
