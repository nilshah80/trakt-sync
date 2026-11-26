"""Read this TV's Cast certificate through its already-authorized ADB transport."""

import argparse
import hashlib
import os
from pathlib import Path
import socket
import ssl
import subprocess


def receiver_certificate(device):
    command = ["adb", "-s", device]
    result = subprocess.run(command + ["forward", "tcp:0", "tcp:8009"],
                            capture_output=True, text=True, check=True, timeout=10)
    port = int(result.stdout.strip())
    if not 0 < port <= 65535:
        raise ValueError("Invalid ADB forwarding port")
    try:
        # Bootstrap trust comes from the paired ADB tunnel to this TV's loopback
        # receiver. Its short-lived TLS certificate is not public-PKI signed.
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        with socket.create_connection(("127.0.0.1", port), timeout=5) as connection:
            with context.wrap_socket(connection) as tls:
                certificate = tls.getpeercert(binary_form=True)
                if not certificate:
                    raise ValueError("Cast certificate unavailable")
                return certificate
    finally:
        subprocess.run(command + ["forward", "--remove", "tcp:" + str(port)],
                       capture_output=True, check=True, timeout=10)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True, help="Authorized serial from adb devices -l")
    parser.add_argument("--output", type=Path, required=True, help="New local fingerprint file; never overwrites")
    args = parser.parse_args()
    if args.output.exists():
        parser.error("Output already exists; use a new file for a different TV")
    try:
        pin = hashlib.sha256(receiver_certificate(args.device)).hexdigest()
        args.output.parent.mkdir(parents=True, exist_ok=True)
        descriptor = os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, "w") as output:
            output.write(pin + "\n")
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(2, "Cast probe failed (" + type(error).__name__ + "). Check the selected TV's ADB authorization and built-in Cast receiver.\n")
    print("Saved this TV's Cast fingerprint to", args.output)


if __name__ == "__main__":
    main()
