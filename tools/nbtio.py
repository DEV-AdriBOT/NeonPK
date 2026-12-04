"""Typed NBT reader/writer: values are (tag_id, payload) so a round trip is exact."""
import gzip, struct

def _rd(d, i, t):
    if t == 1:  return struct.unpack_from('>b', d, i)[0], i+1
    if t == 2:  return struct.unpack_from('>h', d, i)[0], i+2
    if t == 3:  return struct.unpack_from('>i', d, i)[0], i+4
    if t == 4:  return struct.unpack_from('>q', d, i)[0], i+8
    if t == 5:  return struct.unpack_from('>f', d, i)[0], i+4
    if t == 6:  return struct.unpack_from('>d', d, i)[0], i+8
    if t == 7:
        n = struct.unpack_from('>i', d, i)[0]; i += 4
        return d[i:i+n], i+n
    if t == 8:
        n = struct.unpack_from('>H', d, i)[0]; i += 2
        return d[i:i+n].decode('utf8'), i+n
    if t == 9:
        it = d[i]; i += 1
        n = struct.unpack_from('>i', d, i)[0]; i += 4
        out = []
        for _ in range(n):
            v, i = _rd(d, i, it)
            out.append(v)
        return (it, out), i
    if t == 10:
        out = []
        while True:
            tt = d[i]; i += 1
            if tt == 0:
                return out, i
            n = struct.unpack_from('>H', d, i)[0]; i += 2
            nm = d[i:i+n].decode('utf8'); i += n
            v, i = _rd(d, i, tt)
            out.append((nm, tt, v))
    if t == 11:
        n = struct.unpack_from('>i', d, i)[0]; i += 4
        return [struct.unpack_from('>i', d, i+4*k)[0] for k in range(n)], i+4*n
    if t == 12:
        n = struct.unpack_from('>i', d, i)[0]; i += 4
        return [struct.unpack_from('>q', d, i+8*k)[0] for k in range(n)], i+8*n
    raise ValueError('tag %d at %d' % (t, i))

def _wr(out, t, v):
    if t == 1:  out += struct.pack('>b', v)
    elif t == 2: out += struct.pack('>h', v)
    elif t == 3: out += struct.pack('>i', v)
    elif t == 4: out += struct.pack('>q', v)
    elif t == 5: out += struct.pack('>f', v)
    elif t == 6: out += struct.pack('>d', v)
    elif t == 7: out += struct.pack('>i', len(v)) + v
    elif t == 8:
        b = v.encode('utf8'); out += struct.pack('>H', len(b)) + b
    elif t == 9:
        it, items = v
        out += bytes([it]) + struct.pack('>i', len(items))
        for x in items: _wr(out, it, x)
    elif t == 10:
        for nm, tt, val in v:
            b = nm.encode('utf8')
            out += bytes([tt]) + struct.pack('>H', len(b)) + b
            _wr(out, tt, val)
        out += b'\x00'
    elif t == 11:
        out += struct.pack('>i', len(v))
        for x in v: out += struct.pack('>i', x)
    elif t == 12:
        out += struct.pack('>i', len(v))
        for x in v: out += struct.pack('>q', x)
    else: raise ValueError('tag %d' % t)

def read(path):
    d = open(path, 'rb').read()
    if d[:2] == b'\x1f\x8b': d = gzip.decompress(d)
    t = d[0]
    n = struct.unpack_from('>H', d, 1)[0]
    name = d[3:3+n].decode('utf8')
    v, _ = _rd(d, 3+n, t)
    return name, t, v

def write(path, name, t, v, compress=True):
    out = bytearray()
    b = name.encode('utf8')
    out += bytes([t]) + struct.pack('>H', len(b)) + b
    _wr(out, t, v)
    data = gzip.compress(bytes(out)) if compress else bytes(out)
    open(path, 'wb').write(data)

def get(compound, key):
    for nm, t, v in compound:
        if nm == key: return t, v
    return None, None
