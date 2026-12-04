"""
Convert a Litematica .litematic into a Sponge v2 .schem that WorldEdit can paste.

Written because every online converter tried on these files emitted only the
first of the schematic's 34 regions - a sliver of wall - which is why the
resulting worlds looked empty. Litematica splits a capture into many regions;
all of them have to be merged.

Litematica packs block indices with the pre-1.16 scheme, where a value may span
two longs, which is not how modern Minecraft chunk data is packed.
"""
import gzip, os, struct, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nbtio


def unpack(longs, bits, count):
    """LitematicaBitArray.getAt: entries may cross a long boundary."""
    mask = (1 << bits) - 1
    out = []
    for i in range(count):
        start = i * bits
        lo = start >> 6
        hi = ((i + 1) * bits - 1) >> 6
        off = start & 63
        a = longs[lo] & 0xFFFFFFFFFFFFFFFF
        if lo == hi:
            out.append((a >> off) & mask)
        else:
            b = longs[hi] & 0xFFFFFFFFFFFFFFFF
            out.append(((a >> off) | (b << (64 - off))) & mask)
    return out


def state_name(entry):
    """A palette entry is a block name plus optional properties."""
    name = nbtio.get(entry, 'Name')[1]
    _, props = nbtio.get(entry, 'Properties')
    if not props:
        return name
    pairs = ','.join('%s=%s' % (k, v) for k, _, v in sorted(props))
    return '%s[%s]' % (name, pairs)


def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def convert(src, dst):
    _, _, root = nbtio.read(src)
    _, regions = nbtio.get(root, 'Regions')
    if regions is None:
        raise SystemExit('%s: no Regions' % src)

    blocks = {}
    for region_name, _, region in regions:
        _, pos = nbtio.get(region, 'Position')
        _, size = nbtio.get(region, 'Size')
        px, py, pz = (nbtio.get(pos, k)[1] for k in ('x', 'y', 'z'))
        sx, sy, sz = (nbtio.get(size, k)[1] for k in ('x', 'y', 'z'))

        # A negative size means the region extends the other way from Position.
        ox = px + (sx + 1 if sx < 0 else 0)
        oy = py + (sy + 1 if sy < 0 else 0)
        oz = pz + (sz + 1 if sz < 0 else 0)
        sx, sy, sz = abs(sx), abs(sy), abs(sz)

        _, palette = nbtio.get(region, 'BlockStatePalette')
        names = [state_name(e) for e in palette[1]]
        _, longs = nbtio.get(region, 'BlockStates')
        if not names or longs is None:
            continue

        bits = max(2, (len(names) - 1).bit_length())
        count = sx * sy * sz
        idx = unpack(longs, bits, count)

        for i, p in enumerate(idx):
            name = names[p]
            if name == 'minecraft:air':
                continue
            y = i // (sx * sz)
            rem = i % (sx * sz)
            z = rem // sx
            x = rem % sx
            blocks[(ox + x, oy + y, oz + z)] = name

    if not blocks:
        raise SystemExit('%s: decoded no blocks' % src)

    xs = [p[0] for p in blocks]
    ys = [p[1] for p in blocks]
    zs = [p[2] for p in blocks]
    minx, miny, minz = min(xs), min(ys), min(zs)
    width = max(xs) - minx + 1
    height = max(ys) - miny + 1
    length = max(zs) - minz + 1

    palette = {'minecraft:air': 0}
    for name in sorted(set(blocks.values())):
        palette.setdefault(name, len(palette))

    data = bytearray()
    for y in range(height):
        for z in range(length):
            for x in range(width):
                name = blocks.get((minx + x, miny + y, minz + z))
                data += varint(palette[name] if name else 0)

    schematic = [
        ('Version', 3, 2),
        ('DataVersion', 3, 4903),
        ('Width', 2, width),
        ('Height', 2, height),
        ('Length', 2, length),
        ('Offset', 11, [0, 0, 0]),
        ('PaletteMax', 3, len(palette)),
        ('Palette', 10, [(k, 3, v) for k, v in palette.items()]),
        ('BlockData', 7, bytes(data)),
        ('BlockEntities', 9, (10, [])),
    ]
    nbtio.write(dst, 'Schematic', 10, schematic)

    print('%s -> %s' % (os.path.basename(src), os.path.basename(dst)))
    print('   %d regions merged, %dx%dx%d, %d solid blocks, %d palette entries'
          % (len(regions), width, height, length, len(blocks), len(palette)))


if __name__ == '__main__':
    convert(sys.argv[1], sys.argv[2])
