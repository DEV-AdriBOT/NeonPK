"""
Point a world's spawn at its parkour instead of at 0,0,0.

These worlds are built over the void, so the default spawn drops the player
through nothing and the course looks like it is missing. Handles both the old
SpawnX/Y/Z layout and the 26.2 'spawn' compound, and clears any stored player
position so the next join actually uses the spawn.
"""
import os, sys, glob, shutil
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nbtio

def set_spawn(world, x, y, z):
    level = os.path.join(world, 'level.dat')
    shutil.copy2(level, level + '.spawn-backup')
    name, root_t, root = nbtio.read(level)
    _, data = nbtio.get(root, 'Data')

    out = []
    seen_new = seen_old = False
    for nm, t, v in data:
        if nm == 'spawn' and t == 10:
            seen_new = True
            v = [('pos', 11, [x, y, z]) if k == 'pos' else (k, tt, vv)
                 for k, tt, vv in v]
            out.append((nm, t, v))
        elif nm in ('SpawnX', 'SpawnY', 'SpawnZ'):
            seen_old = True
            out.append((nm, t, {'SpawnX': x, 'SpawnY': y, 'SpawnZ': z}[nm]))
        elif nm == 'Player':
            # Drop the saved player so the next join starts at the spawn.
            continue
        else:
            out.append((nm, t, v))

    if not seen_new and not seen_old:
        out.append(('spawn', 10, [
            ('pos', 11, [x, y, z]), ('pitch', 5, 0.0),
            ('yaw', 5, 0.0), ('dimension', 8, 'minecraft:overworld')]))

    nbtio.write(level, name, root_t,
                [(nm, t, (out if nm == 'Data' else v)) for nm, t, v in root])

    removed = 0
    for pd in glob.glob(os.path.join(world, 'playerdata', '*.dat')):
        os.remove(pd); removed += 1

    print('%-18s spawn -> %d %d %d  (%s layout%s)'
          % (os.path.basename(world), x, y, z,
             'new' if seen_new else 'old',
             ', cleared %d playerdata' % removed if removed else ''))

for w in sys.argv[1:]:
    set_spawn(w, 38, 75, 39)
