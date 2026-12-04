"""Type-preserving NBT reader/writer, used by the structure checks.

The tree representation:

* compound: ``dict[str, (tag: int, payload)]``
* list:     ``('list', elem_tag: int, [payload, ...])``
* scalar:   ``int`` (also used for float) / ``str`` / ``bytes`` (byte array) / ``list[int]``

Keeping the tag next to every payload is what lets a compound be written back byte for byte:
without it a byte would turn into an int and a float into a double.
"""
import gzip, struct

END, BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, BYTE_ARRAY, STRING, LIST, COMPOUND, INT_ARRAY, LONG_ARRAY = range(13)


class _R:
    """Cursor over the decompressed payload; every read advances it."""
    def __init__(s, d): s.d = d; s.i = 0
    def u1(s): v = s.d[s.i]; s.i += 1; return v
    def u2(s): v = struct.unpack_from('>H', s.d, s.i)[0]; s.i += 2; return v
    def i2(s): v = struct.unpack_from('>h', s.d, s.i)[0]; s.i += 2; return v
    def i4(s): v = struct.unpack_from('>i', s.d, s.i)[0]; s.i += 4; return v
    def i8(s): v = struct.unpack_from('>q', s.d, s.i)[0]; s.i += 8; return v
    def f4(s): v = struct.unpack_from('>f', s.d, s.i)[0]; s.i += 4; return v
    def f8(s): v = struct.unpack_from('>d', s.d, s.i)[0]; s.i += 8; return v
    def st(s):
        n = s.u2(); v = s.d[s.i:s.i + n].decode('utf-8', 'replace'); s.i += n; return v
    def raw(s, n):
        v = s.d[s.i:s.i + n]; s.i += n; return v


def _read(r, t):
    if t == BYTE:
        v = r.u1()
        return v - 256 if v > 127 else v
    if t == SHORT: return r.i2()
    if t == INT: return r.i4()
    if t == LONG: return r.i8()
    if t == FLOAT: return r.f4()
    if t == DOUBLE: return r.f8()
    if t == BYTE_ARRAY:
        n = r.i4(); return r.raw(n)
    if t == STRING: return r.st()
    if t == LIST:
        et = r.u1(); n = r.i4()
        return ('list', et, [_read(r, et) for _ in range(n)])
    if t == COMPOUND:
        c = {}
        while True:
            tt = r.u1()
            if tt == END: break
            nm = r.st()
            c[nm] = (tt, _read(r, tt))
        return c
    if t == INT_ARRAY:
        n = r.i4(); return [r.i4() for _ in range(n)]
    if t == LONG_ARRAY:
        n = r.i4(); return [r.i8() for _ in range(n)]
    raise ValueError('bad tag %d at %d' % (t, r.i))


def load(path):
    """Read a structure file (gzip or plain) into ``(root_name, (tag, payload))``."""
    raw = open(path, 'rb').read()
    if raw[:2] == b'\x1f\x8b':
        raw = gzip.decompress(raw)
    r = _R(raw)
    t = r.u1(); name = r.st()
    return name, (t, _read(r, t))


class _W:
    """Output buffer; every write appends to ``b``."""
    def __init__(s): s.b = bytearray()
    def u1(s, v): s.b += struct.pack('>B', v)
    def u2(s, v): s.b += struct.pack('>H', v)
    def i2(s, v): s.b += struct.pack('>h', v)
    def i4(s, v): s.b += struct.pack('>i', v)
    def i8(s, v): s.b += struct.pack('>q', v)
    def f4(s, v): s.b += struct.pack('>f', v)
    def f8(s, v): s.b += struct.pack('>d', v)
    def st(s, v):
        e = v.encode('utf-8'); s.u2(len(e)); s.b += e


def _write(w, t, p):
    if t == BYTE: w.u1(p & 0xFF)
    elif t == SHORT: w.i2(p)
    elif t == INT: w.i4(p)
    elif t == LONG: w.i8(p)
    elif t == FLOAT: w.f4(p)
    elif t == DOUBLE: w.f8(p)
    elif t == BYTE_ARRAY:
        w.i4(len(p)); w.b += p
    elif t == STRING: w.st(p)
    elif t == LIST:
        _, et, items = p
        w.u1(et); w.i4(len(items))
        for it in items: _write(w, et, it)
    elif t == COMPOUND:
        for nm, (tt, pp) in p.items():
            if tt == END: continue
            w.u1(tt); w.st(nm); _write(w, tt, pp)
        w.u1(END)
    elif t == INT_ARRAY:
        w.i4(len(p))
        for v in p: w.i4(v)
    elif t == LONG_ARRAY:
        w.i4(len(p))
        for v in p: w.i8(v)
    else:
        raise ValueError('bad tag %d' % t)


def save(path, name, tree, compress=True):
    """Write ``(tag, payload)`` as a structure file; gzip by default, mtime fixed at 0 so the
    bytes are reproducible."""
    w = _W()
    t, p = tree
    w.u1(t); w.st(name); _write(w, t, p)
    data = bytes(w.b)
    if compress:
        data = gzip.compress(data, 6, mtime=0)
    open(path, 'wb').write(data)
    return len(data)


def get(root, key):
    """Payload of one compound entry, or None when absent."""
    return root[key][1] if key in root else None


def palette_names(root):
    """The Name of every state in a structure's palette."""
    p = get(root, 'palette')
    assert p and p[0] == 'list'
    return [get(e, 'Name') for e in p[2]]
