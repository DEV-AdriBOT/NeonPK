"""
Create data/minecraft/world_gen_settings.dat for a world whose level.dat still
carries 1.21.x-style WorldGenSettings.

26.2 reads world generation settings from a separate saved-data file. The
converter that produced these worlds wrote the old in-level.dat layout but
stamped DataVersion 4903, so Minecraft believes the data is current, skips the
datafixer that would have moved it, finds no file, falls back to an empty
dimension registry and throws "Overworld settings missing".

Content follows LevelStorageSource.writeSavedData: { data: <WorldGenSettings>,
DataVersion: int }, gzipped. WorldGenSettings = WorldOptions fields (seed,
generate_structures, bonus_chest) plus WorldDimensions (dimensions), which is
the old tag with generate_features renamed, exactly as
LevelDatToSavedDataPreparationFix does it.
"""
import os, sys, shutil
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nbtio

DATA_VERSION = 4903  # SharedConstants.WORLD_VERSION in 26.2

def fix(world):
    level = os.path.join(world, 'level.dat')
    name, root_t, root = nbtio.read(level)
    _, data = nbtio.get(root, 'Data')
    if data is None:
        raise SystemExit('%s: no Data compound' % world)

    wgs_t, wgs = nbtio.get(data, 'WorldGenSettings')
    if wgs is None:
        raise SystemExit('%s: level.dat has no WorldGenSettings to move' % world)

    # Rename generate_features -> generate_structures, keep everything else byte for byte.
    moved = []
    for nm, t, v in wgs:
        moved.append(('generate_structures' if nm == 'generate_features' else nm, t, v))

    names = [nm for nm, _, _ in moved]
    if 'dimensions' not in names:
        raise SystemExit('%s: WorldGenSettings has no dimensions' % world)
    dims_t, dims = nbtio.get(moved, 'dimensions')
    if not any(nm == 'minecraft:overworld' for nm, _, _ in dims):
        raise SystemExit('%s: no minecraft:overworld dimension' % world)

    out_dir = os.path.join(world, 'data', 'minecraft')
    os.makedirs(out_dir, exist_ok=True)
    out = os.path.join(out_dir, 'world_gen_settings.dat')
    nbtio.write(out, '', 10, [('data', 10, moved), ('DataVersion', 3, DATA_VERSION)])

    # Drop the stale copy so there is only one source of truth.
    shutil.copy2(level, level + '.neonpk-backup')
    new_data = [(nm, t, v) for nm, t, v in data if nm != 'WorldGenSettings']
    new_root = [(nm, t, (new_data if nm == 'Data' else v)) for nm, t, v in root]
    nbtio.write(level, name, root_t, new_root)

    print('%s: wrote %s (%d dimensions), backed up level.dat'
          % (os.path.basename(world), os.path.relpath(out, world), len(dims)))

for w in sys.argv[1:]:
    fix(w)
