"""Prepare the challenge fixtures without publishing the original dataset."""
import hashlib
import io
import sys
import urllib.request
import zipfile
from pathlib import Path

URL = "https://d2ufls9ug2ki79.cloudfront.net/uploaded/1797832421911-twiggy_genie_v1.zip"
SHA256 = "c05d33d4d9099778d618b759b38c6c995690047e83b50cb12ba56ad35ce5c68f"
destination = Path(__file__).resolve().parents[1] / "backend/src/main/resources/catalogue"
if len(sys.argv) > 1:
    archive = Path(sys.argv[1]).read_bytes()
else:
    with urllib.request.urlopen(URL, timeout=30) as response:
        archive = response.read(2_000_000)
if hashlib.sha256(archive).hexdigest() != SHA256:
    sys.exit("Unexpected dataset checksum. Use the original challenge archive.")
destination.mkdir(exist_ok=True, parents=True)
with zipfile.ZipFile(io.BytesIO(archive)) as source:
    for name in ("restaurants.json", "dishes.json", "intents.json"):
        (destination / name).write_bytes(source.read("twiggy_genie_v1/" + name))
        print("Verified", name)
