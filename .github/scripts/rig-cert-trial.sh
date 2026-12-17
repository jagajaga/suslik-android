#!/usr/bin/env bash
# One question: does the app as the owner gets it connect to https://127.0.0.1:28891 when only the emulator's system
# trusts the run's authority? An authority and a small https server of this job's own; nothing real.
set -u
APK=$1; OUT=$2; HERE=$(cd "$(dirname "$0")" && pwd)
eval "$(sed -n '/^mkdir -p/,/^shot 01-login/p' "$HERE/smoke.sh" | grep -v '^HERE=')"
. "$HERE/rig-trust.sh"
W=$(mktemp -d "$RUNNER_TEMP/cert.XXXX")
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 -subj "/CN=Trial run authority" -keyout "$W/ca.key" -out "$W/ca.pem" 2>/dev/null
openssl req -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -subj "/CN=127.0.0.1" -keyout "$W/s.key" -out "$W/s.csr" 2>/dev/null
openssl x509 -req -in "$W/s.csr" -CA "$W/ca.pem" -CAkey "$W/ca.key" -CAcreateserial -days 2 -out "$W/s.pem" \
  -extfile <(printf 'subjectAltName=IP:127.0.0.1\nextendedKeyUsage=serverAuth\nbasicConstraints=CA:FALSE') 2>/dev/null || { fail "no certificate"; exit 1; }
cat > "$W/srv.py" <<'P'
import http.server, ssl, sys
d = sys.argv[1]
class H(http.server.BaseHTTPRequestHandler):
    def answer(self):
        self.rfile.read(int(self.headers.get("content-length") or 0))
        print("request", self.command, self.path.split("?")[0], flush=True)
        b = b'{"error":"This code is not valid","code":"invalid_code"}'
        self.send_response(401); self.send_header("content-type", "application/json"); self.send_header("content-length", str(len(b)))
        self.end_headers(); self.wfile.write(b)
    do_GET = do_POST = do_HEAD = answer
    def log_message(self, *a): pass
c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(d + "/s.pem", d + "/s.key")
s = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
class T(type(s)): pass
real = s.get_request
def get():
    sock, at = real()
    try: return c.wrap_socket(sock, server_side=True), at
    except (OSError, ssl.SSLError) as e:
        print("handshake refused:", type(e).__name__, getattr(e, "reason", ""), flush=True); raise OSError from e
s.get_request = get
open(d + "/port", "w").write(str(s.server_port)); s.serve_forever()
P
python3 -I "$W/srv.py" "$W" > "$OUT/server.txt" 2>&1 & SRV=$!
for _ in $(seq 20); do [ -s "$W/port" ] && break; sleep 0.5; done
link() { adb shell am start -a android.intent.action.VIEW -d "'$1'" $PKG >/dev/null; sleep 2; }
try() {   # the pairing link, its sheet's first row, then what the server saw
  : > "$OUT/server.txt"; adb logcat -c; adb shell am force-stop $PKG; front
  link "suslik://demo-pair-checks/on"; link "suslik://pair?server=https://127.0.0.1:28891&code=TRIAL234"; sleep 2
  cap "$OUT/$1-1-asks.png"
  local xy; xy=$(adb logcat -d -s Suslik:I | sed -n 's/^.*menus option|/option|/p' | awk -F'|' '$2 == "Connect" { print int(($3 + $5) / 2), int(($4 + $6) / 2) }' | tail -1)
  adb logcat -d -s Suslik:I | grep -E "menus (info|option)" | sed 's/^.*menus /menus /'
  [ -n "$xy" ] && adb shell input tap $xy; sleep 8; shot "$1-2-after"
  echo "== $1"; cat "$OUT/server.txt"
}
adb reverse tcp:28891 "tcp:$(cat "$W/port")"
try without
grep -q "^request" "$OUT/server.txt" && fail "the app connected to a server whose authority it must not trust"
trust_ca "$W/ca.pem" || fail "the authority could not be added"
adb reverse tcp:28891 "tcp:$(cat "$W/port")"; adb reverse --list
try with
grep -q "^request" "$OUT/server.txt" && echo "CONNECTS" || fail "the app does not connect"
# the device PIN, which the approval key takes too
adb shell locksettings set-pin 2580; adb shell locksettings get-disabled
kill $SRV; rm -rf "$W"
exit $FAIL
