"""Check actual DEX class definitions in the signed, optimized launcher."""
from pathlib import Path
from struct import unpack_from
import sys
from xml.etree import ElementTree
from zipfile import ZipFile


def classes(data):
    def word(offset):
        return unpack_from("<I", data, offset)[0]

    strings, types = word(60), word(68)
    for index in range(word(96)):
        type_id = word(word(100) + 32 * index)
        string_id = word(types + 4 * type_id)
        cursor = word(strings + 4 * string_id)
        while data[cursor] & 0x80:
            cursor += 1
        start = cursor + 1
        yield data[start:data.index(b"\0", start)]


source = Path("TJ-Launcher/app/src/main/AndroidManifest.xml")
manifest = ElementTree.parse(source)
names = {"com.tjlauncher.app.core.Database_Impl", "com.tjlauncher.app.updates.UpdateManager",
         "org.lsposed.hiddenapibypass.HiddenApiBypass"}
for element in manifest.iter():
    if element.tag in {"application", "activity", "service", "receiver"}:
        name = element.attrib["{http://schemas.android.com/apk/res/android}name"]
        names.add("com.tjlauncher.app" + name if name.startswith(".") else name)
with ZipFile(sys.argv[1]) as apk:
    defined = {item for file in apk.namelist() if file.startswith("classes") and file.endswith(".dex")
               for item in classes(apk.read(file))}
missing = [name for name in names if ("L" + name.replace(".", "/") + ";").encode() not in defined]
if missing:
    raise SystemExit(f"Missing after R8: {missing}")
print(f"PASS post-R8 launcher DEX: {len(names)} required classes")
