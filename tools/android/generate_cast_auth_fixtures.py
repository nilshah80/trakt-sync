#!/usr/bin/env python3
"""Make synthetic public DeviceAuth test vectors; private keys live only in a temporary directory."""
import argparse
from pathlib import Path
import base64
import json
import subprocess
import tempfile
import time
from pychromecast.generated import cast_channel_pb2 as proto

ROOT = Path(__file__).resolve().parents[2]


def main():
    argparse.ArgumentParser(description=__doc__).parse_args()
    with tempfile.TemporaryDirectory(prefix="watchsync-cast-fixtures-") as temp:
        work = Path(temp)

        def run(*args, data=None):
            return subprocess.run(args, input=data, capture_output=True, check=True).stdout

        def certificate(name, days=2, bits=2048):
            key, pem = work / (name + ".key"), work / (name + ".pem")
            run("openssl", "req", "-x509", "-newkey", f"rsa:{bits}", "-nodes",
                "-keyout", str(key), "-out", str(pem), "-days", str(days),
                "-subj", "/CN=WatchSync synthetic test only " + name)
            der = run("openssl", "x509", "-in", str(pem), "-outform", "DER")
            public = run("openssl", "x509", "-in", str(pem), "-pubkey", "-noout")
            spki = run("openssl", "pkey", "-pubin", "-outform", "DER", data=public)
            return key, der, spki

        device = certificate("device", days=365)
        other = certificate("other-device", days=365)
        weak = certificate("weak-device", days=365, bits=1024)
        tls1, tls2, long_tls = certificate("tls-one"), certificate("tls-two"), certificate("tls-long", days=30)
        nonce = bytes(range(16))

        def response(tls, identity=device, *, returned_nonce=nonce, sha256=True, pss=False, bad_signature=False):
            flags = ["-sha256" if sha256 else "-sha1", "-sign", str(identity[0])]
            if pss:
                flags += ["-sigopt", "rsa_padding_mode:pss", "-sigopt", "rsa_pss_saltlen:32"]
            signature = run("openssl", "dgst", *flags, data=returned_nonce + tls[1])
            if bad_signature:
                signature = bytes([signature[0] ^ 1]) + signature[1:]
            auth = proto.DeviceAuthMessage()
            auth.response.signature = signature
            auth.response.client_auth_certificate = identity[1]
            auth.response.signature_algorithm = proto.RSASSA_PSS if pss else proto.RSASSA_PKCS1v15
            auth.response.hash_algorithm = proto.SHA256 if sha256 else proto.SHA1
            auth.response.sender_nonce = returned_nonce
            return auth.SerializeToString()

        values = {
            "nonce": nonce, "tls_one": tls1[1], "tls_two": tls2[1], "tls_long": long_tls[1],
            "device_spki": device[2], "other_device_spki": other[2],
            "response_one": response(tls1), "response_two": response(tls2),
            "response_other_device": response(tls2, other),
            "response_key_refresh": response(tls1, other),
            "response_nonce_mismatch": response(tls2, returned_nonce=b"x" * 16),
            "response_bad_signature": response(tls2, bad_signature=True),
            "response_sha1": response(tls2, sha256=False),
            "response_pss": response(tls2, pss=True),
            "response_weak": response(tls1, weak),
            "response_long_tls": response(long_tls),
        }
        frame = proto.CastMessage(protocol_version=0, source_id="receiver-0", destination_id="sender-0",
                                  namespace="urn:x-cast:com.google.cast.tp.deviceauth",
                                  payload_type=proto.CastMessage.BINARY,
                                  payload_binary=values["response_one"])
        values["response_frame"] = frame.SerializeToString()
        output = {key: base64.b64encode(value).decode("ascii") for key, value in values.items()}
        output.update(verification_epoch=int(time.time()) + 1,
                      fixture_only=True, private_keys_included=False,
                      note="Synthetic public certificates/signatures only; no real Shield or account data.")
        path = ROOT / "android/app/src/androidTest/assets/cast_auth_fixture.json"
        path.write_text(json.dumps(output, indent=2) + "\n")
        print("Wrote synthetic public Cast authentication fixture:", path.name)


if __name__ == "__main__":
    main()
