#!/usr/bin/env python3
"""The sandbox proof's capture in the guest (smoke pages widget-probe, widget-frames): every DNS name asked for.

widget-pcap.py <pcap>   prints them. Exit 1 when a name of the probe got out, 2 when the control name is missing: then the
capture sees nothing and its silence proves nothing.
"""
import collections
import struct
import sys


def main():
    d = open(sys.argv[1], 'rb').read()
    if len(d) < 24:
        print('empty capture')
        sys.exit(2)
    e = '<' if struct.unpack('<I', d[:4])[0] in (0xa1b2c3d4, 0xa1b23c4d) else '>'
    link = struct.unpack(e + 'I', d[20:24])[0]
    o, names = 24, collections.Counter()
    while o + 16 <= len(d):
        cap = struct.unpack(e + 'I', d[o + 8:o + 12])[0]
        f = d[o + 16:o + 16 + cap]
        o += 16 + cap
        ip = f[20:] if link == 276 else f[16:] if link == 113 else f[14:]
        if len(ip) < 28 or ip[0] >> 4 != 4 or ip[9] != 17:
            continue
        p = ip[(ip[0] & 15) * 4:]
        if len(p) < 20 or struct.unpack('>H', p[2:4])[0] != 53:
            continue
        q, i, parts = p[20:], 0, []
        while i < len(q) and q[i] and q[i] < 64:
            parts.append(q[i + 1:i + 1 + q[i]].decode('latin1'))
            i += q[i] + 1
        names['.'.join(parts)] += 1
    print('dns names asked:', dict(names))
    canary = [n for n in names if 'suslik-canary' in n and not n.startswith('control.')]
    if canary:
        print('LEAK:', canary)
        sys.exit(1)
    if not any(n.startswith('control.') for n in names):
        print('no control name: this capture saw nothing')
        sys.exit(2)


if __name__ == '__main__':
    main()
