"""Prints the current RFC 6238 code for a base32 secret read from $SUSLIK_TEST_TOTP."""
import base64, hashlib, hmac, os, struct, time

secret = os.environ['SUSLIK_TEST_TOTP'].strip().upper()
key = base64.b32decode(secret + '=' * (-len(secret) % 8))
step = int(time.time()) // 30
h = hmac.new(key, struct.pack('>Q', step), hashlib.sha1).digest()
o = h[-1] & 15
print('%06d' % ((struct.unpack('>I', h[o:o + 4])[0] & 0x7fffffff) % 1000000))
