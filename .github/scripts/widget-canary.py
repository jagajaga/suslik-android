#!/usr/bin/env python3
# The sandbox proof's canary (smoke page widget-probe): logs every connection it gets on the emulator's host address.
# The probe widget aims everything at it. Only the shell's own control request may ever show up.
import socket, sys, threading, time
log = open(sys.argv[1], 'a', buffering=1)
def serve(port):
    s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(('0.0.0.0', port)); s.listen(64)
    while True:
        c, a = s.accept()
        c.settimeout(1)
        try: d = c.recv(200).split(b'\r\n')[0].decode('latin1')
        except Exception: d = ''
        log.write(f'{time.time():.0f} tcp {port} {a[0]} {d}\n')
        try: c.sendall(b'HTTP/1.0 200 OK\r\nContent-Length: 2\r\nAccess-Control-Allow-Origin: *\r\n\r\nok')
        except Exception: pass
        c.close()
def udp(port):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.bind(('0.0.0.0', port))
    while True:
        d, a = s.recvfrom(2000)
        log.write(f'{time.time():.0f} udp {port} {a[0]} {len(d)} bytes\n')
threading.Thread(target=udp, args=(8766,), daemon=True).start()
serve(8765)
