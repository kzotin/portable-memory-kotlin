"""Checks the bundles that the Kotlin tests wrote, with the Python SDK.

Run `./gradlew build` first. PYTHONPATH must contain the Python SDK, and the `cryptography`
package must be installed. The exit code is 1 when a bundle has an issue.
"""

import json
import sys
from pathlib import Path

from portable_memory import BundleValidator, PortableVerifyingKey

root = Path(__file__).resolve().parent.parent
samples = root / "library/build/sample-bundles"
test_key = json.loads((root / "Conformance/vectors/signing-test-key.json").read_text())
trusted = PortableVerifyingKey(bytes.fromhex(test_key["publicKeyHex"]))

failed = False
for name, keys in {"full.mem": [trusted], "incremental.mem": [], "evidence.mem": []}.items():
    result = BundleValidator().validate(samples / name, trusted_keys=keys)
    print(name, "signed," if keys else "", result.issues or "ok")
    failed = failed or not result.ok
sys.exit(failed)
