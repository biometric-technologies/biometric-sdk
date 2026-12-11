"""Makes the App Attest test data in ../resources/appattest.properties.

A stand-in for Apple: a test root and intermediate CA (P-384) and a leaf certificate for a P-256 key with the App
Attest nonce extension, an attestation object for a challenge and two assertions over a liveness summary, built as
Apple's documentation describes them. Only the test root differs from real data; the verifier takes the root as a
parameter. Needs the `cryptography` package; run it from this folder: python3 make_appattest_fixtures.py
"""
import base64
import datetime
import hashlib

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

APP_ID = "ABCDE12345.net.iriscan.demo"
CHALLENGE = "registration-challenge"
# face= is the SHA-256 of b"face-png-bytes", the stand-in for the PNG of faceImage() in the tests
SUMMARY = ("iriscan-head-turn-v1;challenge=liveness-challenge;session=0123456789abcdef0123456789abcdef;"
           "state=PASSED;steps=1,3,2;parallax=-5.5,-6.25;light=0.41;signals=;face="
           + hashlib.sha256(b"face-png-bytes").hexdigest())
NOT_BEFORE = datetime.datetime(2025, 1, 1, tzinfo=datetime.timezone.utc)
NOT_AFTER = datetime.datetime(2035, 1, 1, tzinfo=datetime.timezone.utc)


def cbor(v):
    def head(major, n):
        if n < 24:
            return bytes([major << 5 | n])
        for info, size in ((24, 1), (25, 2), (26, 4), (27, 8)):
            if n < 1 << (8 * size):
                return bytes([major << 5 | info]) + n.to_bytes(size, "big")
        raise ValueError(n)
    if isinstance(v, int):
        return head(0, v) if v >= 0 else head(1, -1 - v)
    if isinstance(v, bytes):
        return head(2, len(v)) + v
    if isinstance(v, str):
        b = v.encode()
        return head(3, len(b)) + b
    if isinstance(v, list):
        return head(4, len(v)) + b"".join(cbor(x) for x in v)
    if isinstance(v, dict):
        return head(5, len(v)) + b"".join(cbor(k) + cbor(x) for k, x in v.items())
    raise TypeError(type(v))


def name(cn):
    return x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, cn)])


def cert(subject, key, issuer, issuer_key, ca, extra=None):
    b = (x509.CertificateBuilder().subject_name(name(subject)).issuer_name(name(issuer))
         .public_key(key.public_key()).serial_number(x509.random_serial_number())
         .not_valid_before(NOT_BEFORE).not_valid_after(NOT_AFTER)
         .add_extension(x509.BasicConstraints(ca=ca, path_length=None), critical=True))
    if ca:
        b = b.add_extension(x509.KeyUsage(False, False, False, False, False, True, True, False, False), critical=True)
    if extra is not None:
        b = b.add_extension(extra, critical=False)
    return b.sign(issuer_key, hashes.SHA384() if isinstance(issuer_key.curve, ec.SECP384R1) else hashes.SHA256())


def sha(b):
    return hashlib.sha256(b).digest()


root_key = ec.generate_private_key(ec.SECP384R1())
root = cert("Test App Attestation Root CA", root_key, "Test App Attestation Root CA", root_key, True)
int_key = ec.generate_private_key(ec.SECP384R1())
intermediate = cert("Test App Attestation CA 1", int_key, "Test App Attestation Root CA", root_key, True)

leaf_key = ec.generate_private_key(ec.SECP256R1())
point = leaf_key.public_key().public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)
key_id = sha(point)
rp = sha(APP_ID.encode())
cose = cbor({1: 2, 3: -7, -1: 1, -2: point[1:33], -3: point[33:]})
auth_data = rp + b"\x40" + (0).to_bytes(4, "big") + b"appattest" + bytes(7) + len(key_id).to_bytes(2, "big") + key_id + cose
nonce = sha(auth_data + sha(CHALLENGE.encode()))
# extnValue: SEQUENCE { [1] EXPLICIT OCTET STRING nonce }
ext_value = bytes([0x30, 36, 0xA1, 34, 0x04, 32]) + nonce
leaf = cert(base64.b16encode(key_id).decode().lower(), leaf_key, "Test App Attestation CA 1", int_key, False,
            x509.UnrecognizedExtension(x509.ObjectIdentifier("1.2.840.113635.100.8.2"), ext_value))

der = lambda c: c.public_bytes(serialization.Encoding.DER)
attestation = cbor({"fmt": "apple-appattest", "attStmt": {"x5c": [der(leaf), der(intermediate)], "receipt": b"receipt"},
                    "authData": auth_data})


def assertion(counter, data):
    ad = rp + b"\x40" + counter.to_bytes(4, "big")
    sig = leaf_key.sign(sha(ad + sha(data)), ec.ECDSA(hashes.SHA256()))
    return cbor({"signature": sig, "authenticatorData": ad})


other_key = ec.generate_private_key(ec.SECP384R1())
other_root = cert("Another Root CA", other_key, "Another Root CA", other_key, True)

b64 = lambda b: base64.b64encode(b).decode()
out = {
    "appId": APP_ID,
    "root": b64(der(root)),
    "otherRoot": b64(der(other_root)),
    "keyId": b64(key_id),
    "challenge": CHALLENGE,
    "attestation": b64(attestation),
    "summary": SUMMARY,
    "assertion1": b64(assertion(1, SUMMARY.encode())),
    "assertion2": b64(assertion(2, SUMMARY.encode())),
}
with open("../resources/appattest.properties", "w") as f:
    f.write("# Made by src/test/fixtures/make_appattest_fixtures.py; test keys only.\n")
    for k, v in out.items():
        f.write(f"{k}={v}\n")
print("written", len(out), "entries")
